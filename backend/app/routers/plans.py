"""计划 CRUD API。"""

from datetime import datetime

from fastapi import APIRouter, Depends, Query
from sqlalchemy.ext.asyncio import AsyncSession

from app.database import get_db
from app.schemas.common import success
from app.schemas.plan import PlanCreate, PlanOut, PlanUpdate
from app.services import plan_service

router = APIRouter(prefix="/api/v1/plans", tags=["plans"])


@router.get("")
async def list_plans(
    keyword: str | None = Query(default=None, description="按标题关键词搜索"),
    status: str | None = Query(default=None),
    priority: str | None = Query(default=None),
    start_date: datetime | None = Query(default=None),
    end_date: datetime | None = Query(default=None),
    page: int = Query(default=1, ge=1),
    page_size: int = Query(default=20, ge=1, le=100),
    sort_by: str = Query(default="start_time"),
    sort_order: str = Query(default="asc", pattern="^(asc|desc)$"),
    db: AsyncSession = Depends(get_db),
) -> dict:
    plans, total = await plan_service.list_plans(
        db,
        keyword=keyword,
        status=status,
        priority=priority,
        start_date=start_date,
        end_date=end_date,
        page=page,
        page_size=page_size,
        sort_by=sort_by,
        sort_order=sort_order,
    )
    return success(
        data=[PlanOut.model_validate(p).model_dump() for p in plans],
        message="获取计划列表成功",
    ) | {"meta": {"page": page, "page_size": page_size, "total": total}}


@router.get("/{plan_id}")
async def get_plan(
    plan_id: int,
    db: AsyncSession = Depends(get_db),
) -> dict:
    plan = await plan_service.get_plan_or_404(db, plan_id)
    return success(
        data=PlanOut.model_validate(plan).model_dump(),
        message="获取计划详情成功",
    )


@router.post("")
async def create_plan(
    payload: PlanCreate,
    db: AsyncSession = Depends(get_db),
) -> dict:
    plan = await plan_service.create_plan(db, payload)
    return success(
        data=PlanOut.model_validate(plan).model_dump(),
        message="创建计划成功",
    )


@router.put("/{plan_id}")
async def update_plan(
    plan_id: int,
    payload: PlanUpdate,
    db: AsyncSession = Depends(get_db),
) -> dict:
    plan = await plan_service.get_plan_or_404(db, plan_id)
    plan = await plan_service.update_plan(db, plan, payload)
    return success(
        data=PlanOut.model_validate(plan).model_dump(),
        message="更新计划成功",
    )


@router.delete("/{plan_id}")
async def delete_plan(
    plan_id: int,
    db: AsyncSession = Depends(get_db),
) -> dict:
    plan = await plan_service.get_plan_or_404(db, plan_id)
    await plan_service.soft_delete_plan(db, plan)
    return success(message="计划已删除")
