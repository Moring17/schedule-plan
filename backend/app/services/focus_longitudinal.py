"""One bounded report interface owns cohort selection and descriptive policy."""
import hashlib
import json
import math
from collections import Counter
from datetime import timezone
from statistics import median
from sqlalchemy import select, func
from sqlalchemy.exc import DBAPIError
from app.models.focus import FocusSession, FocusEvent, FocusPlanOutcome, FocusHrvWindow, FocusSensorGap, utc_now
from app.schemas.focus import timestamp_text
from app.schemas.focus_report import FocusReportScope, FocusTagReport
from app.services.focus_ingestion import FocusError, OwnerContext, naive

BEHAVIOR_VERSION = "m8d-d1-behavior-v1"
MAX_SESSIONS = 5000
MAX_OUTPUT_BYTES = 64 * 1024
POLICY_VERSION = "m8f-f5-advice-v1"
HRV_VERSION = "m8d-d1-v1"
MAX_DERIVED_RECORDS = 20_000
RR_METRICS = {"meanHeartRateBpm": "mean_heart_rate_bpm", "lnRmssd": "ln_rmssd",
              "rmssdMillis": "rmssd_millis", "sdnnMillis": "sdnn_millis"}
EXCLUSION_TYPES = {"MANUAL_PAUSE", "SUGGESTED_BREAK", "SYSTEM_INTERRUPTION", "ABNORMAL_EXIT"}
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


def _plan_association(group, valid, outcomes, outcome):
    plans = {}
    for row in group:
        if row.plan_server_id is not None:
            plans.setdefault(row.plan_server_id, []).append(row)
    counts = {"identified": len(plans), "paired": 0, "done": 0, "notDone": 0,
              "cancelled": 0, "unknown": 0, "noBehavior": 0,
              "missingIdentitySessions": sum(r.plan_server_id is None for r in group)}
    done, not_done = [], []
    for plan_id, sessions in plans.items():
        # Only the supported behavior version can contribute an observation to its paired group.
        snapshots = [r for r in sessions if r.behavior_version == BEHAVIOR_VERSION and
                     outcomes.get(r.id, {}).get("observedAt") == timestamp_text(r.ended_at) and
                     outcomes.get(r.id, {}).get("clientUpdatedAt") == timestamp_text(r.client_updated_at)]
        chosen = snapshots[-1] if snapshots else None  # input order is stable endedAt/UUID
        eligible = [r for r in valid if r.plan_server_id == plan_id and
                    chosen is not None and (r.ended_at, r.client_session_id) <= (chosen.ended_at, chosen.client_session_id)]
        result = outcome(chosen) if chosen is not None else "UNKNOWN"
        if result == "UNKNOWN":
            counts["unknown"] += 1
        elif result == "CANCELLED":
            counts["cancelled"] += 1
        elif not eligible:
            counts["noBehavior"] += 1
        else:
            value = median(r.total_score for r in eligible)
            (done if result == "DONE" else not_done).append(value)
    counts.update(paired=len(done) + len(not_done), done=len(done), notDone=len(not_done))
    reason = ("NO_KNOWN_PAIRED_PLANS" if not counts["paired"] else
              "NEED_FIVE_BEHAVIOR_SESSIONS" if len(valid) < 5 else
              "NEED_FIVE_PAIRED_PLANS" if counts["paired"] < 5 else
              "NO_PLAN_RESULT_VARIATION" if not done or not not_done else
              "NEED_TWO_PLANS_PER_GROUP" if min(len(done), len(not_done)) < 2 else None)
    state = "READY" if reason is None else "UNAVAILABLE" if reason in {
        "NO_KNOWN_PAIRED_PLANS", "NO_PLAN_RESULT_VARIATION"} else "ACCUMULATING"
    return state, {"basis": "TERMINAL_PLAN_OBSERVATION_NOT_CAUSAL", "unavailableReason": reason,
                   "counts": counts, "done": distribution(done) if reason is None else None,
                   "notDone": distribution(not_done) if reason is None else None,
                   "difference": median(done) - median(not_done) if reason is None else None}


def _rr_summary(row, windows, events, gaps):
    reasons = []
    if exclusion(row):
        reasons.append("BEHAVIOR_NOT_VALID")
    if row.physiology_capability != "RR_VALID":
        reasons.append("NOT_RR_CAPABLE")
    if row.hrv_version != HRV_VERSION:
        reasons.append("UNSUPPORTED_HRV_VERSION")
    if reasons:
        return None, reasons, Counter()
    blocks = [(e.started_at, e.ended_at or row.ended_at) for e in events]
    blocks += [(g.started_at, g.ended_at) for g in gaps]
    selected, rejected = [], Counter()
    previous_end = None
    for window in sorted(windows, key=lambda w: (w.window_started_at, w.window_ended_at)):
        reason = None
        if window.hrv_algorithm_version != HRV_VERSION:
            reason = "UNSUPPORTED_WINDOW_VERSION"
        elif window.quality != "SUFFICIENT" or window.quality_reasons:
            reason = "WINDOW_QUALITY_UNAVAILABLE"
        elif not all(finite(getattr(window, column)) for column in RR_METRICS.values()) or not (
                0 < window.mean_heart_rate_bpm <= 120 and window.rmssd_millis >= 0 and window.sdnn_millis >= 0):
            reason = "WINDOW_METRIC_UNAVAILABLE_OR_HIGH_HR"
        elif not (30 <= window.valid_rr_count <= window.total_rr_count and
                  finite(window.coverage) and .70 <= window.coverage <= 1 and
                  finite(window.rejection_ratio) and 0 <= window.rejection_ratio <= .20):
            reason = "WINDOW_RR_QUALITY_GATE"
        elif not (row.started_at <= window.window_started_at < window.window_ended_at <= row.ended_at and
                  (window.window_ended_at - window.window_started_at).total_seconds() == 60):
            reason = "WINDOW_OUTSIDE_FOCUS_RANGE"
        elif any(start < window.window_ended_at and end > window.window_started_at for start, end in blocks):
            reason = "WINDOW_FOCUS_EXCLUSION_OR_SENSOR_GAP"
        elif previous_end is not None and window.window_started_at < previous_end:
            reason = "WINDOW_OVERLAP"
        if reason:
            rejected[reason] += 1
        else:
            selected.append(window)
            previous_end = window.window_ended_at
    if len(selected) < 2:
        return None, ["NEED_TWO_NONOVERLAPPING_WINDOWS"], rejected
    covered = sum(int((w.window_ended_at - w.window_started_at).total_seconds() * 1000) for w in selected)
    return {"windowCount": len(selected), "coveredMillis": covered,
            "fractionOfSessionElapsed": covered / row.total_duration_millis,
            "medianWindowCoverage": median(w.coverage for w in selected),
            **{name: median(getattr(w, column) for w in selected) for name, column in RR_METRICS.items()}}, [], rejected


def _physiology(group, summaries, reasons, rejected):
    valid = [r for r in group if summaries[r.id] is not None]
    def metrics(rows):
        return {name: distribution([summaries[r.id][name] for r in rows]) for name in RR_METRICS}
    ready = len(valid) >= 5
    comparison = None
    comparison_reason = "NEED_FIVE_RR_SESSIONS" if not ready else "NO_BEHAVIOR_VARIATION"
    if ready and min(r.total_score for r in valid) != max(r.total_score for r in valid):
        ordered = sorted(valid, key=lambda r: (r.total_score, r.ended_at, r.client_session_id))
        lower, higher = ordered[:len(valid) // 2], ordered[len(valid) // 2:]
        def period(rows):
            return {"n": len(rows), "firstEndedAt": timestamp_text(min(r.ended_at for r in rows)),
                    "lastEndedAt": timestamp_text(max(r.ended_at for r in rows)),
                    "metrics": metrics(rows) | {"totalScore": distribution([r.total_score for r in rows])}}
        low, high = period(lower), period(higher)
        comparison = {"basis": "LOWER_BEHAVIOR_HALF_VS_REMAINDER_NOT_CAUSAL", "lowerBehavior": low,
                      "higherBehavior": high, "medianDifference": {
                          name: high["metrics"][name]["median"] - low["metrics"][name]["median"] for name in RR_METRICS}}
        comparison_reason = None
    return valid, ("READY" if ready else "ACCUMULATING" if valid else "UNAVAILABLE"), {
        "version": HRV_VERSION, "unavailableReason": None if ready else
            "NEED_FIVE_RR_SESSIONS" if valid else "NO_RR_VALID_SESSIONS",
        "reasonCounts": dict(sorted(Counter(reason for r in group for reason in reasons[r.id]).items())),
        "versionCounts": dict(sorted(Counter(r.hrv_version for r in group).items())),
        "windowExclusionCounts": dict(sorted(sum((rejected[r.id] for r in group), Counter()).items())),
        "metrics": metrics(valid) if ready else None,
        "pairedBehaviorScore": distribution([r.total_score for r in valid]) if ready else None,
        "behaviorComparison": comparison, "comparisonUnavailableReason": comparison_reason}


def _historical_reference(row, valid, summaries):
    past = [r for r in valid if r.ended_at < row.started_at]
    ready = len(past) >= 5 and summaries[row.id] is not None
    metrics = {name: distribution([summaries[r.id][name] for r in past]) for name in RR_METRICS} if ready else None
    return {"basis": "SCOPE_PRIOR_SESSIONS_ENDED_BEFORE_CURRENT_START", "n": len(past),
            "state": "READY" if ready else "ACCUMULATING" if summaries[row.id] is not None else "UNAVAILABLE",
            "metrics": metrics, "difference": {
                name: summaries[row.id][name] - metrics[name]["median"] for name in RR_METRICS} if ready else None}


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
                windows, blocks, gaps = {}, {}, {}
                budget = MAX_DERIVED_RECORDS
                eligible_ids = [r.id for r in rows if not exclusion(r) and
                                r.physiology_capability == "RR_VALID" and r.hrv_version == HRV_VERSION]
                domain_facts = []
                for offset in range(0, len(eligible_ids), 500):
                    ids = eligible_ids[offset:offset + 500]
                    for model, mapping in [(FocusHrvWindow, windows), (FocusEvent, blocks), (FocusSensorGap, gaps)]:
                        query = select(model).where(model.focus_session_id.in_(ids))
                        if model is FocusEvent:
                            query = query.where(FocusEvent.type.in_(EXCLUSION_TYPES))
                        records = list(await self.db.scalars(query.order_by(model.focus_session_id, model.id).limit(budget + 1)))
                        if len(records) > budget:
                            raise FocusError("RANGE_TOO_BROAD", 422)
                        budget -= len(records)
                        for record in records:
                            mapping.setdefault(record.focus_session_id, []).append(record)
                            # Fingerprint all read derived facts; never expose their private event text.
                            domain_facts.append({"table": model.__tablename__, **{
                                c.name: timestamp_text(getattr(record, c.name)) if hasattr(getattr(record, c.name), "tzinfo")
                                else getattr(record, c.name) for c in model.__table__.columns
                                if c.name not in {"created_at", "updated_at"}}})
                result = self._assemble(rows, pauses, outcomes, scope, windows, blocks, gaps, domain_facts)
                if len(result.model_dump_json(by_alias=True).encode()) > MAX_OUTPUT_BYTES - 128:
                    raise FocusError("OUTPUT_TOO_LARGE", 422)
                return result
        except DBAPIError:
            raise FocusError("SERVER_UNAVAILABLE", 503, retryable=True) from None

    def _assemble(self, rows, pauses, outcomes, scope, windows, blocks, gaps, domain_facts):
        reasons = {r.id: exclusion(r) for r in rows}
        rr_summaries, rr_reasons, rr_rejected = {}, {}, {}
        for row in rows:
            rr_summaries[row.id], rr_reasons[row.id], rr_rejected[row.id] = _rr_summary(
                row, windows.get(row.id, []), blocks.get(row.id, []), gaps.get(row.id, []))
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
        rr_valid_by_tag = {}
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
            plan_state, plan_association = _plan_association(group, valid, outcomes, outcome)
            rr_valid, rr_state, physiology = _physiology(group, rr_summaries, rr_reasons, rr_rejected)
            rr_valid_by_tag[tag_id] = rr_valid
            tags.append({"primaryTagId": tag_id, "label": group[-1].main_tag_name_snapshot if group else None,
                "labelBasis": "LATEST_SESSION_NAME_SNAPSHOT",
                "counts": {"total": len(group), "behaviorValid": len(valid), "excluded": len(group) - len(valid),
                    "reasonCounts": dict(sorted(Counter(reason for r in group for reason in reasons[r.id]).items())),
                    "versionCounts": dict(sorted(Counter(r.behavior_version for r in group).items())),
                    "independentPlans": len({r.plan_server_id for r in group if r.plan_server_id is not None}),
                    "knownPlanOutcomes": known, "unknownPlanOutcomes": len(group) - known,
                    "rrCapability": sum(r.physiology_capability == "RR_VALID" for r in group), "rrValid": len(rr_valid)},
                "availability": {"behavior": "READY" if ready else "ACCUMULATING", "planAssociation": plan_state, "physiology": rr_state},
                "behavior": {"version": BEHAVIOR_VERSION, "metrics": metrics(valid) if ready else None,
                    "comparison": comparison, "targetComposition": [{"targetDurationMillis": value, "n": n} for value, n in composition[:10]],
                    "otherTargetCount": sum(n for _, n in composition[10:])},
                "planAssociation": plan_association,
                "physiology": physiology})
        canonical_scope = scope.model_dump(mode="json", by_alias=True)
        canonical_scope["primaryTagIds"] = sorted(scope.primary_tag_ids)
        digest_body = {"policyVersion": POLICY_VERSION, "scope": canonical_scope,
                       "derivedFacts": sorted(domain_facts, key=lambda d: (d["table"], d["focus_session_id"], d["id"])),
                       "sessions": [{"id": r.id, "uuid": r.client_session_id, "revision": timestamp_text(r.client_updated_at),
                                    "manifestDigest": r.manifest_digest, "outcome": outcomes.get(r.id)} for r in rows]}
        digest = hashlib.sha256(json.dumps(digest_body, sort_keys=True, ensure_ascii=False, allow_nan=False,
                                           separators=(",", ":")).encode()).hexdigest()
        candidates = []
        for tag in tags:
            if tag["availability"]["behavior"] != "READY":
                continue
            saved = tag["behavior"]["metrics"]
            continuous, target = saved["longestContinuousDurationMillis"], saved["targetDurationMillis"]
            presets = [n for n in (25, 45, 60) if min(continuous["n"], target["n"]) >= 5
                       and n * 60000 <= min(continuous["median"], target["median"])]
            if presets:
                parameter = presets[-1]
                identity = f"{POLICY_VERSION}:{digest}:{tag['primaryTagId']}:TRY_TARGET_DURATION:{parameter}"
                candidates.append({"candidateId": hashlib.sha256(identity.encode()).hexdigest(),
                    "kind": "TRY_TARGET_DURATION", "reason": "HISTORICAL_CONTINUOUS_AND_TARGET_ALLOW_PRESET",
                    "evidenceRef": {"primaryTagId": tag["primaryTagId"], "cohortDigest": digest,
                        "metrics": {"longestContinuousDurationMillis": continuous, "targetDurationMillis": target}},
                    "parameter": parameter, "unit": "MINUTES", "source": "DETERMINISTIC_REPORT_POLICY",
                    "limitations": ["TRIAL_NOT_PROVEN_EFFECT", "USER_CHOICE_NO_AUTOMATIC_EXECUTION"]})
            for kind, reason, metric, threshold in (
                ("REDUCE_INTERRUPTION", "REPEATED_ABNORMAL_EXITS", "abnormalExitCount", 1),
                ("PREPARE_START", "MEDIAN_LATE_START", "startDeviationMillis", 300000),
            ):
                fact = saved[metric]
                if fact["n"] >= 5 and fact["median"] >= threshold:
                    identity = f"{POLICY_VERSION}:{digest}:{tag['primaryTagId']}:{kind}:None"
                    candidates.append({"candidateId": hashlib.sha256(identity.encode()).hexdigest(),
                        "kind": kind, "reason": reason, "evidenceRef": {"primaryTagId": tag["primaryTagId"],
                            "cohortDigest": digest, "metrics": {metric: fact}}, "parameter": None, "unit": None,
                        "source": "DETERMINISTIC_REPORT_POLICY", "limitations": [
                            "TRIAL_NOT_PROVEN_EFFECT", "USER_CHOICE_NO_AUTOMATIC_EXECUTION"]})
        now = self.clock()
        if now.tzinfo is not None:
            now = now.astimezone(timezone.utc).replace(tzinfo=None)
        # Per tag, scarce RR facts are a subset of scarce behavior facts; at most four slots per tag.
        small_tags = {tag["primaryTagId"] for tag in tags if tag["counts"]["behaviorValid"] < 5}
        small_rr_tags = {tag["primaryTagId"] for tag in tags if 0 < tag["counts"]["rrValid"] < 5}
        evidence_rows = [r for r in rows if (r.main_tag_server_id in small_tags and not reasons[r.id]) or
                         (r.main_tag_server_id in small_rr_tags and rr_summaries[r.id] is not None)]
        selected = {r.id for r in evidence_rows}
        evidence_rows += [r for r in rows if r.id not in selected][:20 - len(evidence_rows)]
        evidence_rows.sort(key=lambda r: (r.ended_at, r.client_session_id))
        return FocusTagReport.model_validate({"reportVersion": "focus-tag-report.v1", "policyVersion": POLICY_VERSION,
            "scope": canonical_scope, "asOf": timestamp_text(now), "cohortDigest": digest, "cohortCount": len(rows), "tags": tags,
            "candidates": candidates[:3], "evidence": [{"serverSessionId": r.id, "clientSessionId": r.client_session_id,
                "clientUpdatedAt": timestamp_text(r.client_updated_at), "primaryTagId": r.main_tag_server_id,
                "endedAt": timestamp_text(r.ended_at), "behaviorVersion": r.behavior_version,
                "behaviorValid": not reasons[r.id], "excludedReasons": reasons[r.id], "metrics": facts[r.id],
                "planResult": outcome(r), "rrSummary": rr_summaries[r.id], "rrUnavailableReasons": rr_reasons[r.id],
                "historicalReference": _historical_reference(r, rr_valid_by_tag[r.main_tag_server_id], rr_summaries)
                } for r in evidence_rows], "evidenceOmitted": len(rows) - len(evidence_rows),
            "limitations": ["DESCRIPTIVE_NOT_CAUSAL_OR_PREDICTIVE", "FIVE_IS_ENGINEERING_THRESHOLD_NOT_STATISTICAL_RELIABILITY",
                "ENDED_AT_UTC_HALF_OPEN_RANGE", "TARGET_COMPOSITION_MAY_DIFFER", "PLAN_RESULT_IS_TERMINAL_OBSERVATION_NOT_FINAL_OUTCOME",
                "MISSING_VALUES_ARE_NOT_ZERO", "EVIDENCE_PRIORITIZES_ACCUMULATING_BEHAVIOR_OR_RR_FACTS",
                "RR_REFERENCE_IS_TASK_HISTORY_NOT_RESTING_OR_MEDICAL_BASELINE",
                "RR_WINDOWS_ARE_NOT_INDEPENDENT_SESSIONS", "HISTORICAL_REFERENCE_IS_SCOPE_BOUNDED",
                "NO_REALTIME_THRESHOLDS_OR_PLANS_ARE_CHANGED"]})
