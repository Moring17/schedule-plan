"""滚动摘要生成器：窗口外对话由 LLM 压缩进 conversation_summaries（§12.2-2）。

触发：会话消息数超过窗口（15）且「窗口外未摘要的新增」≥ SUMMARY_TRIGGER 条。
时机：每轮对话 done 事件之后（App 已收到回复，后台压缩不占交互时间）；
period 字段复用为「已摘要截止 message id」（upto:<id>），读取端取最新一条。
"""

import logging
from typing import Any

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.ai.llm import LLMClient, LLMError
from app.ai.providers import get_active_provider
from app.models.ai import AiMessage, ConversationSummary

logger = logging.getLogger(__name__)

SUMMARY_WINDOW = 15  # 与 chat.MAX_HISTORY 一致
SUMMARY_TRIGGER = 20  # 窗口外新增满 20 条才生成（防抖，别每轮都调 LLM）
SUMMARY_MAX_BATCH = 40  # 单次最多压缩多少条（接力式：下次调用经上一份摘要续接）


def pick_rows_to_summarize(
    all_ids: list[int], last_upto: int, window: int = SUMMARY_WINDOW
) -> list[int]:
    """纯函数：给定升序消息 id 列表，返回「窗口外且晚于上次摘要截止」的 id。"""
    if len(all_ids) <= window:
        return []
    cutoff = all_ids[-window - 1]  # 窗口外最大 id（窗口含最近 window 条）
    return [i for i in all_ids if i <= cutoff and i > last_upto]


def _parse_upto(period: str | None) -> int:
    if not period or not period.startswith("upto:"):
        return 0
    try:
        return int(period[5:])
    except ValueError:
        return 0


async def maybe_summarize(
    db: AsyncSession, session_id: str, *, force: bool = False
) -> dict[str, Any]:
    """检查并生成滚动摘要；返回 {"ok", "reason"|"imported"}。失败不影响主链路。"""
    rows = (
        (
            await db.execute(
                select(AiMessage.id, AiMessage.role, AiMessage.content)
                .where(AiMessage.session_id == session_id)
                .order_by(AiMessage.id.asc())
            )
        )
        .all()
    )
    all_ids = [r.id for r in rows]

    latest = (
        await db.execute(
            select(ConversationSummary)
            .where(ConversationSummary.session_id == session_id)
            .order_by(ConversationSummary.id.desc())
            .limit(1)
        )
    ).scalar_one_or_none()
    last_upto = _parse_upto(latest.period if latest else None)

    to_do = pick_rows_to_summarize(all_ids, last_upto)
    if len(to_do) < SUMMARY_TRIGGER and not force:
        return {"ok": False, "reason": f"待摘要 {len(to_do)} 条，未满 {SUMMARY_TRIGGER}"}
    to_do = to_do[:SUMMARY_MAX_BATCH]  # 单批上限，剩余下次接力（经上一份摘要续接）

    by_id = {r.id: r for r in rows}
    lines = []
    for mid in to_do:
        r = by_id[mid]
        who = "他" if r.role == "user" else "小棠"
        lines.append(f"{who}：{(r.content or '')[:300]}")
    prev_block = f"【上一份摘要】\n{(latest.summary or '')[:1500]}\n\n" if latest else ""

    prompt = [
        {
            "role": "system",
            "content": (
                "你是会话记录员，负责把对话压缩成摘要供后续对话恢复记忆。"
                "保留：事实与约定、情绪转折、未完事项（明确标注「未了结」）、"
                "时间与数字细节。第三人称「他/小棠」叙述，800 字内，"
                "直接输出摘要正文，不要任何前言。"
            ),
        },
        {
            "role": "user",
            "content": (
                f"{prev_block}【待压缩的对话】\n" + "\n".join(lines)
            ),
        },
    ]

    try:
        resp = await LLMClient(await get_active_provider(db)).complete(prompt)
    except LLMError as exc:
        logger.warning("滚动摘要生成失败：%s", exc)
        return {"ok": False, "reason": f"LLM 调用失败：{exc}"}
    summary_text = (resp.get("content") or "").strip()[:2500]
    if not summary_text:
        return {"ok": False, "reason": "LLM 返回空摘要"}

    upto_id = to_do[-1]
    db.add(
        ConversationSummary(
            session_id=session_id,
            period=f"upto:{upto_id}",
            summary=summary_text,
        )
    )
    await db.commit()
    logger.info("滚动摘要已生成（session=%s upto=%s，覆盖 %s 条）", session_id, upto_id, len(to_do))
    return {"ok": True, "upto": upto_id, "covered": len(to_do)}
