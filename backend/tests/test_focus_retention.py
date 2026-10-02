"""Raw expiration preserves durable ingestion receipts and all derived facts."""

from datetime import datetime, timezone

import pytest
from sqlalchemy import func, select

from app.models.focus import (FocusSession, FocusEvent, FocusHrSample, FocusRrSample,
                              FocusHrvWindow, FocusChunkReceipt, FocusRetentionRun)
from app.services.focus_ingestion import FocusIngestionModule, OwnerContext
from app.services.focus_retention import FocusRawRetentionModule
from tests.focus_support import focus_mysql, mysql_sessions, manifest, chunk, event, packet, window


@pytest.mark.asyncio
async def test_purge_batches_boundary_and_long_term_preservation(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    value = manifest(2, events=1, sensorPackets=3, hrvWindows=1)
    received = ["2026-09-30T04:01:00.000Z", "2026-09-30T04:02:00.000Z", "2026-09-30T04:03:00.000Z"]
    try:
        async with sessions() as db:
            service = FocusIngestionModule(db, raw_enabled=True)
            result = await service.put_manifest(OwnerContext(1), value)
            sid = result["serverSessionId"]
            await service.put_chunk(OwnerContext(1), chunk(value, "EVENTS", [event(started="2026-09-30T04:00:00.000Z")]))
            await service.put_chunk(OwnerContext(1), chunk(value, "HRV_WINDOWS", [
                window("2026-09-30T04:01:00.000Z", started="2026-09-30T04:00:00.000Z")]))
            result = await service.put_chunk(OwnerContext(1), chunk(value, "SENSOR_PACKETS", [
                packet(i, received=t) for i, t in enumerate(received)]))
            assert result["state"] == "COMPLETE"
            module = FocusRawRetentionModule(db)
            cutoff = datetime(2026, 9, 30, 4, 3, tzinfo=timezone.utc)
            purged = await module.purge_expired(cutoff, 1)
            assert purged["deletedHrCount"] == 2
            assert purged["deletedRrCount"] == 4
            purged = await module.purge_expired(cutoff, 1)
            assert purged["deletedHrCount"] == purged["deletedRrCount"] == 0
            assert await service.get_status(OwnerContext(1), value.client_session_id) == result
            for model, expected in ((FocusEvent, 1), (FocusHrvWindow, 1),
                                    (FocusChunkReceipt, 3), (FocusHrSample, 1), (FocusRrSample, 2)):
                assert await db.scalar(select(func.count(model.id)).where(model.focus_session_id == sid)) == expected
            assert await db.get(FocusSession, sid) is not None
            runs = list(await db.scalars(select(FocusRetentionRun)))
            assert [r.status for r in runs] == ["COMPLETE", "COMPLETE"]
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_cutoff_requires_explicit_utc(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    try:
        async with sessions() as db:
            with pytest.raises(ValueError, match="UTC-aware"):
                await FocusRawRetentionModule(db).purge_expired(datetime(2026, 9, 1))
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_failure_is_audited_and_retry_preserves_receipts(focus_mysql, monkeypatch):
    engine, sessions = mysql_sessions(focus_mysql)
    value = manifest(2, events=0, hrvWindows=0)
    try:
        async with sessions() as db:
            service = FocusIngestionModule(db, raw_enabled=True)
            await service.put_manifest(OwnerContext(1), value)
            await service.put_chunk(OwnerContext(1), chunk(value, "SENSOR_PACKETS", [
                packet(received="2026-09-30T04:01:00.000Z")]))
            execute = db.execute

            async def fail_hr_delete(statement, *args, **kwargs):
                if getattr(statement, "is_delete", False) and statement.table.name == "focus_hr_samples":
                    raise RuntimeError("synthetic failure")
                return await execute(statement, *args, **kwargs)

            monkeypatch.setattr(db, "execute", fail_hr_delete)
            cutoff = datetime(2026, 9, 30, 4, 2, tzinfo=timezone.utc)
            with pytest.raises(RuntimeError, match="synthetic failure"):
                await FocusRawRetentionModule(db).purge_expired(cutoff, 1)
            async with db.begin():
                run = await db.scalar(select(FocusRetentionRun).where(FocusRetentionRun.status == "FAILED"))
                assert run.error_code == "RETENTION_FAILED"
                assert run.deleted_rr_count == 2 and run.deleted_hr_count == 0
            monkeypatch.setattr(db, "execute", execute)
            result = await FocusRawRetentionModule(db).purge_expired(cutoff, 1)
            assert result["deletedHrCount"] == 1 and result["deletedRrCount"] == 0
            assert (await service.get_status(OwnerContext(1), value.client_session_id))["state"] == "COMPLETE"
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_partial_purge_cannot_reintroduce_duplicate_packet_keys(focus_mysql):
    from app.services.focus_ingestion import FocusError

    engine, sessions = mysql_sessions(focus_mysql)
    value = manifest(2, events=0, hrvWindows=0, sensorPackets=2)
    try:
        async with sessions() as db:
            service = FocusIngestionModule(db, raw_enabled=True)
            await service.put_manifest(OwnerContext(1), value)
            first = packet(0, received="2026-09-30T04:01:00.000Z")
            await service.put_chunk(OwnerContext(1), chunk(value, "SENSOR_PACKETS", [first], 0, 2))
            await FocusRawRetentionModule(db).purge_expired(
                datetime(2026, 9, 30, 4, 2, tzinfo=timezone.utc), 1)
            with pytest.raises(FocusError, match="COUNT_MISMATCH"):
                await service.put_chunk(OwnerContext(1), chunk(value, "SENSOR_PACKETS", [first], 1, 2))
            result = await service.put_chunk(OwnerContext(1), chunk(value, "SENSOR_PACKETS", [
                packet(1, received="2026-09-30T04:03:00.000Z")], 1, 2))
            assert result["state"] == "COMPLETE"
            assert result["domains"]["SENSOR_PACKETS"]["receivedRecords"] == 2
    finally:
        await engine.dispose()
