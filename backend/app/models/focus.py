"""Focus persistence facts; transport schemas are defined separately."""

from datetime import datetime, timezone

import sqlalchemy as sa
from sqlalchemy.dialects.mysql import DATETIME

from app.database import Base

UTCDateTime = sa.DateTime().with_variant(DATETIME(fsp=3), "mysql")


def utc_now() -> datetime:
    return datetime.now(timezone.utc).replace(tzinfo=None)


class FocusSession(Base):
    __tablename__ = "focus_sessions"
    __table_args__ = (
        sa.UniqueConstraint("owner_id", "client_session_id", name="uq_focus_owner_client"),
        sa.CheckConstraint("ended_at >= started_at", name="ck_focus_session_time"),
        sa.CheckConstraint("owner_id > 0", name="ck_focus_owner"),
        sa.CheckConstraint("ingestion_state IN ('MANIFEST_ACCEPTED', 'PARTIAL', 'COMPLETE')", name="ck_focus_state"),
        sa.CheckConstraint("effective_duration_millis >= 0 AND effective_duration_millis <= evaluable_duration_millis AND evaluable_duration_millis <= total_duration_millis AND longest_continuous_duration_millis >= 0 AND longest_continuous_duration_millis <= effective_duration_millis AND abnormal_exit_duration_millis >= 0 AND abnormal_exit_duration_millis <= total_duration_millis AND target_duration_millis >= 0 AND abnormal_exit_count >= 0", name="ck_focus_durations"),
        sa.CheckConstraint("expected_events >= 0 AND expected_sensor_packets >= 0 AND expected_sensor_gaps >= 0 AND expected_hrv_windows >= 0 AND expected_local_suggestions >= 0", name="ck_focus_expected"),
        sa.CheckConstraint("(score_status = 'INSUFFICIENT_DURATION' AND effective_rate_score IS NULL AND continuity_score IS NULL AND distraction_control_score IS NULL AND total_score IS NULL) OR (score_status = 'SCORED' AND effective_rate_score IS NOT NULL AND continuity_score IS NOT NULL AND distraction_control_score IS NOT NULL AND total_score IS NOT NULL AND effective_rate_score BETWEEN 0 AND 100 AND continuity_score BETWEEN 0 AND 100 AND distraction_control_score BETWEEN 0 AND 100 AND total_score BETWEEN 0 AND 100)", name="ck_focus_scores"),
    )
    id = sa.Column(sa.BigInteger(), nullable=False, primary_key=True, autoincrement=True)
    created_at = sa.Column(UTCDateTime, nullable=False, default=utc_now)
    updated_at = sa.Column(UTCDateTime, nullable=False, default=utc_now, onupdate=utc_now)
    owner_id = sa.Column(sa.BigInteger(), nullable=False)
    client_session_id = sa.Column(sa.String(36), nullable=False)
    client_updated_at = sa.Column(UTCDateTime, nullable=False)
    contract_version = sa.Column(sa.String(64), nullable=False)
    manifest_digest = sa.Column(sa.String(64), nullable=False)
    ingestion_state = sa.Column(sa.String(24), nullable=False)
    raw_enabled = sa.Column(sa.Boolean(), nullable=False)
    completed_at = sa.Column(UTCDateTime, nullable=True)
    behavior_version = sa.Column(sa.String(64), nullable=False)
    hrv_version = sa.Column(sa.String(64), nullable=False)
    trend_version = sa.Column(sa.String(64), nullable=False)
    plan_server_id = sa.Column(sa.BigInteger(), nullable=True)
    plan_title_snapshot = sa.Column(sa.String(200), nullable=False)
    main_tag_server_id = sa.Column(sa.BigInteger(), nullable=True)
    main_tag_name_snapshot = sa.Column(sa.String(100), nullable=False)
    planned_start_at = sa.Column(UTCDateTime, nullable=True)
    target_duration_millis = sa.Column(sa.BigInteger(), nullable=False)
    started_at = sa.Column(UTCDateTime, nullable=False)
    ended_at = sa.Column(UTCDateTime, nullable=False)
    session_status = sa.Column(sa.String(16), nullable=False)
    session_result = sa.Column(sa.String(16), nullable=False)
    client_created_at = sa.Column(UTCDateTime, nullable=False)
    score_status = sa.Column(sa.String(32), nullable=False)
    total_duration_millis = sa.Column(sa.BigInteger(), nullable=False)
    evaluable_duration_millis = sa.Column(sa.BigInteger(), nullable=False)
    effective_duration_millis = sa.Column(sa.BigInteger(), nullable=False)
    longest_continuous_duration_millis = sa.Column(sa.BigInteger(), nullable=False)
    abnormal_exit_duration_millis = sa.Column(sa.BigInteger(), nullable=False)
    abnormal_exit_count = sa.Column(sa.BigInteger(), nullable=False)
    target_achievement_rate = sa.Column(sa.Double(), nullable=True)
    start_deviation_millis = sa.Column(sa.BigInteger(), nullable=True)
    effective_rate_score = sa.Column(sa.Double(), nullable=True)
    continuity_score = sa.Column(sa.Double(), nullable=True)
    distraction_control_score = sa.Column(sa.Double(), nullable=True)
    total_score = sa.Column(sa.Double(), nullable=True)
    physiology_capability = sa.Column(sa.String(24), nullable=False)
    unavailable_reasons_json = sa.Column(sa.JSON(), nullable=False)
    latest_quality = sa.Column(sa.String(16), nullable=True)
    latest_quality_reasons_json = sa.Column(sa.JSON(), nullable=False)
    latest_mean_heart_rate_bpm = sa.Column(sa.Double(), nullable=True)
    latest_rmssd_millis = sa.Column(sa.Double(), nullable=True)
    latest_sdnn_millis = sa.Column(sa.Double(), nullable=True)
    latest_load_score = sa.Column(sa.Double(), nullable=True)
    latest_trend = sa.Column(sa.String(32), nullable=True)
    baseline_available = sa.Column(sa.Boolean(), nullable=False)
    expected_events = sa.Column(sa.BigInteger(), nullable=False)
    expected_sensor_packets = sa.Column(sa.BigInteger(), nullable=False)
    expected_sensor_gaps = sa.Column(sa.BigInteger(), nullable=False)
    expected_hrv_windows = sa.Column(sa.BigInteger(), nullable=False)
    expected_local_suggestions = sa.Column(sa.BigInteger(), nullable=False)


class FocusPlanOutcome(Base):
    __tablename__ = "focus_plan_outcomes"
    focus_session_id = sa.Column(sa.BigInteger(), sa.ForeignKey("focus_sessions.id", ondelete="CASCADE"), primary_key=True)
    owner_id = sa.Column(sa.BigInteger(), nullable=False)
    payload_json = sa.Column(sa.JSON(), nullable=False)
    payload_digest = sa.Column(sa.String(64), nullable=False)
    created_at = sa.Column(UTCDateTime, nullable=False, default=utc_now)


class FocusEvent(Base):
    __tablename__ = "focus_events"
    __table_args__ = (
        sa.UniqueConstraint("focus_session_id", "event_key", name="uq_focus_event"),
        sa.Index("ix_focus_event_time", "focus_session_id", "started_at"),
        sa.CheckConstraint("ended_at IS NULL OR ended_at >= started_at", name="ck_focus_event_time"),
    )
    id = sa.Column(sa.BigInteger(), nullable=False, primary_key=True, autoincrement=True)
    created_at = sa.Column(UTCDateTime, nullable=False, default=utc_now)
    updated_at = sa.Column(UTCDateTime, nullable=False, default=utc_now, onupdate=utc_now)
    focus_session_id = sa.Column(sa.BigInteger(), sa.ForeignKey("focus_sessions.id", ondelete="CASCADE"), nullable=False)
    event_key = sa.Column(sa.String(20), nullable=False)
    type = sa.Column(sa.String(32), nullable=False)
    source = sa.Column(sa.String(24), nullable=False)
    started_at = sa.Column(UTCDateTime, nullable=False)
    ended_at = sa.Column(UTCDateTime, nullable=True)
    reason_code = sa.Column(sa.String(32), nullable=True)
    related_window_ended_at = sa.Column(UTCDateTime, nullable=True)


class FocusHrSample(Base):
    __tablename__ = "focus_hr_samples"
    __table_args__ = (
        sa.UniqueConstraint("focus_session_id", "connection_generation", "sequence_no", name="uq_focus_hr_packet"),
        sa.Index("ix_focus_hr_time", "focus_session_id", "received_at"),
        sa.Index("ix_focus_hr_retention", "received_at", "id"),
        sa.CheckConstraint("heart_rate_bpm > 0 AND connection_generation >= 1 AND sequence_no >= 0", name="ck_focus_hr_values"),
    )
    id = sa.Column(sa.BigInteger(), nullable=False, primary_key=True, autoincrement=True)
    created_at = sa.Column(UTCDateTime, nullable=False, default=utc_now)
    updated_at = sa.Column(UTCDateTime, nullable=False, default=utc_now, onupdate=utc_now)
    focus_session_id = sa.Column(sa.BigInteger(), sa.ForeignKey("focus_sessions.id", ondelete="CASCADE"), nullable=False)
    connection_generation = sa.Column(sa.BigInteger(), nullable=False)
    sequence_no = sa.Column(sa.BigInteger(), nullable=False)
    received_at = sa.Column(UTCDateTime, nullable=False)
    heart_rate_bpm = sa.Column(sa.BigInteger(), nullable=False)
    rr_source = sa.Column(sa.String(8), nullable=False)
    energy_expended = sa.Column(sa.BigInteger(), nullable=True)
    sensor_contact = sa.Column(sa.String(16), nullable=False)


class FocusRrSample(Base):
    __tablename__ = "focus_rr_samples"
    __table_args__ = (
        sa.UniqueConstraint("focus_session_id", "connection_generation", "sequence_no", "rr_index", name="uq_focus_rr_interval"),
        sa.Index("ix_focus_rr_time", "focus_session_id", "received_at"),
        sa.Index("ix_focus_rr_retention", "received_at", "id"),
        sa.CheckConstraint("rr_raw_1024 BETWEEN 0 AND 65535 AND rr_index >= 0", name="ck_focus_rr_values"),
    )
    id = sa.Column(sa.BigInteger(), nullable=False, primary_key=True, autoincrement=True)
    created_at = sa.Column(UTCDateTime, nullable=False, default=utc_now)
    updated_at = sa.Column(UTCDateTime, nullable=False, default=utc_now, onupdate=utc_now)
    focus_session_id = sa.Column(sa.BigInteger(), sa.ForeignKey("focus_sessions.id", ondelete="CASCADE"), nullable=False)
    connection_generation = sa.Column(sa.BigInteger(), nullable=False)
    sequence_no = sa.Column(sa.BigInteger(), nullable=False)
    rr_index = sa.Column(sa.BigInteger(), nullable=False)
    rr_raw_1024 = sa.Column(sa.BigInteger(), nullable=False)
    received_at = sa.Column(UTCDateTime, nullable=False)


class FocusSensorGap(Base):
    __tablename__ = "focus_sensor_gaps"
    __table_args__ = (
        sa.UniqueConstraint("focus_session_id", "gap_key", name="uq_focus_gap"),
        sa.Index("ix_focus_gap_time", "focus_session_id", "started_at"),
        sa.CheckConstraint("ended_at >= started_at", name="ck_focus_gap_time"),
    )
    id = sa.Column(sa.BigInteger(), nullable=False, primary_key=True, autoincrement=True)
    created_at = sa.Column(UTCDateTime, nullable=False, default=utc_now)
    updated_at = sa.Column(UTCDateTime, nullable=False, default=utc_now, onupdate=utc_now)
    focus_session_id = sa.Column(sa.BigInteger(), sa.ForeignKey("focus_sessions.id", ondelete="CASCADE"), nullable=False)
    gap_key = sa.Column(sa.String(20), nullable=False)
    started_at = sa.Column(UTCDateTime, nullable=False)
    ended_at = sa.Column(UTCDateTime, nullable=False)
    reason_code = sa.Column(sa.String(32), nullable=False)


class FocusHrvWindow(Base):
    __tablename__ = "focus_hrv_windows"
    __table_args__ = (
        sa.UniqueConstraint("focus_session_id", "window_ended_at", name="uq_focus_window"),
        sa.CheckConstraint("window_ended_at > window_started_at AND valid_rr_count >= 0 AND valid_rr_count <= total_rr_count AND coverage BETWEEN 0 AND 1", name="ck_focus_window_values"),
        sa.CheckConstraint("quality = 'SUFFICIENT' OR (quality = 'INSUFFICIENT' AND rmssd_millis IS NULL AND ln_rmssd IS NULL AND sdnn_millis IS NULL AND current_load_score IS NULL)", name="ck_focus_window_quality"),
    )
    id = sa.Column(sa.BigInteger(), nullable=False, primary_key=True, autoincrement=True)
    created_at = sa.Column(UTCDateTime, nullable=False, default=utc_now)
    updated_at = sa.Column(UTCDateTime, nullable=False, default=utc_now, onupdate=utc_now)
    focus_session_id = sa.Column(sa.BigInteger(), sa.ForeignKey("focus_sessions.id", ondelete="CASCADE"), nullable=False)
    window_started_at = sa.Column(UTCDateTime, nullable=False)
    window_ended_at = sa.Column(UTCDateTime, nullable=False)
    mean_heart_rate_bpm = sa.Column(sa.Double(), nullable=True)
    valid_rr_count = sa.Column(sa.BigInteger(), nullable=False)
    total_rr_count = sa.Column(sa.BigInteger(), nullable=False)
    coverage = sa.Column(sa.Double(), nullable=False)
    rejection_ratio = sa.Column(sa.Double(), nullable=True)
    quality = sa.Column(sa.String(16), nullable=False)
    quality_reasons = sa.Column(sa.JSON(), nullable=False)
    rmssd_millis = sa.Column(sa.Double(), nullable=True)
    ln_rmssd = sa.Column(sa.Double(), nullable=True)
    sdnn_millis = sa.Column(sa.Double(), nullable=True)
    hrv_algorithm_version = sa.Column(sa.String(64), nullable=False)
    baseline_mean_heart_rate_bpm = sa.Column(sa.Double(), nullable=True)
    baseline_ln_rmssd = sa.Column(sa.Double(), nullable=True)
    current_load_score = sa.Column(sa.Double(), nullable=True)
    trend = sa.Column(sa.String(32), nullable=False)
    trend_reasons = sa.Column(sa.JSON(), nullable=False)
    trend_algorithm_version = sa.Column(sa.String(64), nullable=False)


class FocusLocalSuggestion(Base):
    __tablename__ = "focus_local_suggestions"
    __table_args__ = (
        sa.UniqueConstraint("focus_session_id", "window_ended_at", name="uq_focus_suggestion"),
        sa.Index("ix_focus_suggestion_time", "focus_session_id", "generated_at"),
        sa.CheckConstraint("duration_minutes > 0", name="ck_focus_suggestion_duration"),
    )
    id = sa.Column(sa.BigInteger(), nullable=False, primary_key=True, autoincrement=True)
    created_at = sa.Column(UTCDateTime, nullable=False, default=utc_now)
    updated_at = sa.Column(UTCDateTime, nullable=False, default=utc_now, onupdate=utc_now)
    focus_session_id = sa.Column(sa.BigInteger(), sa.ForeignKey("focus_sessions.id", ondelete="CASCADE"), nullable=False)
    window_ended_at = sa.Column(UTCDateTime, nullable=False)
    duration_minutes = sa.Column(sa.BigInteger(), nullable=False)
    generated_at = sa.Column(UTCDateTime, nullable=False)
    status = sa.Column(sa.String(16), nullable=False)
    responded_at = sa.Column(UTCDateTime, nullable=True)
    source = sa.Column(sa.String(24), nullable=False)


class FocusChunkReceipt(Base):
    __tablename__ = "focus_chunk_receipts"
    __table_args__ = (
        sa.UniqueConstraint("focus_session_id", "client_updated_at", "data_type", "chunk_index", name="uq_focus_chunk"),
        sa.CheckConstraint("chunk_index >= 0 AND chunk_index < total_chunks AND record_count BETWEEN 1 AND 250", name="ck_focus_chunk_values"),
    )
    id = sa.Column(sa.BigInteger(), nullable=False, primary_key=True, autoincrement=True)
    created_at = sa.Column(UTCDateTime, nullable=False, default=utc_now)
    updated_at = sa.Column(UTCDateTime, nullable=False, default=utc_now, onupdate=utc_now)
    focus_session_id = sa.Column(sa.BigInteger(), sa.ForeignKey("focus_sessions.id", ondelete="CASCADE"), nullable=False)
    client_updated_at = sa.Column(UTCDateTime, nullable=False)
    data_type = sa.Column(sa.String(24), nullable=False)
    chunk_index = sa.Column(sa.BigInteger(), nullable=False)
    total_chunks = sa.Column(sa.BigInteger(), nullable=False)
    record_count = sa.Column(sa.BigInteger(), nullable=False)
    records_sha256 = sa.Column(sa.String(64), nullable=False)
    record_keys = sa.Column(sa.JSON(), nullable=False)
    received_at = sa.Column(UTCDateTime, nullable=False)


class FocusRetentionRun(Base):
    __tablename__ = "focus_retention_runs"
    id = sa.Column(sa.BigInteger(), nullable=False, primary_key=True, autoincrement=True)
    created_at = sa.Column(UTCDateTime, nullable=False, default=utc_now)
    updated_at = sa.Column(UTCDateTime, nullable=False, default=utc_now, onupdate=utc_now)
    started_at = sa.Column(UTCDateTime, nullable=False)
    finished_at = sa.Column(UTCDateTime, nullable=True)
    cutoff_at = sa.Column(UTCDateTime, nullable=False)
    batch_size = sa.Column(sa.BigInteger(), nullable=False)
    deleted_hr_count = sa.Column(sa.BigInteger(), nullable=False)
    deleted_rr_count = sa.Column(sa.BigInteger(), nullable=False)
    status = sa.Column(sa.String(16), nullable=False)
    error_code = sa.Column(sa.String(64), nullable=True)


class FocusAdvice(Base):
    __tablename__ = "focus_advice"
    __table_args__ = (sa.Index("ix_focus_advice_owner", "owner_id", "id"),
        sa.CheckConstraint("owner_id > 0", name="ck_focus_advice_owner"),
        sa.CheckConstraint("state IN ('PROPOSED', 'ACCEPTED', 'IGNORED', 'APPLIED')", name="ck_focus_advice_state"))
    id = sa.Column(sa.BigInteger(), primary_key=True, autoincrement=True)
    owner_id = sa.Column(sa.BigInteger(), nullable=False)
    payload_json = sa.Column(sa.JSON(), nullable=False)
    state = sa.Column(sa.String(16), nullable=False)
    created_at = sa.Column(UTCDateTime, nullable=False)
    decided_at = sa.Column(UTCDateTime, nullable=True)


class FocusAdviceRequest(Base):
    __tablename__ = "focus_advice_requests"
    __table_args__ = (sa.UniqueConstraint("owner_id", "request_id", name="uq_focus_advice_request"),)
    id = sa.Column(sa.BigInteger(), primary_key=True, autoincrement=True)
    owner_id = sa.Column(sa.BigInteger(), nullable=False)
    request_id = sa.Column(sa.String(36), nullable=False)
    payload_digest = sa.Column(sa.String(64), nullable=False)
    response_json = sa.Column(sa.JSON(), nullable=True)
    created_at = sa.Column(UTCDateTime, nullable=False)


class FocusAdviceApplied(Base):
    __tablename__ = "focus_advice_applications"
    __table_args__ = (sa.UniqueConstraint("advice_id", "focus_session_id", name="uq_focus_advice_application"),)
    id = sa.Column(sa.BigInteger(), primary_key=True, autoincrement=True)
    owner_id = sa.Column(sa.BigInteger(), nullable=False)
    advice_id = sa.Column(sa.BigInteger(), sa.ForeignKey("focus_advice.id", ondelete="RESTRICT"), nullable=False)
    focus_session_id = sa.Column(sa.BigInteger(), sa.ForeignKey("focus_sessions.id", ondelete="RESTRICT"), nullable=False)
    client_session_id = sa.Column(sa.String(36), nullable=False)
    client_updated_at = sa.Column(UTCDateTime, nullable=False)
    started_at = sa.Column(UTCDateTime, nullable=False)
    actual_target_duration_millis = sa.Column(sa.BigInteger(), nullable=False)
    recorded_at = sa.Column(UTCDateTime, nullable=False)
