"""Read-only summary contract; no raw physiology or model-generated conclusions."""

from typing import Literal

from app.schemas.focus import (
    AnalysisVersions, BehaviorFacts, ClientId, Count, FocusSyncStatus, FocusValue, LocalSuggestionRecord,
    Number, PhysiologySummary, PositiveId, SessionFacts, Timestamp, TrendReason,
)


class SummarySession(SessionFacts):
    target_achieved: bool | None


class HeartRateStatistics(FocusValue):
    statistic_basis: Literal["PACKET_ARITHMETIC_MEAN"]
    expected_packet_count: Count
    retained_packet_count: Count
    mean_bpm: Number | None
    min_bpm: Number | None
    max_bpm: Number | None
    unavailable_reason: Literal["NO_SENSOR_SAMPLES", "RAW_DISABLED", "RAW_SAMPLES_NOT_RETAINED"] | None


class WindowQualityCounts(FocusValue):
    sufficient: Count
    insufficient: Count


class SummaryPhysiology(PhysiologySummary):
    heart_rate: HeartRateStatistics
    window_quality_counts: WindowQualityCounts
    latest_window_ended_at: Timestamp | None
    latest_trend_reasons: list[TrendReason] | None


class InterruptionSummary(FocusValue):
    manual_pause_count: Count
    suggested_break_count: Count
    system_interruption_count: Count
    abnormal_exit_count: Count


class SummaryRestSuggestion(LocalSuggestionRecord):
    break_started_at: Timestamp | None
    break_ended_at: Timestamp | None
    ended_with_session: bool | None


class PlanOutcome(FocusValue):
    plan_server_id: PositiveId | None
    result: None
    unavailable_reason: Literal["NOT_CAPTURED_IN_SYNC_V1"]


class SummaryDataSources(FocusValue):
    session: Literal["ANDROID_SYNC_MANIFEST"]
    behavior: Literal["ANDROID_SYNC_MANIFEST"]
    physiology: Literal["ANDROID_SYNC_MANIFEST"]
    heart_rate: Literal["RETAINED_HR_PACKETS"]
    window_quality: Literal["SYNCED_HRV_WINDOWS"]
    interruptions: Literal["SYNCED_EVENTS"]
    rest_suggestions: Literal["SYNCED_LOCAL_SUGGESTIONS_AND_EVENTS"]
    plan_outcome: Literal["NOT_CAPTURED_IN_SYNC_V1"]


class FocusSessionSummary(FocusValue):
    summary_version: Literal["focus-session-summary.v1"]
    contract_version: Literal["focus-session-sync.v1"]
    server_session_id: PositiveId
    client_session_id: ClientId
    client_updated_at: Timestamp
    generated_at: Timestamp
    analysis_versions: AnalysisVersions
    session: SummarySession
    behavior: BehaviorFacts
    physiology: SummaryPhysiology
    sync: FocusSyncStatus
    interruptions: InterruptionSummary
    rest_suggestions: list[SummaryRestSuggestion]
    plan_outcome: PlanOutcome
    data_sources: SummaryDataSources


class FocusSummarySuccess(FocusValue):
    code: Literal[200]
    message: str
    data: FocusSessionSummary
