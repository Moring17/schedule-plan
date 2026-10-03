"""ORM 模型统一导出，便于 Alembic 发现全部表结构。"""

from app.models.ai import (
    AiMessage,
    AiNotification,
    AiPersona,
    AiSetting,
    CalEvent,
    CalMood,
    ConversationSummary,
    DiaryQuote,
    HerDiaryEntry,
    MemoryItem,
    NightNote,
    PushToken,
    StoryEntry,
    UserProfile,
    Whisper,
)
from app.models.base import TimestampMixin
from app.models.focus import (  # noqa: F401; register focus tables for Alembic
    FocusSession, FocusEvent, FocusHrSample, FocusRrSample, FocusSensorGap,
    FocusHrvWindow, FocusLocalSuggestion, FocusChunkReceipt, FocusRetentionRun, FocusPlanOutcome,
)
from app.models.daily_record import CompletionLog, DailyRecord
from app.models.plan import Plan, PlanPriority, PlanStatus, plan_tag_cross
from app.models.reminder import Reminder
from app.models.tag import Tag

__all__ = [
    "AiMessage",
    "AiNotification",
    "AiPersona",
    "AiSetting",
    "CalEvent",
    "CalMood",
    "CompletionLog",
    "ConversationSummary",
    "DailyRecord",
    "DiaryQuote",
    "HerDiaryEntry",
    "MemoryItem",
    "NightNote",
    "Plan",
    "PlanPriority",
    "PlanStatus",
    "PushToken",
    "Reminder",
    "StoryEntry",
    "Tag",
    "TimestampMixin",
    "UserProfile",
    "Whisper",
    "plan_tag_cross",
]
