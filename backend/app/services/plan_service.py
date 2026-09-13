"""计划业务逻辑：创建、查询、更新、删除。"""

from datetime import datetime

from fastapi import HTTPException
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.orm import selectinload

from app.models.plan import Plan
from app.models.tag import Tag
from app.schemas.plan import PlanCreate, PlanUpdate


def _plan_ordering(sort_by: str, sort_order: str) -> tuple:
    """返回稳定分页所需的主排序与唯一键兜底排序。"""
    sort_column = {
        "start_time": Plan.start_time,
        "created_at": Plan.created_at,
        "priority": Plan.priority,
        "sort_order": Plan.sort_order,
    }.get(sort_by, Plan.start_time)
    direction = "asc" if sort_order == "asc" else "desc"
    return (
        getattr(sort_column, direction)(),
        getattr(Plan.id, direction)(),
    )


async def get_plan_or_404(db: AsyncSession, plan_id: int) -> Plan:
    """按 id 查询未删除的计划，不存在则抛 404。"""
    result = await db.execute(
        select(Plan)
        .options(selectinload(Plan.tags))
        .where(Plan.id == plan_id, Plan.deleted_at.is_(None))
    )
    plan = result.scalar_one_or_none()
    if plan is None:
        raise HTTPException(status_code=404, detail="计划不存在")
    return plan


async def list_plans(
    db: AsyncSession,
    *,
    keyword: str | None = None,
    status: str | None = None,
    priority: str | None = None,
    start_date: datetime | None = None,
    end_date: datetime | None = None,
    page: int = 1,
    page_size: int = 20,
    sort_by: str = "start_time",
    sort_order: str = "asc",
) -> tuple[list[Plan], int]:
    """分页查询计划列表，支持关键词/状态/优先级/时间范围筛选。"""
    conditions = [Plan.deleted_at.is_(None)]

    if keyword:
        conditions.append(Plan.title.like(f"%{keyword}%"))
    if status:
        conditions.append(Plan.status == status)
    if priority:
        conditions.append(Plan.priority == priority)
    if start_date:
        conditions.append(Plan.start_time >= start_date)
    if end_date:
        conditions.append(Plan.start_time <= end_date)

    total = await db.scalar(
        select(func.count(Plan.id)).where(*conditions)
    )
    result = await db.execute(
        select(Plan)
        .options(selectinload(Plan.tags))
        .where(*conditions)
        .order_by(*_plan_ordering(sort_by, sort_order))
        .offset((page - 1) * page_size)
        .limit(page_size)
    )
    return list(result.scalars().all()), total or 0


async def create_plan(db: AsyncSession, data: PlanCreate) -> Plan:
    """创建计划，并关联标签。"""
    plan = Plan(
        title=data.title,
        description=data.description,
        start_time=data.start_time,
        end_time=data.end_time,
        priority=data.priority,
        status=data.status,
        sort_order=data.sort_order,
        source=data.source or "user",
    )
    if data.tag_ids:
        tags = await _load_tags(db, data.tag_ids)
        plan.tags = tags
    db.add(plan)
    await db.commit()
    await db.refresh(plan)
    return await get_plan_or_404(db, plan.id)


async def update_plan(db: AsyncSession, plan: Plan, data: PlanUpdate) -> Plan:
    """按需更新计划字段；tag_ids 单独处理关联关系。"""
    payload = data.model_dump(exclude_unset=True)
    tag_ids = payload.pop("tag_ids", None)

    for field, value in payload.items():
        setattr(plan, field, value)

    if tag_ids is not None:
        plan.tags = await _load_tags(db, tag_ids)

    await db.commit()
    await db.refresh(plan)
    return await get_plan_or_404(db, plan.id)


async def delete_plan(db: AsyncSession, plan: Plan) -> None:
    """永久删除计划；数据库外键负责清理关联记录。"""
    await db.delete(plan)
    await db.commit()


async def _load_tags(db: AsyncSession, tag_ids: list[int]) -> list[Tag]:
    """按 id 加载标签；存在无效 id 时报错。"""
    if not tag_ids:
        return []
    result = await db.execute(select(Tag).where(Tag.id.in_(tag_ids)))
    tags = list(result.scalars().all())
    if len(tags) != len(set(tag_ids)):
        raise HTTPException(status_code=400, detail="包含不存在的标签 id")
    return tags
