"""结构化记忆库：规则检索 + 写入（向量检索接口预留）。"""

from datetime import date, datetime, timedelta
from typing import Any

from sqlalchemy import or_, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.ai import MemoryItem


async def remember(
    db: AsyncSession,
    content: str,
    *,
    type_: str = "event",
    importance: int = 3,
    tags: str | None = None,
    ref_date: date | None = None,
    source: str | None = None,
    is_unresolved: bool = False,
) -> MemoryItem:
    """写入一条重点记忆。"""
    item = MemoryItem(
        type=type_,
        content=content[:4000],
        importance=max(1, min(5, importance)),
        tags=tags,
        ref_date=ref_date,
        source=source,
        is_unresolved=is_unresolved,
    )
    db.add(item)
    await db.commit()
    await db.refresh(item)
    return item


async def retrieve_memories(
    db: AsyncSession,
    query: str | None = None,
    limit: int = 8,
) -> list[MemoryItem]:
    """规则检索：未了结优先 + 重要性 + 近期 + 关键词 + 访问热度。

    检索入口在此抽象，后续替换为向量检索时业务代码零改动。
    """
    stmt = select(MemoryItem).where(MemoryItem.importance >= 3)
    if query and query.strip():
        kw = f"%{query.strip()}%"
        stmt = stmt.where(
            or_(MemoryItem.content.like(kw), MemoryItem.tags.like(kw))
        )
    candidates = (
        (
            await db.execute(
                stmt.order_by(
                    MemoryItem.is_unresolved.desc(),
                    MemoryItem.importance.desc(),
                    MemoryItem.created_at.desc(),
                ).limit(limit * 4)
            )
        )
        .scalars()
        .all()
    )

    now = datetime.now()
    recent_cutoff = now - timedelta(days=7)

    def score(item: MemoryItem) -> int:
        s = item.importance * 10
        if item.is_unresolved:
            s += 30
        ref = item.ref_date
        if ref:
            ref_dt = datetime.combine(ref, datetime.min.time())
            if ref_dt >= recent_cutoff:
                s += 15
        s += min(item.access_count, 50)
        return s

    selected = sorted(candidates, key=score, reverse=True)[:limit]
    if selected:
        ids = [m.id for m in selected]
        await db.execute(
            update(MemoryItem)
            .where(MemoryItem.id.in_(ids))
            .values(access_count=MemoryItem.access_count + 1, last_access_at=now)
        )
        await db.commit()
    return selected


async def memory_block(db: AsyncSession, query: str | None = None, limit: int = 8) -> str:
    """把 Top-K 记忆渲染成注入上下文的文本块。"""
    items = await retrieve_memories(db, query=query, limit=limit)
    if not items:
        return ""
    lines = ["【记忆】"]
    for m in items:
        mark = "（未了结）" if m.is_unresolved else ""
        date_part = f" {m.ref_date.isoformat()}" if m.ref_date else ""
        lines.append(f"- [{m.importance}]{date_part}{mark} {m.content}")
    return "\n".join(lines)


async def extract_memories(  # noqa: PLR0913
    db: AsyncSession,
    conversation: list[dict[str, Any]],
) -> None:
    """对话后异步提取重点记忆（P3 由 LLM 实现，先留接口）。"""
    # TODO(P3): 调用 LLM 从 conversation 判断"值得记住的事"并写入 memory_items
    return None
