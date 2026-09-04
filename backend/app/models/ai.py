"""AI 伴侣数据模型：会话、悄悄话、日历、日记、记忆、通知、推送等。"""

from datetime import date, datetime

from sqlalchemy import (
    Boolean,
    Date,
    DateTime,
    Integer,
    String,
    Text,
    UniqueConstraint,
    func,
)
from sqlalchemy.orm import Mapped, mapped_column

from app.database import Base
from app.models.base import TimestampMixin


class AiMessage(TimestampMixin, Base):
    """AI 伴侣会话历史（单会话"住家"模型）。"""

    __tablename__ = "ai_messages"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    session_id: Mapped[str] = mapped_column(
        String(50), default="home", nullable=False, index=True
    )
    role: Mapped[str] = mapped_column(String(20), nullable=False)  # user / assistant / tool
    content: Mapped[str] = mapped_column(Text, nullable=False, default="")
    thinking: Mapped[str | None] = mapped_column(Text, nullable=True)
    tool_calls: Mapped[str | None] = mapped_column(Text, nullable=True)  # JSON 快照


class Whisper(TimestampMixin, Base):
    """悄悄话：单向抽屉，谁写的、写了什么。"""

    __tablename__ = "whispers"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    who: Mapped[str] = mapped_column(String(10), nullable=False)  # her / ai
    text: Mapped[str] = mapped_column(String(2000), nullable=False)


class CalEvent(TimestampMixin, Base):
    """日历事件：AI 可写。"""

    __tablename__ = "cal_events"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    date: Mapped[date] = mapped_column(Date, nullable=False, index=True)
    text: Mapped[str] = mapped_column(String(200), nullable=False)
    time: Mapped[str | None] = mapped_column(String(10), nullable=True)
    yearly: Mapped[bool] = mapped_column(Boolean, default=False, nullable=False)
    special: Mapped[bool] = mapped_column(Boolean, default=False, nullable=False)


class CalMood(TimestampMixin, Base):
    """每日心情：五脸之一。"""

    __tablename__ = "cal_moods"
    __table_args__ = (UniqueConstraint("date", name="uq_cal_moods_date"),)

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    date: Mapped[date] = mapped_column(Date, nullable=False)
    mood: Mapped[str] = mapped_column(String(20), nullable=False)
    note: Mapped[str | None] = mapped_column(String(500), nullable=True)


class StoryEntry(TimestampMixin, Base):
    """AI 日记：story 记忆，带情绪三标记。"""

    __tablename__ = "story_entries"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    date: Mapped[date] = mapped_column(Date, nullable=False, index=True)
    title: Mapped[str | None] = mapped_column(String(200), nullable=True)
    content: Mapped[str] = mapped_column(Text, nullable=False)
    keywords: Mapped[str | None] = mapped_column(String(500), nullable=True)
    intensity: Mapped[int] = mapped_column(Integer, default=3, nullable=False)  # 1-5
    valence: Mapped[int] = mapped_column(Integer, default=0, nullable=False)  # -5..5
    arousal: Mapped[int] = mapped_column(Integer, default=3, nullable=False)  # 1-5
    unresolved: Mapped[bool] = mapped_column(Boolean, default=False, nullable=False)
    resolved_at: Mapped[datetime | None] = mapped_column(DateTime, nullable=True)


class NightNote(TimestampMixin, Base):
    """夜记：心跳产出。"""

    __tablename__ = "night_notes"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    date: Mapped[date] = mapped_column(Date, nullable=False, index=True)
    time: Mapped[str] = mapped_column(String(10), nullable=False)  # HH:MM
    content: Mapped[str] = mapped_column(Text, nullable=False)


class HerDiaryEntry(TimestampMixin, Base):
    """碎碎念（你的本子）：人随手记的小事，AI 可见可提，不占记忆库位置。"""

    __tablename__ = "her_diary"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    text: Mapped[str] = mapped_column(Text, nullable=False)


class DiaryQuote(TimestampMixin, Base):
    """摘录：活跃上限 10 条，退休进 story。"""

    __tablename__ = "diary_quotes"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    quote: Mapped[str] = mapped_column(Text, nullable=False)
    note: Mapped[str | None] = mapped_column(Text, nullable=True)
    ref_date: Mapped[date | None] = mapped_column(Date, nullable=True)
    retired_at: Mapped[datetime | None] = mapped_column(DateTime, nullable=True)


class AiNotification(TimestampMixin, Base):
    """待推送通知：对账 + 推送通道投递。"""

    __tablename__ = "ai_notifications"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    type: Mapped[str] = mapped_column(String(20), default="ai", nullable=False)
    title: Mapped[str] = mapped_column(String(200), nullable=False)
    body: Mapped[str] = mapped_column(Text, nullable=False, default="")
    read: Mapped[bool] = mapped_column(Boolean, default=False, nullable=False)
    delivered_at: Mapped[datetime | None] = mapped_column(DateTime, nullable=True)


class MemoryItem(TimestampMixin, Base):
    """结构化记忆库：三层记忆的第 3 层。"""

    __tablename__ = "memory_items"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    title: Mapped[str] = mapped_column(String(120), default="", nullable=False)
    type: Mapped[str] = mapped_column(String(30), default="event", nullable=False)
    content: Mapped[str] = mapped_column(Text, nullable=False)
    importance: Mapped[int] = mapped_column(Integer, default=3, nullable=False)  # 1-5
    # L1/L2/L3 供用户理解层级；importance 继续服务既有检索排序，两者始终同步。
    layer: Mapped[str] = mapped_column(String(2), default="L2", nullable=False)
    # pending 不参与召回，approved 才可在 injection_enabled=True 时进入上下文。
    status: Mapped[str] = mapped_column(String(16), default="approved", nullable=False)
    injection_enabled: Mapped[bool] = mapped_column(Boolean, default=True, nullable=False)
    # JSON 数组，关联来源 ai_messages.id；无来源时为 []，不伪造来源关系。
    source_message_ids: Mapped[str] = mapped_column(String(2000), default="[]", nullable=False)
    is_unresolved: Mapped[bool] = mapped_column(Boolean, default=False, nullable=False)
    ref_date: Mapped[date | None] = mapped_column(Date, nullable=True)
    tags: Mapped[str | None] = mapped_column(String(500), nullable=True)
    source: Mapped[str | None] = mapped_column(String(50), nullable=True)
    access_count: Mapped[int] = mapped_column(Integer, default=0, nullable=False)
    last_access_at: Mapped[datetime | None] = mapped_column(DateTime, nullable=True)
    resolved_at: Mapped[datetime | None] = mapped_column(DateTime, nullable=True)
    # 向量检索（第六期）：JSON float 数组 + 生成模型标记；NULL = 未向量化（降级词面检索）
    embedding: Mapped[str | None] = mapped_column(Text, nullable=True)
    embedding_model: Mapped[str | None] = mapped_column(String(64), nullable=True)


class ConversationSummary(TimestampMixin, Base):
    """滚动摘要：每 10 轮 / 每日。"""

    __tablename__ = "conversation_summaries"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    session_id: Mapped[str] = mapped_column(
        String(50), default="home", nullable=False, index=True
    )
    period: Mapped[str] = mapped_column(String(30), nullable=False)  # 日期或周
    summary: Mapped[str] = mapped_column(Text, nullable=False)


class PushToken(TimestampMixin, Base):
    """推送通道注册 token。"""

    __tablename__ = "push_tokens"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    channel: Mapped[str] = mapped_column(String(20), nullable=False)  # ntfy / mipush / fcm
    token: Mapped[str] = mapped_column(Text, nullable=False)
    device: Mapped[str | None] = mapped_column(String(100), nullable=True)


class AiSetting(Base):
    """AI 运行时设置：provider 覆盖、心跳开关等。"""

    __tablename__ = "ai_settings"

    key: Mapped[str] = mapped_column(String(50), primary_key=True)
    value: Mapped[str] = mapped_column(Text, nullable=False, default="")


class AiPersona(Base):
    """人设与个性化内容（记忆管理页可编辑）。"""

    __tablename__ = "ai_persona"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, default=1)
    content: Mapped[str] = mapped_column(Text, nullable=False, default="")
    updated_at: Mapped[datetime] = mapped_column(
        DateTime,
        server_default=func.now(),
        onupdate=func.now(),
        nullable=False,
    )


class UserProfile(Base):
    """用户个性化：她主动写下的称呼、关系、偏好、习惯等，让 AI 熟悉她。

    与 memory_items（AI 沉淀的重点记忆）和 AiPersona（AI 自己的人设）区分：
    这里的内容由用户直接编辑，每次对话注入上下文【关于她】。
    """

    __tablename__ = "user_profiles"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, default=1)
    nickname: Mapped[str | None] = mapped_column(String(100), nullable=True)
    relationship: Mapped[str | None] = mapped_column(String(500), nullable=True)
    preferences: Mapped[str | None] = mapped_column(Text, nullable=True)
    habits: Mapped[str | None] = mapped_column(Text, nullable=True)
    notes: Mapped[str | None] = mapped_column(Text, nullable=True)
    updated_at: Mapped[datetime] = mapped_column(
        DateTime,
        server_default=func.now(),
        onupdate=func.now(),
        nullable=False,
    )
