"""统计与同步相关 Pydantic 模型。"""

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


class SyncRequest(BaseModel):
    """客户端全量同步请求：清空后重建。"""

    plans: list[dict] = []
    tags: list[dict] = []
    daily_records: list[dict] = []


class SyncResult(BaseModel):
    plans_synced: int
    tags_synced: int
    daily_records_synced: int
