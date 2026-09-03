"""memory lifecycle fields

Revision ID: 0004_memory_lifecycle
Revises: 0003_user_profile
Create Date: 2026-09-03
"""

from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa

revision: str = "0004_memory_lifecycle"
down_revision: Union[str, None] = "0003_user_profile"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    # MySQL 的 DDL 非事务：开发机曾在第四列失败后留下前三列，
    # 因此按当前列集合补齐，迁移可以安全重试。
    columns = {column["name"] for column in sa.inspect(op.get_bind()).get_columns("memory_items")}
    if "layer" not in columns:
        op.add_column(
            "memory_items",
            sa.Column("layer", sa.String(length=2), server_default="L2", nullable=False),
        )
    if "status" not in columns:
        op.add_column(
            "memory_items",
            sa.Column("status", sa.String(length=16), server_default="approved", nullable=False),
        )
    if "injection_enabled" not in columns:
        op.add_column(
            "memory_items",
            sa.Column(
                "injection_enabled",
                sa.Boolean(),
                server_default=sa.text("1"),
                nullable=False,
            ),
        )
    if "source_message_ids" not in columns:
        op.add_column(
            "memory_items",
            sa.Column("source_message_ids", sa.String(length=2000), server_default="[]", nullable=False),
        )
    # 历史记忆保持原有召回语义：全部已审核、默认启用，层级按既有 importance 映射。
    op.execute(
        "UPDATE memory_items SET layer = CASE "
        "WHEN importance >= 5 THEN 'L3' "
        "WHEN importance >= 3 THEN 'L2' ELSE 'L1' END"
    )


def downgrade() -> None:
    op.drop_column("memory_items", "source_message_ids")
    op.drop_column("memory_items", "injection_enabled")
    op.drop_column("memory_items", "status")
    op.drop_column("memory_items", "layer")
