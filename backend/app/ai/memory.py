"""结构化记忆库：相关性检索 + 写入（向量检索接口预留）。"""

import json
import re
from datetime import date, datetime, timedelta
from typing import Any

from sqlalchemy import or_, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.ai.embedding import cosine, embed_one, embed_texts, pack, unpack
from app.config import get_settings
from app.models.ai import MemoryItem

_DIGITS = re.compile(r"\d+")


def _query_grams(query: str, *, max_grams: int = 24) -> list[str]:
    """从当前消息提取检索信号：拉丁词 + 中文 2-gram（零分词依赖，短消息够用）。

    例「下周三记得陪我去复诊」→ 下周/周三/记得/得陪/陪我/我去/去复/复诊
    """
    query = (query or "").strip()[:120]
    grams: list[str] = []
    word = ""
    for ch in query:
        if ch.isascii() and (ch.isalnum() or ch in "_-"):
            word += ch.lower()
        else:
            if len(word) >= 2:
                grams.append(word)
            word = ""
            if "\u4e00" <= ch <= "\u9fff":
                grams.append(ch)
    if len(word) >= 2:
        grams.append(word)
    # 中文单字 → 相邻成 2-gram
    cjk = [g for g in grams if len(g) == 1 and "\u4e00" <= g <= "\u9fff"]
    grams = [g for g in grams if g not in cjk]
    grams.extend(a + b for a, b in zip(cjk, cjk[1:]))
    # 去重保序并限量（超长消息不至于拖垮 like 链）
    seen: set[str] = set()
    out = []
    for g in grams:
        if g not in seen:
            seen.add(g)
            out.append(g)
        if len(out) >= max_grams:
            break
    return out


def _relevance(content: str, tags: str | None, grams: list[str]) -> int:
    """当前消息与记忆的词面重合数（打分用；0 = 无直接相关）。"""
    if not grams:
        return 0
    text_ = (content or "") + " " + (tags or "")
    return sum(1 for g in grams if g in text_)


def _numeric_signature(text: str) -> frozenset[str]:
    """文本中的阿拉伯数字集合——日期/数值不同的两件事不得判同一（0.98 高相似陷阱）。"""
    return frozenset(_DIGITS.findall(text or ""))


async def remember(
    db: AsyncSession,
    content: str,
    *,
    title: str | None = None,
    type_: str = "event",
    importance: int = 3,
    layer: str | None = None,
    status: str = "approved",
    injection_enabled: bool = True,
    source_message_ids: list[int] | None = None,
    tags: str | None = None,
    ref_date: date | None = None,
    source: str | None = None,
    is_unresolved: bool = False,
) -> tuple[MemoryItem, bool]:
    """写入一条重点记忆；返回 (记忆条目, 是否新建)。

    写入门控（§12.2-3 重要必须稀缺）：
    - 同 content 全等 → 已有条目（importance 取 max）；
    - embedding 可用时语义查重：与既有记忆 cosine ≥ 阈值视为同一件事，不攒垃圾。
    """
    content = (content or "")[:4000]
    title = (title or content[:120]).strip()[:120]
    importance = max(1, min(5, importance))
    layer = layer or ("L3" if importance >= 5 else "L2" if importance >= 3 else "L1")

    existing = (
        await db.execute(
            select(MemoryItem).where(MemoryItem.content == content).limit(1)
        )
    ).scalar_one_or_none()

    vec = embed_one(content)
    model_name = get_settings().AI_EMBED_MODEL if vec else None

    if existing is None and vec is not None:
        # 语义查重：与既有记忆高相似 **且数字签名一致** → 视为同一件事。
        # 实测教训：「周二复诊」vs「周四复诊」cos 高达 0.98（语义模型不区分日期词），
        # 数字签名（阿拉伯数字集合）不同时保守不合并——宁漏勿误，别吞掉改期事实。
        rows = (
            (await db.execute(select(MemoryItem).where(MemoryItem.embedding.is_not(None))))
            .scalars()
            .all()
        )
        threshold = get_settings().AI_MEMORY_DEDUP_COSINE
        nums = _numeric_signature(content)
        best, best_cos = None, 0.0
        for m in rows:
            if _numeric_signature(m.content) != nums:
                continue
            c = cosine(vec, unpack(m.embedding) or [])
            if c > best_cos:
                best, best_cos = m, c
        if best is not None and best_cos >= threshold:
            best.importance = max(best.importance, importance)
            best.is_unresolved = best.is_unresolved or is_unresolved
            await db.commit()
            await db.refresh(best)
            return best, False

    if existing is not None:
        if title:
            existing.title = title
        existing.importance = max(existing.importance, importance)
        existing.layer = layer if importance >= existing.importance else existing.layer
        existing.is_unresolved = existing.is_unresolved or is_unresolved
        if tags and not existing.tags:
            existing.tags = tags
        if vec is not None and not existing.embedding:
            existing.embedding = pack(vec)
            existing.embedding_model = model_name
        await db.commit()
        await db.refresh(existing)
        return existing, False

    item = MemoryItem(
        title=title,
        type=type_,
        content=content,
        importance=importance,
        layer=layer,
        status=status,
        injection_enabled=injection_enabled,
        source_message_ids=json.dumps(sorted(set(source_message_ids or []))),
        tags=tags,
        ref_date=ref_date,
        source=source,
        is_unresolved=is_unresolved,
        embedding=pack(vec) if vec else None,
        embedding_model=model_name,
    )
    db.add(item)
    await db.commit()
    await db.refresh(item)
    return item, True


async def retrieve_memories(
    db: AsyncSession,
    query: str | None = None,
    limit: int = 8,
) -> list[MemoryItem]:
    """检索：相关性（感知当前消息）× 未了结 × 重要性 × 近期 × 访问热度。

    候选集 = 高重要度候选 ∪ 关键词命中候选（低重要但相关的也能想起）；
    query 为空时退化为全局 Top-K（心跳注入等场景）。
    检索入口在此抽象，后续替换为向量检索时业务代码零改动。
    """
    grams = _query_grams(query)
    stmt = select(MemoryItem).where(
        MemoryItem.importance >= 3,
        MemoryItem.status == "approved",
        MemoryItem.injection_enabled.is_(True),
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
    if grams:
        conditions = [MemoryItem.content.like(f"%{g}%") for g in grams]
        hit_stmt = stmt.where(or_(*conditions)).limit(limit * 4)
        hits = (await db.execute(hit_stmt)).scalars().all()
        by_id = {m.id: m for m in candidates}
        for m in hits:
            by_id.setdefault(m.id, m)
        candidates = list(by_id.values())

    now = datetime.now()
    recent_cutoff = now - timedelta(days=7)

    # 语义层（第六期）：query 向量与候选向量逐一比对；embedding 不可用时自然跳过
    qvec = embed_one(query) if grams else None
    if qvec is not None:
        # 语义召回：低重要性但语义贴近的记忆也要进候选（向量化的行全量比对）
        vec_rows = (
            (
                await db.execute(
                    select(MemoryItem).where(
                        MemoryItem.embedding.is_not(None),
                        MemoryItem.status == "approved",
                        MemoryItem.injection_enabled.is_(True),
                    )
                )
            )
            .scalars()
            .all()
        )
        by_id = {m.id: m for m in candidates}
        for m in vec_rows:
            by_id.setdefault(m.id, m)
        candidates = list(by_id.values())
    def _vec_score(item: MemoryItem) -> int:
        if qvec is None:
            return 0
        c = cosine(qvec, unpack(item.embedding) or [])
        return int(max(0.0, c) * 500)  # cos 0.6→300 / 0.8→400，压过基础分但让位词面断层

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
        # 相关性断层式优先（§12.2-1）：只要与当前消息有词面重合，
        # 就排到所有无关记忆之前；命中越多越靠前，同断层内按重要性/热度排。
        # 词面命中 ×40 曾被高热度无关记忆（access_count≈50）整体压过——实测教训。
        s += _relevance(item.content, item.tags, grams) * 1000
        s += _vec_score(item)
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


async def backfill_embeddings(db: AsyncSession) -> int:
    """给尚未向量化的记忆补 embedding（启动时后台跑一次；模型下载/推理在线程池）。"""
    import asyncio

    rows = (
        (
            await db.execute(
                select(MemoryItem).where(MemoryItem.embedding.is_(None))
            )
        )
        .scalars()
        .all()
    )
    if not rows:
        return 0
    vecs = await asyncio.to_thread(embed_texts, [m.content for m in rows])
    if not vecs:
        return 0
    model_name = get_settings().AI_EMBED_MODEL
    for m, v in zip(rows, vecs):
        m.embedding = pack(v)
        m.embedding_model = model_name
    await db.commit()
    return len(rows)


async def extract_memories(  # noqa: PLR0913
    db: AsyncSession,
    conversation: list[dict[str, Any]],
) -> None:
    """对话后异步提取重点记忆（P3 由 LLM 实现，先留接口）。"""
    # TODO(P3): 调用 LLM 从 conversation 判断"值得记住的事"并写入 memory_items
    return None
