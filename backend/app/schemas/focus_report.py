"""Bounded, read-only tag report. No owner, raw data or executable advice."""
from datetime import timedelta
from typing import Annotated, Literal
from pydantic import Field, model_validator
from app.schemas.focus import FocusValue, PositiveId, Timestamp, Count, Number, ClientId


class FocusReportScope(FocusValue):
    primary_tag_ids: Annotated[list[PositiveId], Field(min_length=1, max_length=5)]
    date_from: Timestamp
    date_to: Timestamp

    @model_validator(mode="after")
    def bounded(self):
        if len(set(self.primary_tag_ids)) != len(self.primary_tag_ids):
            raise ValueError("duplicate tag identity")
        if not timedelta(0) < self.date_to - self.date_from <= timedelta(days=180):
            raise ValueError("range must be positive and at most 180 days")
        return self


class Metric(FocusValue):
    n: Count
    missing: Count
    median: Number | None
    min: Number | None
    max: Number | None


class ObservationPeriod(FocusValue):
    n: Count
    first_ended_at: Timestamp
    last_ended_at: Timestamp
    metrics: dict[str, Metric]


class BehaviorComparison(FocusValue):
    basis: Literal["EARLIER_FLOOR_HALF_VS_REMAINDER"]
    earlier: ObservationPeriod
    later: ObservationPeriod
    median_difference: dict[str, Number | None]


class TargetComposition(FocusValue):
    target_duration_millis: int
    n: Count


class ReportBehavior(FocusValue):
    version: Literal["m8d-d1-behavior-v1"]
    metrics: dict[str, Metric] | None
    comparison: BehaviorComparison | None
    target_composition: Annotated[list[TargetComposition], Field(max_length=10)]
    other_target_count: Count


class ReportCounts(FocusValue):
    total: Count
    behavior_valid: Count
    excluded: Count
    reason_counts: dict[str, Count]
    version_counts: dict[str, Count]
    independent_plans: Count
    known_plan_outcomes: Count
    unknown_plan_outcomes: Count
    rr_capability: Count
    rr_valid: Count


class ReportAvailability(FocusValue):
    behavior: Literal["READY", "ACCUMULATING"]
    plan_association: Literal["READY", "ACCUMULATING", "UNAVAILABLE"]
    physiology: Literal["READY", "ACCUMULATING", "UNAVAILABLE"]


class SessionRRSummary(FocusValue):
    window_count: Count
    covered_millis: int
    fraction_of_session_elapsed: Number
    median_window_coverage: Number
    mean_heart_rate_bpm: Number
    ln_rmssd: Number
    rmssd_millis: Number
    sdnn_millis: Number


class HistoricalReference(FocusValue):
    basis: Literal["SCOPE_PRIOR_SESSIONS_ENDED_BEFORE_CURRENT_START"]
    state: Literal["READY", "ACCUMULATING", "UNAVAILABLE"]
    n: Count
    metrics: dict[str, Metric] | None
    difference: dict[str, Number] | None


class PhysiologyComparison(FocusValue):
    basis: Literal["LOWER_BEHAVIOR_HALF_VS_REMAINDER_NOT_CAUSAL"]
    lower_behavior: ObservationPeriod
    higher_behavior: ObservationPeriod
    median_difference: dict[str, Number]


class ReportPhysiology(FocusValue):
    version: Literal["m8d-d1-v1"]
    unavailable_reason: Literal["NO_RR_VALID_SESSIONS", "NEED_FIVE_RR_SESSIONS"] | None
    reason_counts: dict[str, Count]
    version_counts: dict[str, Count]
    window_exclusion_counts: dict[str, Count]
    metrics: dict[str, Metric] | None
    paired_behavior_score: Metric | None
    behavior_comparison: PhysiologyComparison | None
    comparison_unavailable_reason: Literal["NEED_FIVE_RR_SESSIONS", "NO_BEHAVIOR_VARIATION"] | None


class PlanPairCounts(FocusValue):
    identified: Count
    paired: Count
    done: Count
    not_done: Count
    cancelled: Count
    unknown: Count
    no_behavior: Count
    missing_identity_sessions: Count


class PlanAssociation(FocusValue):
    basis: Literal["TERMINAL_PLAN_OBSERVATION_NOT_CAUSAL"]
    unavailable_reason: Literal["NO_KNOWN_PAIRED_PLANS", "NEED_FIVE_BEHAVIOR_SESSIONS",
        "NEED_FIVE_PAIRED_PLANS", "NO_PLAN_RESULT_VARIATION", "NEED_TWO_PLANS_PER_GROUP"] | None
    counts: PlanPairCounts
    done: Metric | None
    not_done: Metric | None
    difference: Number | None


class ReportTag(FocusValue):
    primary_tag_id: PositiveId
    label: Annotated[str | None, Field(max_length=100)]
    label_basis: Literal["LATEST_SESSION_NAME_SNAPSHOT"]
    counts: ReportCounts
    availability: ReportAvailability
    behavior: ReportBehavior
    plan_association: PlanAssociation
    physiology: ReportPhysiology


class ReportEvidence(FocusValue):
    server_session_id: PositiveId
    client_session_id: ClientId
    client_updated_at: Timestamp
    primary_tag_id: PositiveId
    ended_at: Timestamp
    behavior_version: str
    behavior_valid: bool
    excluded_reasons: list[str]
    metrics: dict[str, Number | None]
    plan_result: Literal["DONE", "TODO", "IN_PROGRESS", "CANCELLED", "UNKNOWN"]
    rr_summary: SessionRRSummary | None
    rr_unavailable_reasons: list[str]
    historical_reference: HistoricalReference


class FocusTagReport(FocusValue):
    report_version: Literal["focus-tag-report.v1"]
    policy_version: Literal["m8f-f3-longitudinal-v1"]
    scope: FocusReportScope
    as_of: Timestamp
    cohort_digest: Annotated[str, Field(pattern=r"^[0-9a-f]{64}$")]
    cohort_count: Count
    tags: Annotated[list[ReportTag], Field(min_length=1, max_length=5)]
    candidates: Annotated[list[dict], Field(max_length=0)]
    evidence: Annotated[list[ReportEvidence], Field(max_length=20)]
    evidence_omitted: Count
    limitations: list[str]


class FocusTagReportSuccess(FocusValue):
    code: Literal[200]
    message: str
    data: FocusTagReport
