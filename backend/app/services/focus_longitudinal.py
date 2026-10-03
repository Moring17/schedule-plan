"""One bounded report interface owns cohort selection and descriptive policy."""
import hashlib
import json
import math
from collections import Counter
from datetime import timezone
from statistics import median
from sqlalchemy import select, func
from sqlalchemy.exc import DBAPIError
from app.models.focus import FocusSession, FocusEvent, FocusPlanOutcome, utc_now
from app.schemas.focus import timestamp_text
from app.schemas.focus_report import FocusReportScope, FocusTagReport
from app.services.focus_ingestion import FocusError, OwnerContext, naive

BEHAVIOR_VERSION = "m8d-d1-behavior-v1"
MAX_SESSIONS = 5000
MAX_OUTPUT_BYTES = 64 * 1024
METRICS = {
    "totalScore": "total_score", "effectiveRateScore": "effective_rate_score",
    "continuityScore": "continuity_score", "distractionControlScore": "distraction_control_score",
    "effectiveDurationMillis": "effective_duration_millis",
    "longestContinuousDurationMillis": "longest_continuous_duration_millis",
    "abnormalExitCount": "abnormal_exit_count", "targetDurationMillis": "target_duration_millis",
    "targetAchievementRate": "target_achievement_rate", "startDeviationMillis": "start_deviation_millis",
}


def finite(value):
    return value is not None and isinstance(value, (int, float)) and math.isfinite(value)


def exclusion(row):
    reasons = []
    if row.behavior_version != BEHAVIOR_VERSION:
        reasons.append("UNSUPPORTED_BEHAVIOR_VERSION")
    if row.session_status not in {"COMPLETED", "ENDED"}:
        reasons.append("NOT_TERMINAL")
    if row.score_status != "SCORED":
        reasons.append("NOT_SCORED")
    scores = [getattr(row, name) for name in ("total_score", "effective_rate_score", "continuity_score", "distraction_control_score")]
    if row.score_status == "SCORED" and not all(finite(s) and 0 <= s <= 100 for s in scores):
        reasons.append("INVALID_SAVED_SCORE")
    if not (0 <= row.longest_continuous_duration_millis <= row.effective_duration_millis
            <= row.evaluable_duration_millis <= row.total_duration_millis
            and row.evaluable_duration_millis >= 300_000 and row.target_duration_millis > 0):
        reasons.append("INVALID_EVALUABLE_DURATION")
    return reasons


def distribution(values):
    good = [v for v in values if finite(v)]
    return {"n": len(good), "missing": len(values) - len(good), "median": median(good) if good else None,
            "min": min(good) if good else None, "max": max(good) if good else None}


class FocusLongitudinalAnalysis:
    """Caller supplies an idle dedicated DB session; the module never writes it."""
    def __init__(self, db, *, clock=utc_now):
        self.db, self.clock = db, clock

    async def report(self, owner: OwnerContext, scope: FocusReportScope) -> FocusTagReport:
        if not isinstance(scope, FocusReportScope):
            raise FocusError("INVALID_FIELD")
        try:
            async with self.db.begin():
                rows = list(await self.db.scalars(select(FocusSession).where(
                    FocusSession.owner_id == owner.owner_id, FocusSession.ingestion_state == "COMPLETE",
                    FocusSession.main_tag_server_id.in_(scope.primary_tag_ids),
                    FocusSession.ended_at >= naive(scope.date_from), FocusSession.ended_at < naive(scope.date_to)
                ).order_by(FocusSession.ended_at, FocusSession.client_session_id).limit(MAX_SESSIONS + 1)
                    .execution_options(populate_existing=True)))
                if len(rows) > MAX_SESSIONS:
                    raise FocusError("RANGE_TOO_BROAD", 422)
                pauses, outcomes = {}, {}
                # Aggregate event counts rather than loading private event/raw payloads.
                for offset in range(0, len(rows), 500):
                    ids = [r.id for r in rows[offset:offset + 500]]
                    counts = await self.db.execute(select(FocusEvent.focus_session_id, func.count()).where(
                        FocusEvent.focus_session_id.in_(ids), FocusEvent.type == "MANUAL_PAUSE"
                    ).group_by(FocusEvent.focus_session_id))
                    pauses.update(dict(counts.all()))
                    saved = await self.db.scalars(select(FocusPlanOutcome).where(
                        FocusPlanOutcome.focus_session_id.in_(ids), FocusPlanOutcome.owner_id == owner.owner_id))
                    outcomes.update({o.focus_session_id: o.payload_json for o in saved})
                result = self._assemble(rows, pauses, outcomes, scope)
                if len(result.model_dump_json(by_alias=True).encode()) > MAX_OUTPUT_BYTES - 128:
                    raise FocusError("OUTPUT_TOO_LARGE", 422)
                return result
        except DBAPIError:
            raise FocusError("SERVER_UNAVAILABLE", 503, retryable=True) from None

    def _assemble(self, rows, pauses, outcomes, scope):
        reasons = {r.id: exclusion(r) for r in rows}
        facts = {r.id: {name: (getattr(r, column) if finite(getattr(r, column)) else None)
                             for name, column in METRICS.items()} | {"manualPauseCount": pauses.get(r.id, 0)} for r in rows}
        def outcome(row):
            value = outcomes.get(row.id, {})
            if (value.get("clientSessionId") != row.client_session_id or
                value.get("clientUpdatedAt") != timestamp_text(row.client_updated_at) or
                value.get("observedAt") != timestamp_text(row.ended_at) or
                value.get("planServerId") != row.plan_server_id or row.plan_server_id is None or
                value.get("source") != "ANDROID_TERMINAL_PLAN_SNAPSHOT" or
                value.get("outcomeVersion") != "focus-plan-outcome.v1" or value.get("mappingVersion") != "plan-status.v1"):
                return "UNKNOWN"
            return value.get("result") if value.get("result") in {"DONE", "TODO", "IN_PROGRESS", "CANCELLED"} else "UNKNOWN"
        def metrics(group):
            return {name: distribution([facts[r.id][name] for r in group]) for name in list(METRICS) + ["manualPauseCount"]}
        def period(group):
            return {"n": len(group), "firstEndedAt": timestamp_text(group[0].ended_at),
                    "lastEndedAt": timestamp_text(group[-1].ended_at), "metrics": metrics(group)}
        tags = []
        for tag_id in sorted(scope.primary_tag_ids):
            group = [r for r in rows if r.main_tag_server_id == tag_id]
            valid = [r for r in group if not reasons[r.id]]
            ready = len(valid) >= 5
            comparison = None
            if ready:
                split = len(valid) // 2
                earlier, later = period(valid[:split]), period(valid[split:])
                comparison = {"basis": "EARLIER_FLOOR_HALF_VS_REMAINDER", "earlier": earlier, "later": later,
                              "medianDifference": {name: (later["metrics"][name]["median"] - earlier["metrics"][name]["median"]
                                if earlier["metrics"][name]["median"] is not None and later["metrics"][name]["median"] is not None else None)
                                for name in earlier["metrics"]}}
            composition = sorted(Counter(r.target_duration_millis for r in valid).items(), key=lambda x: (-x[1], x[0]))
            known = sum(outcome(r) != "UNKNOWN" for r in group)
            tags.append({"primaryTagId": tag_id, "label": group[-1].main_tag_name_snapshot if group else None,
                "labelBasis": "LATEST_SESSION_NAME_SNAPSHOT",
                "counts": {"total": len(group), "behaviorValid": len(valid), "excluded": len(group) - len(valid),
                    "reasonCounts": dict(sorted(Counter(reason for r in group for reason in reasons[r.id]).items())),
                    "versionCounts": dict(sorted(Counter(r.behavior_version for r in group).items())),
                    "independentPlans": len({r.plan_server_id for r in group if r.plan_server_id is not None}),
                    "knownPlanOutcomes": known, "unknownPlanOutcomes": len(group) - known,
                    "rrCapability": sum(r.physiology_capability == "RR_VALID" for r in group), "rrValid": None},
                "availability": {"behavior": "READY" if ready else "ACCUMULATING", "planAssociation": "UNAVAILABLE", "physiology": "UNAVAILABLE"},
                "behavior": {"version": BEHAVIOR_VERSION, "metrics": metrics(valid) if ready else None,
                    "comparison": comparison, "targetComposition": [{"targetDurationMillis": value, "n": n} for value, n in composition[:10]],
                    "otherTargetCount": sum(n for _, n in composition[10:])},
                "planAssociation": {"unavailableReason": "NOT_IMPLEMENTED_F3"},
                "physiology": {"unavailableReason": "NOT_IMPLEMENTED_F3"}})
        canonical_scope = scope.model_dump(mode="json", by_alias=True)
        canonical_scope["primaryTagIds"] = sorted(scope.primary_tag_ids)
        digest_body = {"policyVersion": "m8f-f2-behavior-v1", "scope": canonical_scope,
                       "sessions": [{"id": r.id, "uuid": r.client_session_id, "revision": timestamp_text(r.client_updated_at),
                                    "manifestDigest": r.manifest_digest, "outcome": outcomes.get(r.id)} for r in rows]}
        digest = hashlib.sha256(json.dumps(digest_body, sort_keys=True, ensure_ascii=False, allow_nan=False,
                                           separators=(",", ":")).encode()).hexdigest()
        now = self.clock()
        if now.tzinfo is not None:
            now = now.astimezone(timezone.utc).replace(tzinfo=None)
        # Each accumulating tag has at most four valid facts; five selected tags fit the 20-row cap.
        small_tags = {tag["primaryTagId"] for tag in tags if tag["counts"]["behaviorValid"] < 5}
        evidence_rows = [r for r in rows if r.main_tag_server_id in small_tags and not reasons[r.id]]
        selected = {r.id for r in evidence_rows}
        evidence_rows += [r for r in rows if r.id not in selected][:20 - len(evidence_rows)]
        evidence_rows.sort(key=lambda r: (r.ended_at, r.client_session_id))
        return FocusTagReport.model_validate({"reportVersion": "focus-tag-report.v1", "policyVersion": "m8f-f2-behavior-v1",
            "scope": canonical_scope, "asOf": timestamp_text(now), "cohortDigest": digest, "cohortCount": len(rows), "tags": tags,
            "candidates": [], "evidence": [{"serverSessionId": r.id, "clientSessionId": r.client_session_id,
                "clientUpdatedAt": timestamp_text(r.client_updated_at), "primaryTagId": r.main_tag_server_id,
                "endedAt": timestamp_text(r.ended_at), "behaviorVersion": r.behavior_version,
                "behaviorValid": not reasons[r.id], "excludedReasons": reasons[r.id], "metrics": facts[r.id],
                "planResult": outcome(r)} for r in evidence_rows], "evidenceOmitted": len(rows) - len(evidence_rows),
            "limitations": ["DESCRIPTIVE_NOT_CAUSAL_OR_PREDICTIVE", "FIVE_IS_ENGINEERING_THRESHOLD_NOT_STATISTICAL_RELIABILITY",
                "ENDED_AT_UTC_HALF_OPEN_RANGE", "TARGET_COMPOSITION_MAY_DIFFER", "PLAN_RESULT_IS_TERMINAL_OBSERVATION_NOT_FINAL_OUTCOME",
                "MISSING_VALUES_ARE_NOT_ZERO", "EVIDENCE_PRIORITIZES_ACCUMULATING_VALID_FACTS",
                "RR_VALID_POLICY_AND_PLAN_ASSOCIATION_DEFERRED_TO_F3"]})
