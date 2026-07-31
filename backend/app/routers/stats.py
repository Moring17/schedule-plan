"""统计 API。"""

from fastapi import APIRouter, Depends, Query
from sqlalchemy.ext.asyncio import AsyncSession

from app.database import get_db
from app.schemas.common import success
from app.services import stats_service, suggest_service

router = APIRouter(prefix="/api/v1/stats", tags=["stats"])


@router.get("/overview")
async def overview(db: AsyncSession = Depends(get_db)) -> dict:
    data = await stats_service.get_overview(db)
    return success(data=data.model_dump(), message="获取统计概览成功")


@router.get("/trend")
async def trend(
    days: int = Query(default=7, ge=1, le=90),
    db: AsyncSession = Depends(get_db),
) -> dict:
    data = await stats_service.get_trend(db, days=days)
    return success(
        data=[point.model_dump() for point in data],
        message="获取趋势数据成功",
    )


@router.get("/suggest")
async def suggest(db: AsyncSession = Depends(get_db)) -> dict:
    data = await suggest_service.get_suggestion(db)
    return success(data=data.model_dump(), message="获取建议成功")
