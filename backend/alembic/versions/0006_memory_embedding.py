"""Add nullable memory embedding columns."""

from alembic import op
import sqlalchemy as sa

revision = "0006_memory_embedding"
down_revision = "0005_memory_title"
branch_labels = None
depends_on = None


def upgrade():
    op.add_column(
        "memory_items",
        sa.Column("embedding", sa.Text(), nullable=True),
    )
    op.add_column(
        "memory_items",
        sa.Column("embedding_model", sa.String(64), nullable=True),
    )


def downgrade():
    op.drop_column("memory_items", "embedding_model")
    op.drop_column("memory_items", "embedding")
