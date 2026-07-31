"""数据同步 API（客户端全量推送，服务端清空重建）。"""

from fastapi import APIRouter, Depends, HTTPException
from sqlalchemy import delete
from sqlalchemy.ext.asyncio import AsyncSession

from app.database import get_db
from app.models.daily_record import DailyRecord
from app.models.plan import Plan, plan_tag_cross
from app.models.tag import Tag
from app.schemas.common import success
from app.schemas.stats import SyncRequest

router = APIRouter(prefix="/api/v1/sync", tags=["sync"])


@router.post("")
async def sync_data(
    payload: SyncRequest,
    db: AsyncSession = Depends(get_db),
) -> dict:
    """接收客户端全量数据：事务内清空旧数据后重建。"""
    try:
        await db.execute(delete(plan_tag_cross))
        await db.execute(delete(DailyRecord))
        await db.execute(delete(Plan))
        await db.execute(delete(Tag))

        tags: list[Tag] = []
        for item in payload.tags:
            tag = Tag(
                name=item.get("name", ""),
                color=item.get("color", "#6366F1"),
                sort_order=item.get("sort_order", 0),
            )
            db.add(tag)
            tags.append(tag)
        await db.flush()

        tag_name_to_obj = {tag.name: tag for tag in tags}
        for item in payload.plans:
            plan = Plan(
                title=item.get("title", ""),
                description=item.get("description"),
                start_time=item.get("start_time"),
                end_time=item.get("end_time"),
                priority=item.get("priority", "medium"),
                status=item.get("status", "todo"),
                sort_order=item.get("sort_order", 0),
            )
            db.add(plan)
            await db.flush()
            tag_names = item.get("tag_names", [])
            for name in tag_names:
                tag = tag_name_to_obj.get(name)
                if tag is not None and tag not in plan.tags:
                    plan.tags.append(tag)

        for item in payload.daily_records:
            record = DailyRecord(
                date=item.get("date"),
                total_plans=item.get("total_plans", 0),
                completed_plans=item.get("completed_plans", 0),
                completion_rate=item.get("completion_rate", 0.0),
                steps=item.get("steps"),
                heart_rate_avg=item.get("heart_rate_avg"),
                sleep_hours=item.get("sleep_hours"),
            )
            db.add(record)

        await db.commit()
    except Exception as exc:  # 任何异常都回滚，保证数据一致性
        await db.rollback()
        raise HTTPException(status_code=400, detail=f"同步失败: {exc}") from exc

    return success(
        data={
            "plans_synced": len(payload.plans),
            "tags_synced": len(payload.tags),
            "daily_records_synced": len(payload.daily_records),
        },
        message="数据同步成功",
    )
