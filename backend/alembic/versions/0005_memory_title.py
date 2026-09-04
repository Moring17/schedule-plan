"""Add a user-facing title to memory items.

Revision ID: 0005_memory_title
Revises: 0004_memory_lifecycle
"""

from alembic import op
import sqlalchemy as sa


revision = "0005_memory_title"
down_revision = "0004_memory_lifecycle"
branch_labels = None
depends_on = None


def upgrade() -> None:
    bind = op.get_bind()
    columns = {column["name"] for column in sa.inspect(bind).get_columns("memory_items")}
    if "title" not in columns:
        op.add_column(
            "memory_items",
            sa.Column("title", sa.String(length=120), server_default="", nullable=False),
        )
        excerpt = "SUBSTR(content, 1, 120)" if bind.dialect.name == "sqlite" else "LEFT(content, 120)"
        op.execute(f"UPDATE memory_items SET title = {excerpt} WHERE title = ''")


def downgrade() -> None:
    bind = op.get_bind()
    columns = {column["name"] for column in sa.inspect(bind).get_columns("memory_items")}
    if "title" in columns:
        op.drop_column("memory_items", "title")
