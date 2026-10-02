"""Focus sync v1 tables; immutable snapshot, MySQL DDL is non-transactional."""

from alembic import op
import sqlalchemy as sa
from sqlalchemy.dialects.mysql import DATETIME

revision = "0007_focus_sync_v1"
down_revision = "0006_memory_embedding"
branch_labels = None
depends_on = None

UTCDateTime = sa.DateTime().with_variant(DATETIME(fsp=3), "mysql")


def upgrade() -> None:
    op.create_table(
        "focus_sessions",
        sa.Column("id", sa.BigInteger(), nullable=False, primary_key=True, autoincrement=True),
        sa.Column("created_at", UTCDateTime, nullable=False),
        sa.Column("updated_at", UTCDateTime, nullable=False),
        sa.Column("owner_id", sa.BigInteger(), nullable=False),
        sa.Column("client_session_id", sa.String(36), nullable=False),
        sa.Column("client_updated_at", UTCDateTime, nullable=False),
        sa.Column("contract_version", sa.String(64), nullable=False),
        sa.Column("manifest_digest", sa.String(64), nullable=False),
        sa.Column("ingestion_state", sa.String(24), nullable=False),
        sa.Column("raw_enabled", sa.Boolean(), nullable=False),
        sa.Column("completed_at", UTCDateTime, nullable=True),
        sa.Column("behavior_version", sa.String(64), nullable=False),
        sa.Column("hrv_version", sa.String(64), nullable=False),
        sa.Column("trend_version", sa.String(64), nullable=False),
        sa.Column("plan_server_id", sa.BigInteger(), nullable=True),
        sa.Column("plan_title_snapshot", sa.String(200), nullable=False),
        sa.Column("main_tag_server_id", sa.BigInteger(), nullable=True),
        sa.Column("main_tag_name_snapshot", sa.String(100), nullable=False),
        sa.Column("planned_start_at", UTCDateTime, nullable=True),
        sa.Column("target_duration_millis", sa.BigInteger(), nullable=False),
        sa.Column("started_at", UTCDateTime, nullable=False),
        sa.Column("ended_at", UTCDateTime, nullable=False),
        sa.Column("session_status", sa.String(16), nullable=False),
        sa.Column("session_result", sa.String(16), nullable=False),
        sa.Column("client_created_at", UTCDateTime, nullable=False),
        sa.Column("score_status", sa.String(32), nullable=False),
        sa.Column("total_duration_millis", sa.BigInteger(), nullable=False),
        sa.Column("evaluable_duration_millis", sa.BigInteger(), nullable=False),
        sa.Column("effective_duration_millis", sa.BigInteger(), nullable=False),
        sa.Column("longest_continuous_duration_millis", sa.BigInteger(), nullable=False),
        sa.Column("abnormal_exit_duration_millis", sa.BigInteger(), nullable=False),
        sa.Column("abnormal_exit_count", sa.BigInteger(), nullable=False),
        sa.Column("target_achievement_rate", sa.Double(), nullable=True),
        sa.Column("start_deviation_millis", sa.BigInteger(), nullable=True),
        sa.Column("effective_rate_score", sa.Double(), nullable=True),
        sa.Column("continuity_score", sa.Double(), nullable=True),
        sa.Column("distraction_control_score", sa.Double(), nullable=True),
        sa.Column("total_score", sa.Double(), nullable=True),
        sa.Column("physiology_capability", sa.String(24), nullable=False),
        sa.Column("unavailable_reasons_json", sa.JSON(), nullable=False),
        sa.Column("latest_quality", sa.String(16), nullable=True),
        sa.Column("latest_quality_reasons_json", sa.JSON(), nullable=False),
        sa.Column("latest_mean_heart_rate_bpm", sa.Double(), nullable=True),
        sa.Column("latest_rmssd_millis", sa.Double(), nullable=True),
        sa.Column("latest_sdnn_millis", sa.Double(), nullable=True),
        sa.Column("latest_load_score", sa.Double(), nullable=True),
        sa.Column("latest_trend", sa.String(32), nullable=True),
        sa.Column("baseline_available", sa.Boolean(), nullable=False),
        sa.Column("expected_events", sa.BigInteger(), nullable=False),
        sa.Column("expected_sensor_packets", sa.BigInteger(), nullable=False),
        sa.Column("expected_sensor_gaps", sa.BigInteger(), nullable=False),
        sa.Column("expected_hrv_windows", sa.BigInteger(), nullable=False),
        sa.Column("expected_local_suggestions", sa.BigInteger(), nullable=False),
        sa.UniqueConstraint("owner_id", "client_session_id", name="uq_focus_owner_client"),
        sa.CheckConstraint("ended_at >= started_at", name="ck_focus_session_time"),
        sa.CheckConstraint("owner_id > 0", name="ck_focus_owner"),
        sa.CheckConstraint("ingestion_state IN ('MANIFEST_ACCEPTED', 'PARTIAL', 'COMPLETE')", name="ck_focus_state"),
        sa.CheckConstraint("effective_duration_millis >= 0 AND effective_duration_millis <= evaluable_duration_millis AND evaluable_duration_millis <= total_duration_millis AND longest_continuous_duration_millis >= 0 AND longest_continuous_duration_millis <= effective_duration_millis AND abnormal_exit_duration_millis >= 0 AND abnormal_exit_duration_millis <= total_duration_millis AND target_duration_millis >= 0 AND abnormal_exit_count >= 0", name="ck_focus_durations"),
        sa.CheckConstraint("expected_events >= 0 AND expected_sensor_packets >= 0 AND expected_sensor_gaps >= 0 AND expected_hrv_windows >= 0 AND expected_local_suggestions >= 0", name="ck_focus_expected"),
        sa.CheckConstraint("(score_status = 'INSUFFICIENT_DURATION' AND effective_rate_score IS NULL AND continuity_score IS NULL AND distraction_control_score IS NULL AND total_score IS NULL) OR (score_status = 'SCORED' AND effective_rate_score IS NOT NULL AND continuity_score IS NOT NULL AND distraction_control_score IS NOT NULL AND total_score IS NOT NULL AND effective_rate_score BETWEEN 0 AND 100 AND continuity_score BETWEEN 0 AND 100 AND distraction_control_score BETWEEN 0 AND 100 AND total_score BETWEEN 0 AND 100)", name="ck_focus_scores"),
    )
    op.create_table(
        "focus_events",
        sa.Column("id", sa.BigInteger(), nullable=False, primary_key=True, autoincrement=True),
        sa.Column("created_at", UTCDateTime, nullable=False),
        sa.Column("updated_at", UTCDateTime, nullable=False),
        sa.Column("focus_session_id", sa.BigInteger(), sa.ForeignKey("focus_sessions.id", ondelete="CASCADE"), nullable=False),
        sa.Column("event_key", sa.String(20), nullable=False),
        sa.Column("type", sa.String(32), nullable=False),
        sa.Column("source", sa.String(24), nullable=False),
        sa.Column("started_at", UTCDateTime, nullable=False),
        sa.Column("ended_at", UTCDateTime, nullable=True),
        sa.Column("reason_code", sa.String(32), nullable=True),
        sa.Column("related_window_ended_at", UTCDateTime, nullable=True),
        sa.UniqueConstraint("focus_session_id", "event_key", name="uq_focus_event"),
        sa.CheckConstraint("ended_at IS NULL OR ended_at >= started_at", name="ck_focus_event_time"),
    )
    op.create_index("ix_focus_event_time", "focus_events", ["focus_session_id", "started_at"])
    op.create_table(
        "focus_hr_samples",
        sa.Column("id", sa.BigInteger(), nullable=False, primary_key=True, autoincrement=True),
        sa.Column("created_at", UTCDateTime, nullable=False),
        sa.Column("updated_at", UTCDateTime, nullable=False),
        sa.Column("focus_session_id", sa.BigInteger(), sa.ForeignKey("focus_sessions.id", ondelete="CASCADE"), nullable=False),
        sa.Column("connection_generation", sa.BigInteger(), nullable=False),
        sa.Column("sequence_no", sa.BigInteger(), nullable=False),
        sa.Column("received_at", UTCDateTime, nullable=False),
        sa.Column("heart_rate_bpm", sa.BigInteger(), nullable=False),
        sa.Column("rr_source", sa.String(8), nullable=False),
        sa.Column("energy_expended", sa.BigInteger(), nullable=True),
        sa.Column("sensor_contact", sa.String(16), nullable=False),
        sa.UniqueConstraint("focus_session_id", "connection_generation", "sequence_no", name="uq_focus_hr_packet"),
        sa.CheckConstraint("heart_rate_bpm > 0 AND connection_generation >= 1 AND sequence_no >= 0", name="ck_focus_hr_values"),
    )
    op.create_index("ix_focus_hr_time", "focus_hr_samples", ["focus_session_id", "received_at"])
    op.create_index("ix_focus_hr_retention", "focus_hr_samples", ["received_at", "id"])
    op.create_table(
        "focus_rr_samples",
        sa.Column("id", sa.BigInteger(), nullable=False, primary_key=True, autoincrement=True),
        sa.Column("created_at", UTCDateTime, nullable=False),
        sa.Column("updated_at", UTCDateTime, nullable=False),
        sa.Column("focus_session_id", sa.BigInteger(), sa.ForeignKey("focus_sessions.id", ondelete="CASCADE"), nullable=False),
        sa.Column("connection_generation", sa.BigInteger(), nullable=False),
        sa.Column("sequence_no", sa.BigInteger(), nullable=False),
        sa.Column("rr_index", sa.BigInteger(), nullable=False),
        sa.Column("rr_raw_1024", sa.BigInteger(), nullable=False),
        sa.Column("received_at", UTCDateTime, nullable=False),
        sa.UniqueConstraint("focus_session_id", "connection_generation", "sequence_no", "rr_index", name="uq_focus_rr_interval"),
        sa.CheckConstraint("rr_raw_1024 BETWEEN 0 AND 65535 AND rr_index >= 0", name="ck_focus_rr_values"),
    )
    op.create_index("ix_focus_rr_time", "focus_rr_samples", ["focus_session_id", "received_at"])
    op.create_index("ix_focus_rr_retention", "focus_rr_samples", ["received_at", "id"])
    op.create_table(
        "focus_sensor_gaps",
        sa.Column("id", sa.BigInteger(), nullable=False, primary_key=True, autoincrement=True),
        sa.Column("created_at", UTCDateTime, nullable=False),
        sa.Column("updated_at", UTCDateTime, nullable=False),
        sa.Column("focus_session_id", sa.BigInteger(), sa.ForeignKey("focus_sessions.id", ondelete="CASCADE"), nullable=False),
        sa.Column("gap_key", sa.String(20), nullable=False),
        sa.Column("started_at", UTCDateTime, nullable=False),
        sa.Column("ended_at", UTCDateTime, nullable=False),
        sa.Column("reason_code", sa.String(32), nullable=False),
        sa.UniqueConstraint("focus_session_id", "gap_key", name="uq_focus_gap"),
        sa.CheckConstraint("ended_at >= started_at", name="ck_focus_gap_time"),
    )
    op.create_index("ix_focus_gap_time", "focus_sensor_gaps", ["focus_session_id", "started_at"])
    op.create_table(
        "focus_hrv_windows",
        sa.Column("id", sa.BigInteger(), nullable=False, primary_key=True, autoincrement=True),
        sa.Column("created_at", UTCDateTime, nullable=False),
        sa.Column("updated_at", UTCDateTime, nullable=False),
        sa.Column("focus_session_id", sa.BigInteger(), sa.ForeignKey("focus_sessions.id", ondelete="CASCADE"), nullable=False),
        sa.Column("window_started_at", UTCDateTime, nullable=False),
        sa.Column("window_ended_at", UTCDateTime, nullable=False),
        sa.Column("mean_heart_rate_bpm", sa.Double(), nullable=True),
        sa.Column("valid_rr_count", sa.BigInteger(), nullable=False),
        sa.Column("total_rr_count", sa.BigInteger(), nullable=False),
        sa.Column("coverage", sa.Double(), nullable=False),
        sa.Column("rejection_ratio", sa.Double(), nullable=True),
        sa.Column("quality", sa.String(16), nullable=False),
        sa.Column("quality_reasons", sa.JSON(), nullable=False),
        sa.Column("rmssd_millis", sa.Double(), nullable=True),
        sa.Column("ln_rmssd", sa.Double(), nullable=True),
        sa.Column("sdnn_millis", sa.Double(), nullable=True),
        sa.Column("hrv_algorithm_version", sa.String(64), nullable=False),
        sa.Column("baseline_mean_heart_rate_bpm", sa.Double(), nullable=True),
        sa.Column("baseline_ln_rmssd", sa.Double(), nullable=True),
        sa.Column("current_load_score", sa.Double(), nullable=True),
        sa.Column("trend", sa.String(32), nullable=False),
        sa.Column("trend_reasons", sa.JSON(), nullable=False),
        sa.Column("trend_algorithm_version", sa.String(64), nullable=False),
        sa.UniqueConstraint("focus_session_id", "window_ended_at", name="uq_focus_window"),
        sa.CheckConstraint("window_ended_at > window_started_at AND valid_rr_count >= 0 AND valid_rr_count <= total_rr_count AND coverage BETWEEN 0 AND 1", name="ck_focus_window_values"),
        sa.CheckConstraint("quality = 'SUFFICIENT' OR (quality = 'INSUFFICIENT' AND rmssd_millis IS NULL AND ln_rmssd IS NULL AND sdnn_millis IS NULL AND current_load_score IS NULL)", name="ck_focus_window_quality"),
    )
    op.create_table(
        "focus_local_suggestions",
        sa.Column("id", sa.BigInteger(), nullable=False, primary_key=True, autoincrement=True),
        sa.Column("created_at", UTCDateTime, nullable=False),
        sa.Column("updated_at", UTCDateTime, nullable=False),
        sa.Column("focus_session_id", sa.BigInteger(), sa.ForeignKey("focus_sessions.id", ondelete="CASCADE"), nullable=False),
        sa.Column("window_ended_at", UTCDateTime, nullable=False),
        sa.Column("duration_minutes", sa.BigInteger(), nullable=False),
        sa.Column("generated_at", UTCDateTime, nullable=False),
        sa.Column("status", sa.String(16), nullable=False),
        sa.Column("responded_at", UTCDateTime, nullable=True),
        sa.Column("source", sa.String(24), nullable=False),
        sa.UniqueConstraint("focus_session_id", "window_ended_at", name="uq_focus_suggestion"),
        sa.CheckConstraint("duration_minutes > 0", name="ck_focus_suggestion_duration"),
    )
    op.create_index("ix_focus_suggestion_time", "focus_local_suggestions", ["focus_session_id", "generated_at"])
    op.create_table(
        "focus_chunk_receipts",
        sa.Column("id", sa.BigInteger(), nullable=False, primary_key=True, autoincrement=True),
        sa.Column("created_at", UTCDateTime, nullable=False),
        sa.Column("updated_at", UTCDateTime, nullable=False),
        sa.Column("focus_session_id", sa.BigInteger(), sa.ForeignKey("focus_sessions.id", ondelete="CASCADE"), nullable=False),
        sa.Column("client_updated_at", UTCDateTime, nullable=False),
        sa.Column("data_type", sa.String(24), nullable=False),
        sa.Column("chunk_index", sa.BigInteger(), nullable=False),
        sa.Column("total_chunks", sa.BigInteger(), nullable=False),
        sa.Column("record_count", sa.BigInteger(), nullable=False),
        sa.Column("records_sha256", sa.String(64), nullable=False),
        sa.Column("record_keys", sa.JSON(), nullable=False),
        sa.Column("received_at", UTCDateTime, nullable=False),
        sa.UniqueConstraint("focus_session_id", "client_updated_at", "data_type", "chunk_index", name="uq_focus_chunk"),
        sa.CheckConstraint("chunk_index >= 0 AND chunk_index < total_chunks AND record_count BETWEEN 1 AND 250", name="ck_focus_chunk_values"),
    )
    op.create_table(
        "focus_retention_runs",
        sa.Column("id", sa.BigInteger(), nullable=False, primary_key=True, autoincrement=True),
        sa.Column("created_at", UTCDateTime, nullable=False),
        sa.Column("updated_at", UTCDateTime, nullable=False),
        sa.Column("started_at", UTCDateTime, nullable=False),
        sa.Column("finished_at", UTCDateTime, nullable=True),
        sa.Column("cutoff_at", UTCDateTime, nullable=False),
        sa.Column("batch_size", sa.BigInteger(), nullable=False),
        sa.Column("deleted_hr_count", sa.BigInteger(), nullable=False),
        sa.Column("deleted_rr_count", sa.BigInteger(), nullable=False),
        sa.Column("status", sa.String(16), nullable=False),
        sa.Column("error_code", sa.String(64), nullable=True),
    )


def downgrade() -> None:
    op.drop_table("focus_retention_runs")
    op.drop_table("focus_chunk_receipts")
    op.drop_table("focus_local_suggestions")
    op.drop_table("focus_hrv_windows")
    op.drop_table("focus_sensor_gaps")
    op.drop_table("focus_rr_samples")
    op.drop_table("focus_hr_samples")
    op.drop_table("focus_events")
    op.drop_table("focus_sessions")
