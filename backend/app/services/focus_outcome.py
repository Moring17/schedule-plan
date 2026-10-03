"""Owns attachment identity, immutable terminal observation and idempotency."""
import hashlib
import json
from sqlalchemy import select
from sqlalchemy.exc import DBAPIError
from app.models.focus import FocusSession, FocusPlanOutcome
from app.schemas.focus import timestamp_text
from app.schemas.focus_outcome import FocusPlanOutcomeV1, FocusPlanOutcomeView
from app.services.focus_ingestion import FocusError, OwnerContext, naive


class FocusPlanOutcomeService:
    def __init__(self, db):
        self.db = db

    async def _session(self, owner, client_id, *, lock=False):
        query = select(FocusSession).where(FocusSession.owner_id == owner.owner_id,
                                           FocusSession.client_session_id == client_id)
        if lock:
            query = query.with_for_update().execution_options(populate_existing=True)
        row = await self.db.scalar(query)
        if row is None:
            raise FocusError("SESSION_NOT_FOUND", 404)
        if row.ingestion_state != "COMPLETE":
            raise FocusError("SESSION_NOT_COMPLETE", 409, retryable=True)
        return row

    async def _view(self, owner, row):
        saved = await self.db.scalar(select(FocusPlanOutcome).where(
            FocusPlanOutcome.focus_session_id == row.id, FocusPlanOutcome.owner_id == owner.owner_id))
        body = saved.payload_json if saved else {
            "outcomeVersion": "focus-plan-outcome.v1", "clientSessionId": row.client_session_id,
            "clientUpdatedAt": timestamp_text(row.client_updated_at), "planServerId": row.plan_server_id,
            "observedAt": None, "result": "UNKNOWN", "unavailableReason": "NOT_CAPTURED_IN_SYNC_V1",
            "source": None, "mappingVersion": None}
        return FocusPlanOutcomeView.model_validate(dict(body, serverSessionId=row.id))

    async def get(self, owner: OwnerContext, client_id: str):
        try:
            async with self.db.begin():
                return await self._view(owner, await self._session(owner, client_id))
        except DBAPIError:
            raise FocusError("SERVER_UNAVAILABLE", 503, retryable=True) from None

    async def put(self, owner: OwnerContext, value: FocusPlanOutcomeV1):
        payload = value.model_dump(mode="json", by_alias=True)
        digest = hashlib.sha256(json.dumps(payload, sort_keys=True, ensure_ascii=False,
                                          allow_nan=False, separators=(",", ":")).encode()).hexdigest()
        try:
            async with self.db.begin():
                row = await self._session(owner, value.client_session_id, lock=True)
                if naive(value.client_updated_at) != row.client_updated_at:
                    raise FocusError("OUTCOME_REVISION_MISMATCH", 409)
                if naive(value.observed_at) != row.ended_at:
                    raise FocusError("OUTCOME_OBSERVATION_MISMATCH", 409)
                # A missing terminal ID stays unknown even if normal plan sync later supplied an ID.
                if value.plan_server_id != row.plan_server_id and not (
                    value.result == "UNKNOWN" and value.plan_server_id is None):
                    raise FocusError("OUTCOME_PLAN_MISMATCH", 409)
                old = await self.db.get(FocusPlanOutcome, row.id)
                if old is not None:
                    if old.owner_id != owner.owner_id or old.payload_digest != digest:
                        raise FocusError("OUTCOME_CONFLICT", 409)
                else:
                    self.db.add(FocusPlanOutcome(focus_session_id=row.id, owner_id=owner.owner_id,
                                                payload_json=payload, payload_digest=digest))
                    await self.db.flush()
                return await self._view(owner, row)
        except DBAPIError:
            raise FocusError("SERVER_UNAVAILABLE", 503, retryable=True) from None
