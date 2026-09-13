"""统计业务逻辑：完成率、趋势数据。"""

from datetime import date, datetime, time, timedelta

from sqlalchemy import case, func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.daily_record import DailyRecord
from app.models.plan import Plan, PlanStatus
from app.schemas.stats import OverviewOut, TrendPoint


def _day_range(day: date) -> tuple[datetime, datetime]:
    start = datetime.combine(day, time.min)
    end = datetime.combine(day, time.max)
    return start, end


def _trend_counts_statement(start: datetime, end: datetime):
    """构造可在 MySQL 与 SQLite 执行的趋势计数语句。"""
    return (
        select(
            func.date(Plan.start_time).label("day"),
            func.count(Plan.id).label("total"),
            func.sum(
                case((Plan.status == PlanStatus.DONE.value, 1), else_=0)
            ).label("completed"),
        )
        .where(
            Plan.deleted_at.is_(None),
            Plan.start_time >= start,
            Plan.start_time <= end,
        )
        .group_by("day")
    )


async def get_overview(db: AsyncSession) -> OverviewOut:
    """汇总全部计划与今日计划。"""
    total = await db.scalar(
        select(func.count(Plan.id)).where(Plan.deleted_at.is_(None))
    )
    completed = await db.scalar(
        select(func.count(Plan.id)).where(
            Plan.deleted_at.is_(None),
            Plan.status == PlanStatus.DONE.value,
        )
    )

    today_start, today_end = _day_range(date.today())
    today_total = await db.scalar(
        select(func.count(Plan.id)).where(
            Plan.deleted_at.is_(None),
            Plan.start_time >= today_start,
            Plan.start_time <= today_end,
        )
    )
    today_completed = await db.scalar(
        select(func.count(Plan.id)).where(
            Plan.deleted_at.is_(None),
            Plan.start_time >= today_start,
            Plan.start_time <= today_end,
            Plan.status == PlanStatus.DONE.value,
        )
    )

    total = total or 0
    completed = completed or 0
    today_total = today_total or 0
    today_completed = today_completed or 0

    return OverviewOut(
        total_plans=total,
        completed_plans=completed,
        completion_rate=round(completed / total, 4) if total else 0.0,
        today_total=today_total,
        today_completed=today_completed,
        today_rate=round(today_completed / today_total, 4) if today_total else 0.0,
    )


async def get_trend(db: AsyncSession, days: int = 7) -> list[TrendPoint]:
    """取最近 N 天的计划完成率与健康指标趋势。"""
    end = date.today()
    start = end - timedelta(days=days - 1)
    start_dt, end_dt = _day_range(start), _day_range(end)

    result = await db.execute(
        select(DailyRecord)
        .where(DailyRecord.date >= start, DailyRecord.date <= end)
        .order_by(DailyRecord.date.asc())
    )
    records = {r.date: r for r in result.scalars().all()}

    rows = await db.execute(_trend_counts_statement(start_dt[0], end_dt[1]))

    counts = {row.day: (row.total, row.completed or 0) for row in rows.all()}

    points: list[TrendPoint] = []
    current = start
    while current <= end:
        total, completed = counts.get(current, (0, 0))
        record = records.get(current)
        points.append(
            TrendPoint(
                date=current,
                total_plans=total,
                completed_plans=completed,
                completion_rate=round(completed / total, 4) if total else 0.0,
                steps=record.steps if record else None,
                sleep_hours=record.sleep_hours if record else None,
            )
        )
        current += timedelta(days=1)
    return points
