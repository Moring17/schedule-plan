"""计划相关 Pydantic 模型。"""

from datetime import datetime

from pydantic import BaseModel, ConfigDict, Field

from app.schemas.tag import TagOut


class PlanBase(BaseModel):
    title: str = Field(min_length=1, max_length=200)
    description: str | None = None
    start_time: datetime | None = None
    end_time: datetime | None = None
    priority: str = Field(default="medium", pattern="^(high|medium|low)$")
    status: str = Field(
        default="todo",
        pattern="^(todo|in_progress|done|cancelled)$",
    )
    sort_order: int = 0
    tag_ids: list[int] = []


class PlanCreate(PlanBase):
    source: str | None = Field(default=None, pattern="^(user|ai)$")


class PlanUpdate(BaseModel):
    title: str | None = Field(default=None, min_length=1, max_length=200)
    description: str | None = None
    start_time: datetime | None = None
    end_time: datetime | None = None
    priority: str | None = Field(default=None, pattern="^(high|medium|low)$")
    status: str | None = Field(
        default=None,
        pattern="^(todo|in_progress|done|cancelled)$",
    )
    sort_order: int | None = None
    tag_ids: list[int] | None = None


class PlanOut(PlanBase):
    model_config = ConfigDict(from_attributes=True)

    id: int
    source: str = "user"
    created_at: datetime
    updated_at: datetime
    tags: list[TagOut] = []
