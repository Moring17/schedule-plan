"""标签 CRUD API。"""

from fastapi import APIRouter, Depends, HTTPException
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.database import get_db
from app.models.tag import Tag
from app.schemas.common import success
from app.schemas.tag import TagCreate, TagOut, TagUpdate

router = APIRouter(prefix="/api/v1/tags", tags=["tags"])


@router.get("")
async def list_tags(db: AsyncSession = Depends(get_db)) -> dict:
    result = await db.execute(select(Tag).order_by(Tag.sort_order.asc(), Tag.id.asc()))
    tags = result.scalars().all()
    return success(
        data=[TagOut.model_validate(t).model_dump() for t in tags],
        message="获取标签列表成功",
    )


@router.post("")
async def create_tag(
    payload: TagCreate,
    db: AsyncSession = Depends(get_db),
) -> dict:
    exists = await db.scalar(select(Tag).where(Tag.name == payload.name))
    if exists:
        raise HTTPException(status_code=400, detail="标签名称已存在")
    tag = Tag(**payload.model_dump())
    db.add(tag)
    await db.commit()
    await db.refresh(tag)
    return success(
        data=TagOut.model_validate(tag).model_dump(),
        message="创建标签成功",
    )


@router.put("/{tag_id}")
async def update_tag(
    tag_id: int,
    payload: TagUpdate,
    db: AsyncSession = Depends(get_db),
) -> dict:
    tag = await db.get(Tag, tag_id)
    if tag is None:
        raise HTTPException(status_code=404, detail="标签不存在")
    for field, value in payload.model_dump(exclude_unset=True).items():
        setattr(tag, field, value)
    await db.commit()
    await db.refresh(tag)
    return success(
        data=TagOut.model_validate(tag).model_dump(),
        message="更新标签成功",
    )


@router.delete("/{tag_id}")
async def delete_tag(
    tag_id: int,
    db: AsyncSession = Depends(get_db),
) -> dict:
    tag = await db.get(Tag, tag_id)
    if tag is None:
        raise HTTPException(status_code=404, detail="标签不存在")
    await db.delete(tag)
    await db.commit()
    return success(message="标签已删除")
