"""Owns user confirmation, verified evidence and atomic request receipts."""
import hashlib
import json
from sqlalchemy import select, func
from sqlalchemy.dialects.mysql import insert
from sqlalchemy.exc import DBAPIError
from sqlalchemy.ext.asyncio import async_sessionmaker

from app.models.focus import FocusAdvice, FocusAdviceRequest, FocusAdviceApplied, FocusSession, utc_now
from app.schemas.focus import timestamp_text
from app.schemas.focus_report import FocusReportScope
from app.services.focus_ingestion import FocusError, naive
from app.services.focus_longitudinal import FocusLongitudinalAnalysis


class FocusAdviceService:
    def __init__(self, db):
        self.db = db

    def _now(self):
        value = utc_now()
        return value.replace(microsecond=value.microsecond // 1000 * 1000)

    async def _view(self, row):
        applications = list(await self.db.scalars(select(FocusAdviceApplied).where(
            FocusAdviceApplied.advice_id == row.id, FocusAdviceApplied.owner_id == row.owner_id
        ).order_by(FocusAdviceApplied.id).limit(20)))
        count = await self.db.scalar(select(func.count()).select_from(FocusAdviceApplied).where(
            FocusAdviceApplied.advice_id == row.id, FocusAdviceApplied.owner_id == row.owner_id))
        return {**row.payload_json, "id": row.id, "state": row.state,
            "createdAt": timestamp_text(row.created_at),
            "decidedAt": timestamp_text(row.decided_at) if row.decided_at else None,
            "applicationCount": count, "applications": [{"id": a.id, "serverSessionId": a.focus_session_id,
                "clientSessionId": a.client_session_id, "clientUpdatedAt": timestamp_text(a.client_updated_at),
                "startedAt": timestamp_text(a.started_at), "actualTargetDurationMillis": a.actual_target_duration_millis,
                "recordedAt": timestamp_text(a.recorded_at)} for a in applications],
            "applicationsOmitted": count - len(applications)}

    async def _row(self, owner, advice_id, *, lock=False):
        query = select(FocusAdvice).where(FocusAdvice.id == advice_id, FocusAdvice.owner_id == owner.owner_id)
        if lock:
            query = query.with_for_update().execution_options(populate_existing=True)
        row = await self.db.scalar(query)
        if row is None:
            raise FocusError("ADVICE_NOT_FOUND", 404)
        return row

    async def get(self, owner, advice_id):
        try:
            async with self.db.begin():
                return await self._view(await self._row(owner, advice_id))
        except DBAPIError:
            raise FocusError("SERVER_UNAVAILABLE", 503, retryable=True) from None

    async def _verified(self, owner, payload):
        # Independent consistent read: no statistics writes and no caller transaction reuse.
        sessions = async_sessionmaker(self.db.bind, expire_on_commit=False)
        async with sessions() as read_db:
            report = await FocusLongitudinalAnalysis(read_db).report(owner,
                FocusReportScope.model_validate(payload["scope"]))
        if (report.report_version != payload["reportVersion"] or report.policy_version != payload["policyVersion"]
            or report.cohort_digest != payload["cohortDigest"]):
            raise FocusError("STALE_REPORT", 409)
        candidate = next((c for c in report.candidates if c.candidate_id == payload["candidateId"]), None)
        if candidate is None:
            raise FocusError("CANDIDATE_NOT_FOUND", 409)
        return report, candidate

    async def _action(self, owner, value, operation, perform):
        payload = value.model_dump(mode="json", by_alias=True)
        digest = hashlib.sha256(json.dumps({"operation": operation, "payload": payload},
            sort_keys=True, allow_nan=False, separators=(",", ":")).encode()).hexdigest()
        try:
            async with self.db.begin():
                claim = insert(FocusAdviceRequest).values(owner_id=owner.owner_id, request_id=value.request_id,
                    payload_digest=digest, response_json=None, created_at=self._now())
                await self.db.execute(claim.on_duplicate_key_update(request_id=claim.inserted.request_id))
                receipt = await self.db.scalar(select(FocusAdviceRequest).where(
                    FocusAdviceRequest.owner_id == owner.owner_id, FocusAdviceRequest.request_id == value.request_id
                ).with_for_update().execution_options(populate_existing=True))
                if receipt.payload_digest != digest:
                    raise FocusError("REQUEST_CONFLICT", 409)
                if receipt.response_json is not None:
                    return receipt.response_json
                row = await perform(payload)
                await self.db.flush()
                receipt.response_json = await self._view(row)
                return receipt.response_json
        except DBAPIError:
            raise FocusError("SERVER_UNAVAILABLE", 503, retryable=True) from None

    async def create(self, owner, value):
        async def perform(payload):
            report, candidate = await self._verified(owner, payload)
            saved = {"scope": report.scope.model_dump(mode="json", by_alias=True),
                "reportVersion": report.report_version, "policyVersion": report.policy_version,
                "cohortDigest": report.cohort_digest, "candidate": candidate.model_dump(mode="json", by_alias=True),
                "generatedAt": timestamp_text(report.as_of), "source": "DETERMINISTIC_REPORT_POLICY",
                "limitations": ["ACCEPTANCE_IS_NOT_APPLICATION", "APPLICATION_IS_NOT_PROVEN_EFFECT"]}
            row = FocusAdvice(owner_id=owner.owner_id, payload_json=saved, state="PROPOSED", created_at=self._now())
            self.db.add(row)
            return row
        return await self._action(owner, value, "create", perform)

    async def decide(self, owner, advice_id, value):
        async def perform(payload):
            row = await self._row(owner, advice_id, lock=True)
            if row.state != "PROPOSED":
                if row.state == payload["decision"] or (row.state == "APPLIED" and payload["decision"] == "ACCEPTED"):
                    return row
                raise FocusError("ADVICE_STATE_CONFLICT", 409)
            if payload["decision"] == "ACCEPTED":
                await self._verified(owner, row.payload_json | {"candidateId": row.payload_json["candidate"]["candidateId"]})
            row.state = payload["decision"]
            row.decided_at = self._now()
            return row
        return await self._action(owner, value, f"decision:{advice_id}", perform)

    async def apply(self, owner, advice_id, value):
        async def perform(payload):
            row = await self._row(owner, advice_id, lock=True)
            if row.state not in {"ACCEPTED", "APPLIED"}:
                raise FocusError("ADVICE_NOT_ACCEPTED", 409)
            session = await self.db.scalar(select(FocusSession).where(
                FocusSession.owner_id == owner.owner_id, FocusSession.id == value.server_session_id
            ).with_for_update().execution_options(populate_existing=True))
            if session is None:
                raise FocusError("SESSION_NOT_FOUND", 404)
            if session.ingestion_state != "COMPLETE":
                raise FocusError("SESSION_NOT_COMPLETE", 409, retryable=True)
            if session.client_session_id != value.client_session_id or session.client_updated_at != naive(value.client_updated_at):
                raise FocusError("APPLICATION_IDENTITY_MISMATCH", 409)
            if session.main_tag_server_id != row.payload_json["candidate"]["evidenceRef"]["primaryTagId"]:
                raise FocusError("APPLICATION_TAG_MISMATCH", 409)
            now = self._now()
            if session.started_at < row.decided_at:
                raise FocusError("APPLICATION_NOT_SUBSEQUENT", 409)
            if session.started_at > now or session.ended_at > now or session.session_status not in {"COMPLETED", "ENDED"}:
                raise FocusError("SESSION_NOT_READY", 409)
            candidate = row.payload_json["candidate"]
            if candidate["kind"] == "TRY_TARGET_DURATION" and session.target_duration_millis != candidate["parameter"] * 60000:
                raise FocusError("ADVICE_DURATION_MISMATCH", 409)
            old = await self.db.scalar(select(FocusAdviceApplied).where(
                FocusAdviceApplied.advice_id == row.id, FocusAdviceApplied.focus_session_id == session.id))
            if old is None:
                self.db.add(FocusAdviceApplied(owner_id=owner.owner_id, advice_id=row.id,
                    focus_session_id=session.id, client_session_id=session.client_session_id,
                    client_updated_at=session.client_updated_at, started_at=session.started_at,
                    actual_target_duration_millis=session.target_duration_millis, recorded_at=now))
            row.state = "APPLIED"
            return row
        return await self._action(owner, value, f"application:{advice_id}", perform)
