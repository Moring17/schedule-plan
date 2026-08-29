"""ai companion schema

Revision ID: 0002_ai_companion
Revises: 0001_initial
Create Date: 2026-08-28

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa

revision: str = "0002_ai_companion"
down_revision: Union[str, None] = "0001_initial"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def _ts_cols() -> list[sa.Column]:
    return [
        sa.Column(
            "created_at",
            sa.DateTime(),
            server_default=sa.text("CURRENT_TIMESTAMP"),
            nullable=False,
        ),
        sa.Column(
            "updated_at",
            sa.DateTime(),
            server_default=sa.text("CURRENT_TIMESTAMP"),
            nullable=False,
        ),
    ]


def upgrade() -> None:
    # plans 表加 AI 协作来源标识
    op.add_column(
        "plans",
        sa.Column("source", sa.String(length=10), server_default="user", nullable=False),
    )

    op.create_table(
        "ai_messages",
        sa.Column("id", sa.Integer(), autoincrement=True, nullable=False),
        sa.Column("session_id", sa.String(length=50), nullable=False),
        sa.Column("role", sa.String(length=20), nullable=False),
        sa.Column("content", sa.Text(), nullable=False),
        sa.Column("thinking", sa.Text(), nullable=True),
        sa.Column("tool_calls", sa.Text(), nullable=True),
        *_ts_cols(),
        sa.PrimaryKeyConstraint("id"),
    )
    op.create_index("ix_ai_messages_session_id", "ai_messages", ["session_id"])

    op.create_table(
        "whispers",
        sa.Column("id", sa.Integer(), autoincrement=True, nullable=False),
        sa.Column("who", sa.String(length=10), nullable=False),
        sa.Column("text", sa.String(length=2000), nullable=False),
        *_ts_cols(),
        sa.PrimaryKeyConstraint("id"),
    )

    op.create_table(
        "cal_events",
        sa.Column("id", sa.Integer(), autoincrement=True, nullable=False),
        sa.Column("date", sa.Date(), nullable=False),
        sa.Column("text", sa.String(length=200), nullable=False),
        sa.Column("time", sa.String(length=10), nullable=True),
        sa.Column("yearly", sa.Boolean(), server_default=sa.text("0"), nullable=False),
        sa.Column("special", sa.Boolean(), server_default=sa.text("0"), nullable=False),
        *_ts_cols(),
        sa.PrimaryKeyConstraint("id"),
    )
    op.create_index("ix_cal_events_date", "cal_events", ["date"])

    op.create_table(
        "cal_moods",
        sa.Column("id", sa.Integer(), autoincrement=True, nullable=False),
        sa.Column("date", sa.Date(), nullable=False),
        sa.Column("mood", sa.String(length=20), nullable=False),
        sa.Column("note", sa.String(length=500), nullable=True),
        *_ts_cols(),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("date", name="uq_cal_moods_date"),
    )

    op.create_table(
        "story_entries",
        sa.Column("id", sa.Integer(), autoincrement=True, nullable=False),
        sa.Column("date", sa.Date(), nullable=False),
        sa.Column("title", sa.String(length=200), nullable=True),
        sa.Column("content", sa.Text(), nullable=False),
        sa.Column("keywords", sa.String(length=500), nullable=True),
        sa.Column("intensity", sa.Integer(), server_default=sa.text("3"), nullable=False),
        sa.Column("valence", sa.Integer(), server_default=sa.text("0"), nullable=False),
        sa.Column("arousal", sa.Integer(), server_default=sa.text("3"), nullable=False),
        sa.Column("unresolved", sa.Boolean(), server_default=sa.text("0"), nullable=False),
        sa.Column("resolved_at", sa.DateTime(), nullable=True),
        *_ts_cols(),
        sa.PrimaryKeyConstraint("id"),
    )
    op.create_index("ix_story_entries_date", "story_entries", ["date"])

    op.create_table(
        "night_notes",
        sa.Column("id", sa.Integer(), autoincrement=True, nullable=False),
        sa.Column("date", sa.Date(), nullable=False),
        sa.Column("time", sa.String(length=10), nullable=False),
        sa.Column("content", sa.Text(), nullable=False),
        *_ts_cols(),
        sa.PrimaryKeyConstraint("id"),
    )
    op.create_index("ix_night_notes_date", "night_notes", ["date"])

    op.create_table(
        "her_diary",
        sa.Column("id", sa.Integer(), autoincrement=True, nullable=False),
        sa.Column("text", sa.Text(), nullable=False),
        *_ts_cols(),
        sa.PrimaryKeyConstraint("id"),
    )

    op.create_table(
        "diary_quotes",
        sa.Column("id", sa.Integer(), autoincrement=True, nullable=False),
        sa.Column("quote", sa.Text(), nullable=False),
        sa.Column("note", sa.Text(), nullable=True),
        sa.Column("ref_date", sa.Date(), nullable=True),
        sa.Column("retired_at", sa.DateTime(), nullable=True),
        *_ts_cols(),
        sa.PrimaryKeyConstraint("id"),
    )

    op.create_table(
        "ai_notifications",
        sa.Column("id", sa.Integer(), autoincrement=True, nullable=False),
        sa.Column("type", sa.String(length=20), server_default=sa.text("'ai'"), nullable=False),
        sa.Column("title", sa.String(length=200), nullable=False),
        sa.Column("body", sa.Text(), nullable=False),
        sa.Column("read", sa.Boolean(), server_default=sa.text("0"), nullable=False),
        sa.Column("delivered_at", sa.DateTime(), nullable=True),
        *_ts_cols(),
        sa.PrimaryKeyConstraint("id"),
    )

    op.create_table(
        "memory_items",
        sa.Column("id", sa.Integer(), autoincrement=True, nullable=False),
        sa.Column("type", sa.String(length=30), server_default=sa.text("'event'"), nullable=False),
        sa.Column("content", sa.Text(), nullable=False),
        sa.Column("importance", sa.Integer(), server_default=sa.text("3"), nullable=False),
        sa.Column("is_unresolved", sa.Boolean(), server_default=sa.text("0"), nullable=False),
        sa.Column("ref_date", sa.Date(), nullable=True),
        sa.Column("tags", sa.String(length=500), nullable=True),
        sa.Column("source", sa.String(length=50), nullable=True),
        sa.Column("access_count", sa.Integer(), server_default=sa.text("0"), nullable=False),
        sa.Column("last_access_at", sa.DateTime(), nullable=True),
        sa.Column("resolved_at", sa.DateTime(), nullable=True),
        *_ts_cols(),
        sa.PrimaryKeyConstraint("id"),
    )

    op.create_table(
        "conversation_summaries",
        sa.Column("id", sa.Integer(), autoincrement=True, nullable=False),
        sa.Column("session_id", sa.String(length=50), nullable=False),
        sa.Column("period", sa.String(length=30), nullable=False),
        sa.Column("summary", sa.Text(), nullable=False),
        *_ts_cols(),
        sa.PrimaryKeyConstraint("id"),
    )
    op.create_index(
        "ix_conversation_summaries_session_id", "conversation_summaries", ["session_id"]
    )

    op.create_table(
        "push_tokens",
        sa.Column("id", sa.Integer(), autoincrement=True, nullable=False),
        sa.Column("channel", sa.String(length=20), nullable=False),
        sa.Column("token", sa.Text(), nullable=False),
        sa.Column("device", sa.String(length=100), nullable=True),
        *_ts_cols(),
        sa.PrimaryKeyConstraint("id"),
    )

    op.create_table(
        "ai_settings",
        sa.Column("key", sa.String(length=50), nullable=False),
        sa.Column("value", sa.Text(), nullable=False),
        sa.PrimaryKeyConstraint("key"),
    )

    op.create_table(
        "ai_persona",
        sa.Column("id", sa.Integer(), autoincrement=True, nullable=False),
        sa.Column("content", sa.Text(), nullable=False),
        sa.Column(
            "updated_at",
            sa.DateTime(),
            server_default=sa.text("CURRENT_TIMESTAMP"),
            nullable=False,
        ),
        sa.PrimaryKeyConstraint("id"),
    )


def downgrade() -> None:
    op.drop_table("ai_persona")
    op.drop_table("ai_settings")
    op.drop_table("push_tokens")
    op.drop_index("ix_conversation_summaries_session_id", table_name="conversation_summaries")
    op.drop_table("conversation_summaries")
    op.drop_table("memory_items")
    op.drop_table("ai_notifications")
    op.drop_table("diary_quotes")
    op.drop_table("her_diary")
    op.drop_index("ix_night_notes_date", table_name="night_notes")
    op.drop_table("night_notes")
    op.drop_index("ix_story_entries_date", table_name="story_entries")
    op.drop_table("story_entries")
    op.drop_table("cal_moods")
    op.drop_index("ix_cal_events_date", table_name="cal_events")
    op.drop_table("cal_events")
    op.drop_table("whispers")
    op.drop_index("ix_ai_messages_session_id", table_name="ai_messages")
    op.drop_table("ai_messages")
    op.drop_column("plans", "source")
