"""Auditable, bounded purge of raw physiology only; no session cascades."""

from datetime import datetime, timezone

from sqlalchemy import delete, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.focus import FocusHrSample, FocusRrSample, FocusRetentionRun, utc_now


class FocusRawRetentionModule:
    def __init__(self, db: AsyncSession):
        self.db = db

    async def purge_expired(self, cutoff: datetime, batch_size: int = 5000) -> dict:
        if type(batch_size) is not int or not 1 <= batch_size <= 10000:
            raise ValueError("batch_size must be 1..10000")
        if cutoff.tzinfo is None or cutoff.utcoffset().total_seconds() != 0:
            raise ValueError("UTC-aware cutoff required")
        cutoff_naive = cutoff.astimezone(timezone.utc).replace(tzinfo=None)
        if cutoff_naive > utc_now():
            raise ValueError("cutoff cannot be in the future")
        async with self.db.begin():
            run = FocusRetentionRun(started_at=utc_now(), cutoff_at=cutoff_naive,
                                    batch_size=batch_size, deleted_hr_count=0, deleted_rr_count=0,
                                    status="RUNNING", finished_at=None, error_code=None)
            self.db.add(run)
            await self.db.flush()
            run_id = run.id
        counts = {"deletedHrCount": 0, "deletedRrCount": 0}
        try:
            for model, key, field in (
                (FocusRrSample, "deletedRrCount", "deleted_rr_count"),
                (FocusHrSample, "deletedHrCount", "deleted_hr_count"),
            ):
                while True:
                    async with self.db.begin():
                        ids = list(await self.db.scalars(select(model.id).where(
                            model.received_at < cutoff_naive).order_by(model.received_at, model.id)
                            .limit(batch_size).with_for_update(skip_locked=True)))
                        if not ids:
                            break
                        await self.db.execute(delete(model).where(model.id.in_(ids)))
                        audit = await self.db.get(FocusRetentionRun, run_id)
                        setattr(audit, field, getattr(audit, field) + len(ids))
                    counts[key] += len(ids)
            async with self.db.begin():
                audit = await self.db.get(FocusRetentionRun, run_id)
                audit.status, audit.finished_at = "COMPLETE", utc_now()
            return {"runId": run_id, **counts, "status": "COMPLETE"}
        except Exception:
            await self.db.rollback()
            async with self.db.begin():
                audit = await self.db.get(FocusRetentionRun, run_id)
                audit.status, audit.finished_at, audit.error_code = "FAILED", utc_now(), "RETENTION_FAILED"
            raise
