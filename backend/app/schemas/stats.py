"""统计响应 Pydantic 模型。"""

from datetime import date

from pydantic import BaseModel


class OverviewOut(BaseModel):
    total_plans: int
    completed_plans: int
    completion_rate: float
    today_total: int
    today_completed: int
    today_rate: float


class TrendPoint(BaseModel):
    date: date
    total_plans: int
    completed_plans: int
    completion_rate: float
    steps: int | None = None
    sleep_hours: float | None = None
