"""One read-only interface assembles saved facts, never recomputes Android scores."""

from datetime import datetime, timezone
from collections import Counter
from typing import Callable

from sqlalchemy import func, select
from sqlalchemy.exc import DBAPIError
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.focus import (
    FocusChunkReceipt, FocusEvent, FocusHrSample, FocusHrvWindow, FocusLocalSuggestion, FocusSession, utc_now,
)
from app.schemas.focus import BehaviorFacts, LocalSuggestionRecord, PhysiologySummary, SessionFacts, timestamp_text
from app.schemas.focus_summary import FocusSessionSummary
from app.services.focus_ingestion import DOMAIN_FIELDS, FocusError, OwnerContext


def _facts(schema, row, **columns) -> dict:
    result = {}
    for name, field in schema.model_fields.items():
        value = getattr(row, columns.get(name, name))
        result[field.alias] = timestamp_text(value) if isinstance(value, datetime) else value
    return result


class FocusStatisticsService:
    """Owns a read transaction. Caller supplies an idle, dedicated AsyncSession."""

    def __init__(self, db: AsyncSession, *, clock: Callable[[], datetime] = utc_now):
        self.db, self.clock = db, clock

    async def get_focus_session_summary(self, owner: OwnerContext, server_session_id: int) -> FocusSessionSummary:
        if type(server_session_id) is not int or not 0 < server_session_id < 2**63:
            raise FocusError("INVALID_FIELD")
        try:
            return await self._read_summary(owner, server_session_id)
        except DBAPIError:
            # DB diagnostics may contain SQL, identifiers and connection secrets.
            raise FocusError("SERVER_UNAVAILABLE", 503, retryable=True) from None

    async def _read_summary(self, owner: OwnerContext, server_session_id: int) -> FocusSessionSummary:
        async with self.db.begin():
            row = await self.db.scalar(select(FocusSession).where(
                FocusSession.id == server_session_id, FocusSession.owner_id == owner.owner_id
            ).execution_options(populate_existing=True))
            if row is None:
                raise FocusError("SESSION_NOT_FOUND", 404)
            if row.ingestion_state != "COMPLETE":
                raise FocusError("SESSION_NOT_COMPLETE", 409, retryable=True)
            session = _facts(
                # targetAchieved is derived from the saved ratio, not a new score.
                SessionFacts, row, status="session_status", result="session_result",
                created_at="client_created_at", updated_at="client_updated_at")
            session["targetAchieved"] = (None if row.target_achievement_rate is None
                                         else row.target_achievement_rate >= 1.0)
            events = list(await self.db.scalars(select(FocusEvent).where(
                FocusEvent.focus_session_id == row.id).order_by(FocusEvent.started_at, FocusEvent.event_key)))
            counts = Counter(item.type for item in events)
            generated_at = self.clock()
            # utc_now() is UTC-naive; an injected aware clock must be converted.
            if generated_at.tzinfo is not None:
                generated_at = generated_at.astimezone(timezone.utc)
            return FocusSessionSummary.model_validate({
                "summaryVersion": "focus-session-summary.v1", "contractVersion": row.contract_version,
                "serverSessionId": row.id, "clientSessionId": row.client_session_id,
                "clientUpdatedAt": timestamp_text(row.client_updated_at),
                "generatedAt": timestamp_text(generated_at),
                "analysisVersions": {name: getattr(row, name + "_version") for name in ("behavior", "hrv", "trend")},
                "session": session, "behavior": _facts(BehaviorFacts, row),
                "physiology": await self._physiology(row), "sync": await self._sync(row),
                "interruptions": {"manualPauseCount": counts["MANUAL_PAUSE"],
                                  "suggestedBreakCount": counts["SUGGESTED_BREAK"],
                                  "systemInterruptionCount": counts["SYSTEM_INTERRUPTION"],
                                  "abnormalExitCount": counts["ABNORMAL_EXIT"]},
                "restSuggestions": await self._suggestions(row, events),
                "planOutcome": {"planServerId": row.plan_server_id, "result": None,
                                "unavailableReason": "NOT_CAPTURED_IN_SYNC_V1"},
                "dataSources": {"session": "ANDROID_SYNC_MANIFEST", "behavior": "ANDROID_SYNC_MANIFEST",
                                "physiology": "ANDROID_SYNC_MANIFEST", "heartRate": "RETAINED_HR_PACKETS",
                                "windowQuality": "SYNCED_HRV_WINDOWS", "interruptions": "SYNCED_EVENTS",
                                "restSuggestions": "SYNCED_LOCAL_SUGGESTIONS_AND_EVENTS",
                                "planOutcome": "NOT_CAPTURED_IN_SYNC_V1"},
            })

    async def _suggestions(self, row: FocusSession, events: list[FocusEvent]) -> list[dict]:
        suggestions = await self.db.scalars(select(FocusLocalSuggestion).where(
            FocusLocalSuggestion.focus_session_id == row.id
        ).order_by(FocusLocalSuggestion.generated_at, FocusLocalSuggestion.window_ended_at))
        result = []
        for suggestion in suggestions:
            value = _facts(LocalSuggestionRecord, suggestion)
            linked = [item for item in events if item.type == "SUGGESTED_BREAK"
                      and item.source == "LOCAL_ALGORITHM" and item.reason_code == "LOCAL_REST_SUGGESTION"
                      and item.related_window_ended_at == suggestion.window_ended_at]
            # More than one match is ambiguous: never guess which break was taken.
            match = linked[0] if len(linked) == 1 else None
            value.update(breakStartedAt=timestamp_text(match.started_at) if match else None,
                         breakEndedAt=timestamp_text(match.ended_at) if match and match.ended_at else None,
                         endedWithSession=(match.ended_at == row.ended_at)
                         if match and match.ended_at is not None else None)
            result.append(value)
        return result

    async def _sync(self, row: FocusSession) -> dict:
        receipts = list(await self.db.scalars(select(FocusChunkReceipt).where(
            FocusChunkReceipt.focus_session_id == row.id,
            FocusChunkReceipt.client_updated_at == row.client_updated_at,
        ).order_by(FocusChunkReceipt.chunk_index)))
        domains = {}
        for kind, field in DOMAIN_FIELDS.items():
            expected = getattr(row, "expected_" + field)
            disabled = kind == "SENSOR_PACKETS" and not row.raw_enabled
            required = 0 if disabled else expected
            chunks = [item for item in receipts if item.data_type == kind]
            domains[kind] = {"expectedRecords": expected, "requiredRecords": required,
                             "receivedRecords": sum(item.record_count for item in chunks),
                             "receivedChunks": [item.chunk_index for item in chunks],
                             "state": "RAW_DISABLED" if disabled else "NOT_REQUIRED" if not expected else "COMPLETE"}
        return {"serverSessionId": row.id, "clientSessionId": row.client_session_id,
                "clientUpdatedAt": timestamp_text(row.client_updated_at), "state": "COMPLETE", "domains": domains}

    async def _physiology(self, row: FocusSession) -> dict:
        value = _facts(PhysiologySummary, row, capability="physiology_capability",
                       unavailable_reasons="unavailable_reasons_json",
                       latest_quality_reasons="latest_quality_reasons_json")
        counts = dict((await self.db.execute(select(FocusHrvWindow.quality, func.count()).where(
            FocusHrvWindow.focus_session_id == row.id).group_by(FocusHrvWindow.quality))).all())
        latest = await self.db.scalar(select(FocusHrvWindow).where(
            FocusHrvWindow.focus_session_id == row.id).order_by(FocusHrvWindow.window_ended_at.desc()).limit(1))
        retained, mean, low, high = 0, None, None, None
        if row.raw_enabled:
            retained, mean, low, high = (await self.db.execute(select(
                func.count(), func.avg(FocusHrSample.heart_rate_bpm),
                func.min(FocusHrSample.heart_rate_bpm), func.max(FocusHrSample.heart_rate_bpm),
            ).where(FocusHrSample.focus_session_id == row.id))).one()
        reason = ("NO_SENSOR_SAMPLES" if not row.expected_sensor_packets else
                  "RAW_DISABLED" if not row.raw_enabled else
                  "RAW_SAMPLES_NOT_RETAINED" if retained != row.expected_sensor_packets else None)
        value.update(windowQualityCounts={"sufficient": counts.get("SUFFICIENT", 0),
                                          "insufficient": counts.get("INSUFFICIENT", 0)},
                     latestWindowEndedAt=timestamp_text(latest.window_ended_at) if latest else None,
                     latestTrendReasons=sorted(latest.trend_reasons) if latest else None,
                     heartRate={"statisticBasis": "PACKET_ARITHMETIC_MEAN",
                                "expectedPacketCount": row.expected_sensor_packets, "retainedPacketCount": retained,
                                "meanBpm": float(mean) if reason is None else None,
                                "minBpm": float(low) if reason is None else None,
                                "maxBpm": float(high) if reason is None else None,
                                "unavailableReason": reason})
        return value
