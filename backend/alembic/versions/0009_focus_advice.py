"""Verified optional long-term advice; no old facts are backfilled."""
from alembic import op
import sqlalchemy as sa
from sqlalchemy.dialects.mysql import DATETIME

revision = "0009_focus_advice"
down_revision = "0008_focus_plan_outcome"
branch_labels = None
depends_on = None


def upgrade():
    stamp = sa.DateTime().with_variant(DATETIME(fsp=3), "mysql")
    op.create_table("focus_advice",
        sa.Column("id", sa.BigInteger(), primary_key=True, autoincrement=True),
        sa.Column("owner_id", sa.BigInteger(), nullable=False),
        sa.Column("payload_json", sa.JSON(), nullable=False),
        sa.Column("state", sa.String(16), nullable=False),
        sa.Column("created_at", stamp, nullable=False),
        sa.Column("decided_at", stamp, nullable=True),
        sa.CheckConstraint("owner_id > 0", name="ck_focus_advice_owner"),
        sa.CheckConstraint("state IN ('PROPOSED', 'ACCEPTED', 'IGNORED', 'APPLIED')", name="ck_focus_advice_state"))
    op.create_index("ix_focus_advice_owner", "focus_advice", ["owner_id", "id"])
    op.create_table("focus_advice_requests",
        sa.Column("id", sa.BigInteger(), primary_key=True, autoincrement=True),
        sa.Column("owner_id", sa.BigInteger(), nullable=False),
        sa.Column("request_id", sa.String(36), nullable=False),
        sa.Column("payload_digest", sa.String(64), nullable=False),
        sa.Column("response_json", sa.JSON(), nullable=True),
        sa.Column("created_at", stamp, nullable=False),
        sa.UniqueConstraint("owner_id", "request_id", name="uq_focus_advice_request"))
    op.create_table("focus_advice_applications",
        sa.Column("id", sa.BigInteger(), primary_key=True, autoincrement=True),
        sa.Column("owner_id", sa.BigInteger(), nullable=False),
        sa.Column("advice_id", sa.BigInteger(), sa.ForeignKey("focus_advice.id", ondelete="RESTRICT"), nullable=False),
        sa.Column("focus_session_id", sa.BigInteger(), sa.ForeignKey("focus_sessions.id", ondelete="RESTRICT"), nullable=False),
        sa.Column("client_session_id", sa.String(36), nullable=False),
        sa.Column("client_updated_at", stamp, nullable=False),
        sa.Column("started_at", stamp, nullable=False),
        sa.Column("actual_target_duration_millis", sa.BigInteger(), nullable=False),
        sa.Column("recorded_at", stamp, nullable=False),
        sa.UniqueConstraint("advice_id", "focus_session_id", name="uq_focus_advice_application"))


def downgrade():
    op.drop_table("focus_advice_applications")
    op.drop_table("focus_advice_requests")
    op.drop_table("focus_advice")
