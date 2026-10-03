"""AI 伴侣接口 Schema。"""

from datetime import date
from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator
from app.schemas.focus import ClientId, PositiveId, Timestamp
from app.schemas.focus_report import FocusReportScope


class FocusAnalysisContext(BaseModel):
    """Explicit user-selected UTC range and tag identities, never model facts."""
    model_config = ConfigDict(extra="forbid")
    primary_tag_ids: Annotated[list[PositiveId], Field(min_length=1, max_length=5)]
    date_from: Timestamp
    date_to: Timestamp

    def scope(self):
        data = self.model_dump(mode="json")
        return FocusReportScope.model_validate({"primaryTagIds": data["primary_tag_ids"],
            "dateFrom": data["date_from"], "dateTo": data["date_to"]})

    @model_validator(mode="after")
    def bounded(self):
        self.scope()
        return self


class FocusReviewContext(BaseModel):
    """A selected sync identity, never an owner assertion or client facts."""
    model_config = ConfigDict(extra="forbid")
    server_session_id: PositiveId
    client_session_id: ClientId
    client_updated_at: Timestamp


class ChatRequest(BaseModel):
    message: str = Field(min_length=1, max_length=4000)
    session_id: str = "home"
    # 健康数据由 App 本地 Gadgetbridge/Room 汇总后随本次请求携带；不持久化到服务端。
    health_summary: str | None = Field(default=None, max_length=2000)
    focus_context: FocusReviewContext | None = None
    focus_analysis_context: FocusAnalysisContext | None = None

    @model_validator(mode="after")
    def one_focus_mode(self):
        if self.focus_context is not None and self.focus_analysis_context is not None:
            raise ValueError("select either session review or tag analysis")
        return self


class HistoryImportItem(BaseModel):
    """离线直连产生的消息补录（保持发送顺序）。"""

    role: str = Field(pattern="^(user|assistant)$")
    content: str = Field(min_length=1, max_length=8000)
    thinking: str | None = Field(default=None, max_length=20000)
    created_at: str | None = None  # ISO 时间；缺省用服务端当前时间


class HistoryImportRequest(BaseModel):
    session_id: str = "home"
    messages: list[HistoryImportItem] = Field(min_length=1, max_length=100)


class MemoryCreate(BaseModel):
    title: str | None = Field(default=None, max_length=120)
    content: str = Field(min_length=1, max_length=4000)
    type: str = "event"
    importance: int = Field(default=3, ge=1, le=5)
    layer: Literal["L1", "L2", "L3"] | None = None
    status: Literal["approved", "pending"] = "approved"
    injection_enabled: bool = True
    source_message_ids: list[int] = Field(default_factory=list, max_length=100)
    tags: str | None = None
    ref_date: date | None = None


class MemoryUpdate(BaseModel):
    title: str | None = Field(default=None, min_length=1, max_length=120)
    content: str | None = Field(default=None, min_length=1, max_length=4000)
    type: str | None = Field(default=None, max_length=30)
    importance: int | None = Field(default=None, ge=1, le=5)
    layer: Literal["L1", "L2", "L3"] | None = None
    status: Literal["approved", "pending"] | None = None
    injection_enabled: bool | None = None
    source_message_ids: list[int] | None = Field(default=None, max_length=100)
    tags: str | None = Field(default=None, max_length=500)
    ref_date: date | None = None


class PersonaUpdate(BaseModel):
    content: str = Field(min_length=1)


class PushTokenCreate(BaseModel):
    channel: str = Field(pattern="^(ntfy|mipush|fcm)$")
    token: str = Field(min_length=1)
    device: str | None = None


class ProviderUpdate(BaseModel):
    provider: Literal["deepseek", "glm", "gpt"]


class WhisperCreate(BaseModel):
    text: str = Field(min_length=1, max_length=2000)
    who: str = Field(default="her", pattern="^(her|ai)$")


class CalEventCreate(BaseModel):
    date: date
    text: str = Field(min_length=1, max_length=200)
    time: str | None = None
    yearly: bool = False
    special: bool = False


class MoodUpdate(BaseModel):
    date: date
    mood: str = Field(pattern="^(开心|平静|累|烦|难受)$")
    note: str | None = None


class HerDiaryCreate(BaseModel):
    text: str = Field(min_length=1, max_length=5000)


class QuoteCreate(BaseModel):
    quote: str = Field(min_length=1, max_length=2000)
    note: str | None = None
    ref_date: date | None = None


class UserProfileUpdate(BaseModel):
    """用户个性化编辑：字段均可选，缺省不覆盖。"""

    nickname: str | None = Field(default=None, max_length=100)
    relationship: str | None = Field(default=None, max_length=500)
    preferences: str | None = Field(default=None, max_length=4000)
    habits: str | None = Field(default=None, max_length=4000)
    notes: str | None = Field(default=None, max_length=4000)
