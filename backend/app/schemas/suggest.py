"""智能建议相关 Pydantic 模型。"""

from pydantic import BaseModel


class SuggestOut(BaseModel):
    suggested_count: int
    reason: str
    advice: str
