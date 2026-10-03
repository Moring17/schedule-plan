"""Optional immutable plan snapshots; old focus manifests are untouched."""
from alembic import op
import sqlalchemy as sa
from sqlalchemy.dialects.mysql import DATETIME

revision = "0008_focus_plan_outcome"
down_revision = "0007_focus_sync_v1"
branch_labels = None
depends_on = None


def upgrade():
    op.create_table("focus_plan_outcomes",
        sa.Column("focus_session_id", sa.BigInteger(), sa.ForeignKey("focus_sessions.id", ondelete="CASCADE"), primary_key=True),
        sa.Column("owner_id", sa.BigInteger(), nullable=False),
        sa.Column("payload_json", sa.JSON(), nullable=False),
        sa.Column("payload_digest", sa.String(64), nullable=False),
        sa.Column("created_at", sa.DateTime().with_variant(DATETIME(fsp=3), "mysql"), nullable=False))


def downgrade():
    op.drop_table("focus_plan_outcomes")
