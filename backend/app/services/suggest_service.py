"""智能建议规则引擎（简单版）。"""

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.daily_record import DailyRecord
from app.schemas.suggest import SuggestOut


async def get_suggestion(db: AsyncSession) -> SuggestOut:
    """基于近 7 天完成率与最新健康数据给出建议。"""
    result = await db.execute(
        select(DailyRecord)
        .order_by(DailyRecord.date.desc())
        .limit(7)
    )
    records = list(result.scalars().all())
    if not records:
        return SuggestOut(
            suggested_count=3,
            reason="暂无历史数据",
            advice="从今天开始记录 3 个计划，先建立最小习惯。",
        )

    avg_rate = sum(r.completion_rate for r in records) / len(records)
    latest = records[0]

    suggested = 3
    reason_parts: list[str] = []

    if latest.sleep_hours is not None and latest.sleep_hours < 6:
        suggested -= 1
        reason_parts.append("昨日睡眠不足 6 小时")
    elif latest.sleep_hours is not None and latest.sleep_hours >= 7 and avg_rate > 0.8:
        suggested += 1
        reason_parts.append("睡眠充足且近期完成率高")

    if avg_rate < 0.5:
        suggested = max(suggested - 1, 1)
        reason_parts.append("近期完成率偏低")

    if latest.steps is not None and latest.steps > 10000 and avg_rate > 0.75:
        suggested += 1
        reason_parts.append("昨日活动量充足，状态良好")

    suggested = max(1, min(suggested, 6))
    reason = "；".join(reason_parts) if reason_parts else "近期数据平稳"
    return SuggestOut(
        suggested_count=suggested,
        reason=reason,
        advice=f"建议今日安排 {suggested} 个计划，保持节奏感。",
    )
