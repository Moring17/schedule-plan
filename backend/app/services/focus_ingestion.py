"""Three-operation focus module: owns transactions, revision and receipt rules."""

import hashlib
import json
from dataclasses import dataclass
from datetime import datetime
from typing import Any

from sqlalchemy import delete, func, select
from sqlalchemy.dialects.mysql import insert
from sqlalchemy.exc import IntegrityError, OperationalError
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.focus import (
    FocusSession, FocusEvent, FocusHrSample, FocusRrSample, FocusSensorGap,
    FocusHrvWindow, FocusLocalSuggestion, FocusChunkReceipt, utc_now,
)
from app.schemas.focus import (
    FocusSessionManifestV1, FocusChunkV1, RECORD_MODELS, timestamp_text,
)


@dataclass(frozen=True)
class OwnerContext:
    owner_id: int

    def __post_init__(self) -> None:
        if type(self.owner_id) is not int or self.owner_id <= 0:
            raise ValueError("positive server owner required")


class FocusError(Exception):
    def __init__(self, code: str, status: int = 422, *, retryable: bool = False,
                 context: dict | None = None):
        super().__init__(code)
        self.code, self.status, self.retryable = code, status, retryable
        self.context = context or {}

    def detail(self) -> dict:
        return {"errorCode": self.code, "message": self.code,
                "retryable": self.retryable, "safeContext": self.context}


DOMAIN_FIELDS = {"EVENTS": "events", "SENSOR_PACKETS": "sensor_packets",
                 "SENSOR_GAPS": "sensor_gaps", "HRV_WINDOWS": "hrv_windows",
                 "LOCAL_SUGGESTIONS": "local_suggestions"}
DOMAIN_TABLES = {"EVENTS": FocusEvent, "SENSOR_PACKETS": FocusHrSample,
                 "SENSOR_GAPS": FocusSensorGap, "HRV_WINDOWS": FocusHrvWindow,
                 "LOCAL_SUGGESTIONS": FocusLocalSuggestion}
CHILD_MODELS = [FocusRrSample, *DOMAIN_TABLES.values(), FocusChunkReceipt]


def naive(value: Any) -> Any:
    return value.replace(tzinfo=None) if isinstance(value, datetime) else value


def manifest_values(manifest: FocusSessionManifestV1, owner: OwnerContext, raw_enabled: bool) -> dict:
    values = {name: naive(value) for name, value in manifest.session.model_dump(mode="python").items()}
    values["session_status"] = values.pop("status")
    values["session_result"] = values.pop("result")
    values["client_created_at"] = values.pop("created_at")
    values.pop("updated_at")
    behavior = manifest.behavior.model_dump(mode="python")
    behavior.pop("session_result")
    values.update(behavior)
    physiology = manifest.physiology_summary.model_dump(mode="python")
    physiology["physiology_capability"] = physiology.pop("capability")
    physiology["unavailable_reasons_json"] = physiology.pop("unavailable_reasons")
    physiology["latest_quality_reasons_json"] = physiology.pop("latest_quality_reasons")
    values.update(physiology)
    values.update({name + "_version": value for name, value in manifest.analysis_versions.model_dump().items()})
    values.update({"expected_" + name: value for name, value in manifest.expected_records.model_dump().items()})
    canonical = json.dumps(manifest.model_dump(mode="json", by_alias=True), sort_keys=True,
                           ensure_ascii=False, allow_nan=False, separators=(",", ":"))
    values.update(owner_id=owner.owner_id, client_session_id=manifest.client_session_id,
                  client_updated_at=naive(manifest.client_updated_at),
                  contract_version=manifest.contract_version,
                  manifest_digest=hashlib.sha256(canonical.encode("utf-8")).hexdigest(),
                  ingestion_state="MANIFEST_ACCEPTED", raw_enabled=raw_enabled,
                  completed_at=None, created_at=utc_now(), updated_at=utc_now())
    return values


class FocusIngestionModule:
    def __init__(self, db: AsyncSession, *, raw_enabled: bool = False):
        self.db = db
        self.raw_enabled = raw_enabled

    async def _session(self, owner: OwnerContext, client_id: str, *, lock: bool = False) -> FocusSession:
        statement = select(FocusSession).where(
            FocusSession.owner_id == owner.owner_id, FocusSession.client_session_id == client_id)
        if lock:
            statement = statement.with_for_update().execution_options(populate_existing=True)
        session = await self.db.scalar(statement)
        if session is None:
            raise FocusError("MANIFEST_NOT_FOUND", 404)
        return session

    async def _status(self, session: FocusSession, *, update: bool = False) -> dict:
        receipts = (await self.db.scalars(select(FocusChunkReceipt).where(
            FocusChunkReceipt.focus_session_id == session.id,
            FocusChunkReceipt.client_updated_at == session.client_updated_at,
        ).order_by(FocusChunkReceipt.chunk_index))).all()
        domains = {}
        all_complete = True
        for kind, field in DOMAIN_FIELDS.items():
            expected = getattr(session, "expected_" + field)
            disabled = kind == "SENSOR_PACKETS" and not session.raw_enabled
            required = 0 if disabled else expected
            chunks = [r for r in receipts if r.data_type == kind]
            received = sum(r.record_count for r in chunks)
            complete = required == 0 or (
                bool(chunks) and received == required and len(chunks) == chunks[0].total_chunks
                and [r.chunk_index for r in chunks] == list(range(chunks[0].total_chunks)))
            all_complete = all_complete and complete
            domains[kind] = {"expectedRecords": expected, "requiredRecords": required,
                             "receivedRecords": received,
                             "receivedChunks": [r.chunk_index for r in chunks],
                             "state": "RAW_DISABLED" if disabled else (
                                 "NOT_REQUIRED" if expected == 0 else "COMPLETE" if complete else "PENDING")}
        state = "COMPLETE" if all_complete else "PARTIAL" if receipts else "MANIFEST_ACCEPTED"
        if update:
            if state == "COMPLETE" and session.ingestion_state != "COMPLETE":
                # Unique child keys prevent duplicates; also verify business row counts.
                for kind, model in DOMAIN_TABLES.items():
                    # Raw rows may already have expired; atomic receipts retain
                    # proof of ingestion independently of physical retention.
                    if kind == "SENSOR_PACKETS":
                        continue
                    actual = await self.db.scalar(select(func.count()).select_from(model).where(
                        model.focus_session_id == session.id))
                    if actual != domains[kind]["requiredRecords"]:
                        raise FocusError("COUNT_MISMATCH")
                session.completed_at = utc_now()
            session.ingestion_state = state
        return {"serverSessionId": session.id, "clientSessionId": session.client_session_id,
                "clientUpdatedAt": timestamp_text(session.client_updated_at),
                "state": state, "domains": domains}

    async def put_manifest(self, owner: OwnerContext, manifest: FocusSessionManifestV1) -> dict:
        values = manifest_values(manifest, owner, self.raw_enabled)
        try:
            async with self.db.begin():
                # MySQL's unique-key upsert serializes concurrent first arrivals.
                # On duplicates this changes no business field or current revision.
                statement = insert(FocusSession).values(**values)
                await self.db.execute(statement.on_duplicate_key_update(
                    client_session_id=statement.inserted.client_session_id))
                session = await self._session(owner, manifest.client_session_id, lock=True)
                revision = values["client_updated_at"]
                if revision < session.client_updated_at:
                    raise FocusError("STALE_CLIENT_REVISION", 409)
                if revision == session.client_updated_at:
                    if values["manifest_digest"] != session.manifest_digest:
                        raise FocusError("MANIFEST_DIGEST_CONFLICT", 409)
                else:
                    if session.ingestion_state == "COMPLETE":
                        raise FocusError("FINALIZED_SESSION_IMMUTABLE", 409)
                    for model in CHILD_MODELS:
                        await self.db.execute(delete(model).where(model.focus_session_id == session.id))
                    for name, value in values.items():
                        if name != "created_at":
                            setattr(session, name, value)
                    await self.db.flush()
                result = await self._status(session, update=True)
            return result
        except OperationalError as exc:
            raise FocusError("SERVER_UNAVAILABLE", 503, retryable=True) from exc

    async def put_chunk(self, owner: OwnerContext, chunk: FocusChunkV1) -> dict:
        if chunk.data_type == "SENSOR_PACKETS" and not self.raw_enabled:
            raise FocusError("RAW_PHYSIOLOGY_DISABLED", 403)
        try:
            async with self.db.begin():
                session = await self._session(owner, chunk.client_session_id, lock=True)
                revision = naive(chunk.client_updated_at)
                if revision < session.client_updated_at:
                    raise FocusError("STALE_CLIENT_REVISION", 409)
                if revision != session.client_updated_at:
                    raise FocusError("INVALID_FIELD")
                if chunk.data_type == "SENSOR_PACKETS" and not session.raw_enabled:
                    raise FocusError("RAW_PHYSIOLOGY_DISABLED", 403)
                receipts = (await self.db.scalars(select(FocusChunkReceipt).where(
                    FocusChunkReceipt.focus_session_id == session.id,
                    FocusChunkReceipt.client_updated_at == revision,
                    FocusChunkReceipt.data_type == chunk.data_type))).all()
                existing = next((r for r in receipts if r.chunk_index == chunk.chunk_index), None)
                if existing:
                    if existing.records_sha256 != chunk.records_sha256:
                        raise FocusError("CHUNK_DIGEST_CONFLICT", 409)
                    if existing.total_chunks != chunk.total_chunks or existing.record_count != chunk.record_count:
                        raise FocusError("COUNT_MISMATCH")
                    return await self._status(session)
                if session.ingestion_state == "COMPLETE":
                    raise FocusError("FINALIZED_SESSION_IMMUTABLE", 409)
                expected = getattr(session, "expected_" + DOMAIN_FIELDS[chunk.data_type])
                received = sum(r.record_count for r in receipts)
                if (chunk.total_chunks > expected or chunk.total_chunks * 250 < expected
                    or received + chunk.record_count > expected
                    or any(r.total_chunks != chunk.total_chunks for r in receipts)):
                    raise FocusError("COUNT_MISMATCH")
                prior_keys = {key for receipt in receipts for key in receipt.record_keys}
                current_keys = set()
                for record in chunk.records:
                    value = RECORD_MODELS[chunk.data_type].model_validate(record)
                    data = {name: naive(v) for name, v in value.model_dump(mode="python").items()}
                    self._validate_record_time(session, chunk.data_type, data)
                    key = self._record_key(chunk.data_type, data)
                    if key in prior_keys or key in current_keys:
                        raise FocusError("COUNT_MISMATCH")
                    current_keys.add(key)
                    if chunk.data_type == "SENSOR_PACKETS":
                        raw_rr = data.pop("rr_raw1024")
                        self.db.add(FocusHrSample(focus_session_id=session.id, **data))
                        self.db.add_all([FocusRrSample(
                            focus_session_id=session.id, connection_generation=value.connection_generation,
                            sequence_no=value.sequence_no, rr_index=i, rr_raw_1024=rr,
                            received_at=naive(value.received_at)) for i, rr in enumerate(raw_rr)])
                    else:
                        self.db.add(DOMAIN_TABLES[chunk.data_type](focus_session_id=session.id, **data))
                self.db.add(FocusChunkReceipt(
                    focus_session_id=session.id, client_updated_at=revision, data_type=chunk.data_type,
                    chunk_index=chunk.chunk_index, total_chunks=chunk.total_chunks,
                    record_count=chunk.record_count, records_sha256=chunk.records_sha256,
                    record_keys=sorted(current_keys), received_at=utc_now()))
                await self.db.flush()
                result = await self._status(session, update=True)
            return result
        except IntegrityError as exc:
            raise FocusError("COUNT_MISMATCH") from exc
        except OperationalError as exc:
            raise FocusError("SERVER_UNAVAILABLE", 503, retryable=True) from exc

    @staticmethod
    def _record_key(kind: str, data: dict) -> str:
        if kind == "SENSOR_PACKETS":
            return f"{data['connection_generation']}:{data['sequence_no']}"
        if kind == "EVENTS":
            return data["event_key"]
        if kind == "SENSOR_GAPS":
            return data["gap_key"]
        return timestamp_text(data["window_ended_at"])

    @staticmethod
    def _validate_record_time(session: FocusSession, kind: str, data: dict) -> None:
        fields = {
            "EVENTS": ("started_at", "ended_at", "related_window_ended_at"),
            "SENSOR_PACKETS": ("received_at",),
            "SENSOR_GAPS": ("started_at", "ended_at"),
            "HRV_WINDOWS": ("window_started_at", "window_ended_at"),
            "LOCAL_SUGGESTIONS": ("window_ended_at", "generated_at"),
        }[kind]
        if any(data[name] is not None and not session.started_at <= data[name] <= session.ended_at
               for name in fields):
            raise FocusError("INVALID_FIELD")
        if kind == "HRV_WINDOWS" and (
            data["hrv_algorithm_version"] != session.hrv_version
            or data["trend_algorithm_version"] != session.trend_version
        ):
            raise FocusError("INVALID_FIELD")

    async def get_status(self, owner: OwnerContext, client_id: str) -> dict:
        try:
            async with self.db.begin():
                session = await self._session(owner, client_id, lock=True)
                return await self._status(session)
        except OperationalError as exc:
            raise FocusError("SERVER_UNAVAILABLE", 503, retryable=True) from exc
