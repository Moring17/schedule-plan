"""Versioned focus transport values; independent of Room and ORM models."""

import hashlib
import json
import re
from datetime import datetime, timezone
from typing import Annotated, Any, Literal, Self
from uuid import UUID
from datetime import timedelta

from pydantic import (
    BaseModel, BeforeValidator, ConfigDict, Field, PlainSerializer,
    StrictBool, StrictInt, StrictStr, model_validator,
)
from pydantic.alias_generators import to_camel

CONTRACT_VERSION = "focus-session-sync.v1"
DataType = Literal["EVENTS", "SENSOR_PACKETS", "SENSOR_GAPS", "HRV_WINDOWS", "LOCAL_SUGGESTIONS"]
Quality = Literal["SUFFICIENT", "INSUFFICIENT"]
QualityReason = Literal[
    "NO_RR", "TOO_FEW_VALID_RR", "COVERAGE_TOO_LOW", "REJECTION_RATIO_TOO_HIGH",
    "SENSOR_GAP", "FOCUS_EXCLUSION", "INVALID_TIMELINE",
]
Trend = Literal["WARMING_UP", "BASELINE_RANGE", "ELEVATED_SINGLE_WINDOW", "SUSTAINED_ELEVATION", "INDETERMINATE"]
TrendReason = Literal[
    "NOT_ENOUGH_BASELINE_WINDOWS", "CURRENT_WINDOW_UNAVAILABLE", "HIGH_HEART_RATE",
    "NON_CONSECUTIVE_ELEVATION", "INSUFFICIENT_FOCUS_DURATION", "SESSION_NOT_FOCUSING",
    "OPEN_EXCLUSION", "COOLDOWN_ACTIVE", "SUGGESTION_LIMIT_REACHED",
]


def parse_timestamp(value: Any) -> datetime:
    if not isinstance(value, str) or not re.fullmatch(
        r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z", value
    ):
        raise ValueError("UTC timestamp with three millisecond digits required")
    return datetime.fromisoformat(value.replace("Z", "+00:00"))


def timestamp_text(value: datetime) -> str:
    return value.replace(tzinfo=timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")


def canonical_uuid(value: Any) -> str:
    if not isinstance(value, str) or str(UUID(value)) != value:
        raise ValueError("canonical lower-case UUID required")
    return value


Timestamp = Annotated[datetime, BeforeValidator(parse_timestamp), PlainSerializer(timestamp_text, when_used="json")]
ClientId = Annotated[str, BeforeValidator(canonical_uuid)]
NonNegative = Annotated[StrictInt, Field(ge=0, le=2**63 - 1)]
Count = Annotated[StrictInt, Field(ge=0, le=2**31 - 1)]
PositiveId = Annotated[StrictInt, Field(gt=0, le=2**63 - 1)]
Number = Annotated[float, Field(strict=True, allow_inf_nan=False)]
Score = Annotated[Number, Field(ge=0, le=100)]
Ratio = Annotated[Number, Field(ge=0, le=1)]


class FocusValue(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, extra="forbid", allow_inf_nan=False)


class AnalysisVersions(FocusValue):
    behavior: Annotated[StrictStr, Field(min_length=1, max_length=64)]
    hrv: Annotated[StrictStr, Field(min_length=1, max_length=64)]
    trend: Annotated[StrictStr, Field(min_length=1, max_length=64)]


class SessionFacts(FocusValue):
    plan_server_id: PositiveId | None
    plan_title_snapshot: Annotated[StrictStr, Field(max_length=200)]
    main_tag_server_id: PositiveId | None
    main_tag_name_snapshot: Annotated[StrictStr, Field(max_length=100)]
    planned_start_at: Timestamp | None
    target_duration_millis: NonNegative
    started_at: Timestamp
    ended_at: Timestamp
    status: Literal["COMPLETED", "ENDED"]
    result: Literal["COMPLETED", "ENDED_EARLY"]
    created_at: Timestamp
    updated_at: Timestamp

    @model_validator(mode="after")
    def terminal(self) -> Self:
        if self.ended_at < self.started_at:
            raise ValueError("end precedes start")
        if (self.status == "COMPLETED") != (self.result == "COMPLETED"):
            raise ValueError("terminal status/result mismatch")
        return self


class BehaviorFacts(FocusValue):
    score_status: Literal["SCORED", "INSUFFICIENT_DURATION"]
    total_duration_millis: NonNegative
    evaluable_duration_millis: NonNegative
    effective_duration_millis: NonNegative
    longest_continuous_duration_millis: NonNegative
    abnormal_exit_duration_millis: NonNegative
    abnormal_exit_count: Count
    target_achievement_rate: Annotated[Number, Field(ge=0)] | None
    start_deviation_millis: StrictInt | None
    session_result: Literal["COMPLETED", "ENDED_EARLY"]
    effective_rate_score: Score | None
    continuity_score: Score | None
    distraction_control_score: Score | None
    total_score: Score | None

    @model_validator(mode="after")
    def score_rules(self) -> Self:
        scores = [self.effective_rate_score, self.continuity_score, self.distraction_control_score, self.total_score]
        if self.score_status == "SCORED" and any(s is None for s in scores):
            raise ValueError("scored session needs all scores")
        if self.score_status == "INSUFFICIENT_DURATION" and any(s is not None for s in scores):
            raise ValueError("insufficient session cannot have scores")
        if not (self.longest_continuous_duration_millis <= self.effective_duration_millis
                <= self.evaluable_duration_millis <= self.total_duration_millis):
            raise ValueError("invalid duration hierarchy")
        if self.abnormal_exit_duration_millis > self.total_duration_millis:
            raise ValueError("abnormal duration exceeds total")
        return self


class PhysiologySummary(FocusValue):
    capability: Literal["NONE", "BPM_ONLY", "RR_VALID", "RR_INSUFFICIENT"]
    unavailable_reasons: list[Literal["NO_SENSOR_SAMPLES", "NO_DEVICE_RR", "NO_SUFFICIENT_HRV_WINDOW"]]
    latest_quality: Quality | None
    latest_quality_reasons: list[QualityReason]
    latest_mean_heart_rate_bpm: Annotated[Number, Field(gt=0)] | None
    latest_rmssd_millis: Annotated[Number, Field(ge=0)] | None
    latest_sdnn_millis: Annotated[Number, Field(ge=0)] | None
    latest_load_score: Score | None
    latest_trend: Trend | None
    baseline_available: StrictBool

    @model_validator(mode="after")
    def availability(self) -> Self:
        reason = {"NONE": "NO_SENSOR_SAMPLES", "BPM_ONLY": "NO_DEVICE_RR",
                  "RR_INSUFFICIENT": "NO_SUFFICIENT_HRV_WINDOW"}.get(self.capability)
        if reason and reason not in self.unavailable_reasons:
            raise ValueError("missing capability reason")
        if self.latest_quality != "SUFFICIENT" and any(v is not None for v in (
            self.latest_rmssd_millis, self.latest_sdnn_millis, self.latest_load_score
        )):
            raise ValueError("unavailable HRV cannot have scores")
        if self.capability in {"NONE", "BPM_ONLY", "RR_INSUFFICIENT"} and self.latest_quality == "SUFFICIENT":
            raise ValueError("capability/quality mismatch")
        if self.capability == "NONE" and any(v is not None for v in (
            self.latest_quality, self.latest_mean_heart_rate_bpm, self.latest_trend
        )):
            raise ValueError("no sensor capability cannot have physiology")
        return self


class ExpectedRecords(FocusValue):
    events: Count
    sensor_packets: Count
    sensor_gaps: Count
    hrv_windows: Count
    local_suggestions: Count

    def domains(self) -> dict[str, int]:
        return {"EVENTS": self.events, "SENSOR_PACKETS": self.sensor_packets,
                "SENSOR_GAPS": self.sensor_gaps, "HRV_WINDOWS": self.hrv_windows,
                "LOCAL_SUGGESTIONS": self.local_suggestions}


class FocusSessionManifestV1(FocusValue):
    contract_version: Literal["focus-session-sync.v1"]
    client_session_id: ClientId
    client_updated_at: Timestamp
    analysis_versions: AnalysisVersions
    session: SessionFacts
    behavior: BehaviorFacts
    physiology_summary: PhysiologySummary
    expected_records: ExpectedRecords

    @model_validator(mode="after")
    def consistent(self) -> Self:
        if self.session.updated_at != self.client_updated_at:
            raise ValueError("revision mismatch")
        if self.behavior.session_result != self.session.result:
            raise ValueError("behavior result mismatch")
        elapsed = (self.session.ended_at - self.session.started_at) // timedelta(milliseconds=1)
        if self.behavior.total_duration_millis != elapsed:
            raise ValueError("total duration mismatch")
        if self.physiology_summary.capability == "NONE" and self.expected_records.sensor_packets:
            raise ValueError("NONE cannot expect sensor packets")
        return self


class EventRecord(FocusValue):
    event_key: Annotated[StrictStr, Field(pattern=r"^[0-9]{1,20}$")]
    type: Literal["SESSION_STARTED", "MANUAL_PAUSE", "SUGGESTED_BREAK", "ABNORMAL_EXIT", "SYSTEM_INTERRUPTION", "SESSION_COMPLETED", "SESSION_ENDED"]
    source: Literal["USER", "SYSTEM", "APP", "LOCAL_ALGORITHM"]
    started_at: Timestamp
    ended_at: Timestamp | None
    reason_code: Literal["SCREEN_PINNING_RELEASED", "LOCAL_REST_SUGGESTION", "OTHER"] | None
    related_window_ended_at: Timestamp | None

    @model_validator(mode="after")
    def interval(self) -> Self:
        if self.ended_at is not None and self.ended_at < self.started_at:
            raise ValueError("invalid event interval")
        if (self.reason_code == "LOCAL_REST_SUGGESTION") != (self.related_window_ended_at is not None):
            raise ValueError("related window requires local suggestion reason")
        return self


class SensorPacketRecord(FocusValue):
    connection_generation: Annotated[StrictInt, Field(ge=1, le=2**31-1)]
    sequence_no: NonNegative
    received_at: Timestamp
    heart_rate_bpm: Annotated[StrictInt, Field(gt=0, le=65535)]
    rr_source: Literal["DEVICE", "ABSENT"]
    rr_raw1024: list[Annotated[StrictInt, Field(ge=0, le=65535)]] = Field(alias="rrRaw1024")
    energy_expended: Annotated[StrictInt, Field(ge=0, le=65535)] | None
    sensor_contact: Literal["NOT_SUPPORTED", "DETECTED", "NOT_DETECTED"]

    @model_validator(mode="after")
    def rr_presence(self) -> Self:
        if (self.rr_source == "DEVICE") != bool(self.rr_raw1024):
            raise ValueError("RR source/array mismatch")
        return self


class SensorGapRecord(FocusValue):
    gap_key: Annotated[StrictStr, Field(pattern=r"^[0-9]{1,20}$")]
    started_at: Timestamp
    ended_at: Timestamp
    reason_code: Literal[
        "DISCONNECTED", "CONNECTING", "CONNECTION_FAILED", "BLUETOOTH_OFF",
        "PERMISSION_REQUIRED", "INCOMPATIBLE_DEVICE", "SERVICE_STOPPED",
        "STORAGE_UNAVAILABLE", "OTHER",
    ]

    @model_validator(mode="after")
    def interval(self) -> Self:
        if self.ended_at < self.started_at:
            raise ValueError("invalid gap interval")
        return self


class HrvWindowRecord(FocusValue):
    window_started_at: Timestamp
    window_ended_at: Timestamp
    mean_heart_rate_bpm: Annotated[Number, Field(gt=0)] | None
    valid_rr_count: Count
    total_rr_count: Count
    coverage: Ratio
    rejection_ratio: Ratio | None
    quality: Quality
    quality_reasons: list[QualityReason]
    rmssd_millis: Annotated[Number, Field(ge=0)] | None
    ln_rmssd: Number | None
    sdnn_millis: Annotated[Number, Field(ge=0)] | None
    hrv_algorithm_version: Annotated[StrictStr, Field(min_length=1, max_length=64)]
    baseline_mean_heart_rate_bpm: Annotated[Number, Field(gt=0)] | None
    baseline_ln_rmssd: Number | None
    current_load_score: Score | None
    trend: Trend
    trend_reasons: list[TrendReason]
    trend_algorithm_version: Annotated[StrictStr, Field(min_length=1, max_length=64)]

    @model_validator(mode="after")
    def window_rules(self) -> Self:
        if self.window_ended_at <= self.window_started_at or self.valid_rr_count > self.total_rr_count:
            raise ValueError("invalid HRV window")
        if self.quality == "INSUFFICIENT" and any(v is not None for v in (
            self.rmssd_millis, self.ln_rmssd, self.sdnn_millis, self.current_load_score
        )):
            raise ValueError("insufficient HRV must be null")
        if self.quality == "SUFFICIENT" and any(v is None for v in (self.rmssd_millis, self.ln_rmssd, self.sdnn_millis)):
            raise ValueError("sufficient HRV requires metrics")
        return self


class LocalSuggestionRecord(FocusValue):
    window_ended_at: Timestamp
    duration_minutes: Annotated[StrictInt, Field(gt=0, le=2**31-1)]
    generated_at: Timestamp
    status: Literal["PENDING", "ACCEPTED", "IGNORED"]
    responded_at: Timestamp | None
    source: Literal["LOCAL_ALGORITHM"]

    @model_validator(mode="after")
    def response_rules(self) -> Self:
        if (self.status == "PENDING") != (self.responded_at is None):
            raise ValueError("suggestion response mismatch")
        if self.responded_at is not None and self.responded_at < self.generated_at:
            raise ValueError("response precedes generation")
        return self


RECORD_MODELS = {"EVENTS": EventRecord, "SENSOR_PACKETS": SensorPacketRecord,
                 "SENSOR_GAPS": SensorGapRecord, "HRV_WINDOWS": HrvWindowRecord,
                 "LOCAL_SUGGESTIONS": LocalSuggestionRecord}


class JsonFloat(float):
    """Retain the wire token: Kotlin 1.0E-5 and Python 1e-05 are both valid."""
    def __new__(cls, token: str):
        value = super().__new__(cls, token)
        value.json_token = token
        return value


def compact_json(value: Any) -> str:
    if isinstance(value, JsonFloat):
        return value.json_token
    if isinstance(value, list):
        return "[" + ",".join(compact_json(item) for item in value) + "]"
    if isinstance(value, dict):
        return "{" + ",".join(compact_json(key) + ":" + compact_json(item)
                              for key, item in value.items()) + "}"
    return json.dumps(value, ensure_ascii=False, allow_nan=False, separators=(",", ":"))


def records_digest(data_type: str, records: list[dict[str, Any]]) -> str:
    """Declared field order, compact UTF-8; preserve raw JSON numeric types."""
    fields = RECORD_MODELS[data_type].model_fields
    keys = [field.alias or to_camel(name) for name, field in fields.items()]
    ordered = [{key: record[key] for key in keys} for record in records]
    body = compact_json(ordered)
    return hashlib.sha256(body.encode("utf-8")).hexdigest()


class FocusChunkV1(FocusValue):
    contract_version: Literal["focus-session-sync.v1"]
    client_session_id: ClientId
    client_updated_at: Timestamp
    data_type: DataType
    chunk_index: Count
    total_chunks: Annotated[StrictInt, Field(gt=0, le=2**31-1)]
    record_count: Annotated[StrictInt, Field(ge=1, le=250)]
    records_sha256: Annotated[StrictStr, Field(pattern=r"^[0-9a-f]{64}$")]
    records: list[dict[str, Any]] = Field(min_length=1, max_length=250)

    @model_validator(mode="after")
    def chunk_rules(self) -> Self:
        if self.chunk_index >= self.total_chunks or self.record_count != len(self.records):
            raise ValueError("chunk count/index mismatch")
        for record in self.records:
            RECORD_MODELS[self.data_type].model_validate(record)
        if records_digest(self.data_type, self.records) != self.records_sha256:
            raise ValueError("records digest mismatch")
        return self


class FocusDomainStatus(FocusValue):
    expected_records: Count
    required_records: Count
    received_records: Count
    received_chunks: list[Count]
    state: Literal["RAW_DISABLED", "NOT_REQUIRED", "PENDING", "COMPLETE"]


class FocusSyncStatus(FocusValue):
    server_session_id: PositiveId
    client_session_id: ClientId
    client_updated_at: Timestamp
    state: Literal["MANIFEST_ACCEPTED", "PARTIAL", "COMPLETE"]
    domains: dict[DataType, FocusDomainStatus]


class FocusSuccess(FocusValue):
    code: Literal[200]
    message: str
    data: FocusSyncStatus
