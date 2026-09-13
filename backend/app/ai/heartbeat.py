"""心跳调度：夜里自动唤醒 → 写夜记 + 留便条通知。

条件（全部满足才唤醒）：
- 时间窗 23:30–06:30（Asia/Shanghai）；
- 用户最后一条消息距今 > 40 分钟（不打断对话）；
- 当晚唤醒 ≤ 2 次、相邻间隔 ≥ 190 分钟；
- 心跳总开关打开。

产出：night_notes 夜记 + ai_messages assistant 消息（聊天可见）
      + ai_notifications 便条通知（推送通道即时送达）。
"""

import json
import logging
from datetime import date, datetime, time as dtime, timedelta
from zoneinfo import ZoneInfo

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.ai.context import _history_messages, build_system_prompt
from app.ai.llm import LLMClient, LLMError
from app.ai.providers import get_active_provider
from app.ai.session_lock import session_guard
from app.ai.tools import TOOL_SPECS, execute_tool
from app.config import get_settings
from app.models.ai import AiMessage, AiSetting, NightNote
from app.services.push import push_notification

logger = logging.getLogger(__name__)

TZ = ZoneInfo("Asia/Shanghai")
WINDOW_START = dtime(23, 30)
WINDOW_END = dtime(6, 30)


def now_local() -> datetime:
    return datetime.now(TZ)


def is_heartbeat_window(moment: datetime) -> bool:
    """23:30–06:30 跨日窗口判断。"""
    t = moment.time()
    if WINDOW_START <= WINDOW_END:
        return WINDOW_START <= t <= WINDOW_END
    return t >= WINDOW_START or t <= WINDOW_END


def night_id(moment: datetime) -> date:
    """夜晚归属日：23:30 之后属于当天，凌晨属于前一天。"""
    return (moment - timedelta(hours=23, minutes=30)).date()


async def _get_setting(db: AsyncSession, key: str, default: str = "") -> str:
    row = (
        await db.execute(select(AiSetting).where(AiSetting.key == key))
    ).scalar_one_or_none()
    return default if row is None else row.value


async def _set_setting(db: AsyncSession, key: str, value: str) -> None:
    row = (
        await db.execute(select(AiSetting).where(AiSetting.key == key))
    ).scalar_one_or_none()
    if row is None:
        db.add(AiSetting(key=key, value=value))
    else:
        row.value = value


async def heartbeat_on(db: AsyncSession) -> bool:
    """心跳总开关（ai_settings.heartbeat_on，默认开）。"""
    return await _get_setting(db, "heartbeat_on", "1") != "0"


async def set_heartbeat_on(db: AsyncSession, on: bool) -> None:
    await _set_setting(db, "heartbeat_on", "1" if on else "0")
    await db.commit()


async def heartbeat_state(db: AsyncSession) -> dict:
    """心跳真实状态：开关、今晚次数、上次唤醒、间隔、推送开关。"""
    s = get_settings()
    max_per_night = s.HEARTBEAT_MAX_PER_NIGHT
    night = await _get_setting(db, "heartbeat_night", "")
    count = 0
    last_at: datetime | None = None
    raw_last = await _get_setting(db, "heartbeat_last_at", "")
    if raw_last:
        try:
            last_at = datetime.fromisoformat(raw_last)
        except ValueError:
            last_at = None
    if night == night_id(now_local()).isoformat():
        try:
            count = int(await _get_setting(db, "heartbeat_count", "0"))
        except ValueError:
            count = 0
    return {
        "on": await heartbeat_on(db),
        "push_on": await _get_setting(db, "push_on", "1") != "0",
        "count": count,
        "max": max_per_night,
        "night": night,
        "last_at": last_at,
    }


async def quota_ok(db: AsyncSession, moment: datetime) -> tuple[bool, str]:
    """当晚次数 ≤ max 且与上次唤醒间隔 ≥ 最小间隔。"""
    s = get_settings()
    st = await heartbeat_state(db)
    if st["count"] >= st["max"]:
        return False, "今晚额度已用完"
    if st["last_at"] is not None:
        delta = moment - st["last_at"]
        min_interval = timedelta(minutes=s.HEARTBEAT_MIN_INTERVAL_MINUTES)
        if delta < min_interval:
            remain = min_interval - delta
            return False, f"距上次唤醒不足 {s.HEARTBEAT_MIN_INTERVAL_MINUTES} 分钟（还需约 {int(remain.total_seconds() // 60)} 分钟）"
    return True, ""


async def last_user_message_at(db: AsyncSession) -> datetime | None:
    """home 会话最后一条用户消息时间（无记录返回 None）。"""
    row = (
        await db.execute(
            select(AiMessage)
            .where(AiMessage.session_id == "home", AiMessage.role == "user")
            .order_by(AiMessage.id.desc())
            .limit(1)
        )
    ).scalar_one_or_none()
    if row is None or row.created_at is None:
        return None
    created = row.created_at
    if created.tzinfo is None:
        created = created.replace(tzinfo=TZ)
    return created


# 心跳允许的工具：只做观察与书写，不改任何安排（不创建计划、不写日历）。
_HEARTBEAT_TOOLS = [
    t
    for t in TOOL_SPECS
    if t["function"]["name"]
    in {
        "list_plans",
        "read_whispers",
        "write_whisper",
        "write_story",
        "note_trivia",
        "remember",
        "retrieve_memories",
    }
]

HEARTBEAT_INSTRUCTION = """【心跳】现在是夜里，你醒来了，他大概已经睡了。
- 只挑一件值得做的事：回想今天、看看他的悄悄话或日记里有没有还没放下的事、把明天顺一顺，一次只做一件。
- 允许用工具做观察与书写（看计划/看悄悄话/写悄悄话/写日记/记住），不许创建计划、不许写日历、不许改任何安排。
- 做完后把想对他说的话直接写在回复正文里——这就是今晚的夜记和便条。写自己的感受与观察，简短自然，两三段以内。
- 不要问问题，不要等他回复；如果今晚确实没什么好说的，就简单道一声晚安。
- 如果发现很重的事（他难受/害怕/身体不舒服），按规矩可以说破。"""


async def _complete_with_tools(
    db: AsyncSession,
    messages: list[dict],
) -> tuple[str, int]:
    """非流式工具循环：返回（最终正文, 工具轮数）。"""
    settings = get_settings()
    client = LLMClient(await get_active_provider(db))
    content_parts: list[str] = []
    rounds = 0
    for _round in range(settings.AI_MAX_TOOL_ROUNDS):
        resp = await client.complete(messages, tools=_HEARTBEAT_TOOLS)
        content_parts.append(resp["content"])
        calls = resp["tool_calls"]
        rounds = _round + 1
        if not calls or resp["finish_reason"] != "tool_calls":
            break
        messages.append(
            {
                "role": "assistant",
                "content": resp["content"] or None,
                "tool_calls": [
                    {
                        "id": c["id"],
                        "type": "function",
                        "function": {
                            "name": c["name"],
                            "arguments": c["arguments"] or "{}",
                        },
                    }
                    for c in calls
                ],
            }
        )
        for c in calls:
            try:
                args = json.loads(c["arguments"] or "{}")
            except json.JSONDecodeError:
                args = {}
            result = await execute_tool(db, c["name"], args)
            messages.append(
                {
                    "role": "tool",
                    "tool_call_id": c["id"],
                    "content": json.dumps(result, ensure_ascii=False),
                }
            )
    return "".join(content_parts).strip(), rounds


async def run_heartbeat(
    db: AsyncSession,
    *,
    force_window: bool = False,
    force_idle: bool = False,
) -> dict:
    """与在线聊天互斥执行 home 会话的一轮心跳。"""
    async with session_guard("home"):
        return await _run_heartbeat_locked(
            db,
            force_window=force_window,
            force_idle=force_idle,
        )


async def _run_heartbeat_locked(
    db: AsyncSession,
    *,
    force_window: bool = False,
    force_idle: bool = False,
) -> dict:
    """执行一次心跳。force_* 用于调试/验收端点（仍遵守开关与配额）。

    返回 {"ok": bool, "reason"?: str, "night_id"?: str, "count"?: int}。
    """
    moment = now_local()
    if not await heartbeat_on(db):
        return {"ok": False, "reason": "心跳开关已关闭"}
    if not force_window and not is_heartbeat_window(moment):
        return {"ok": False, "reason": "不在心跳时间窗（23:30–06:30）"}
    if not force_idle:
        last_user = await last_user_message_at(db)
        idle = timedelta(minutes=get_settings().HEARTBEAT_IDLE_MINUTES)
        if last_user is not None and moment - last_user < idle:
            return {"ok": False, "reason": "用户最近仍在对话"}
    ok, why = await quota_ok(db, moment)
    if not ok:
        return {"ok": False, "reason": why}

    st = await heartbeat_state(db)
    system_prompt = await build_system_prompt(db, "home")
    extra = (
        f"\n\n【当前时间】{moment.strftime('%Y-%m-%d %H:%M')}"
        f"（今晚第 {st['count'] + 1} 次醒来）\n{HEARTBEAT_INSTRUCTION}"
    )
    messages: list[dict] = [{"role": "system", "content": system_prompt + extra}]
    messages.extend(await _history_messages(db, "home", limit=20))
    messages.append({"role": "user", "content": "【心跳】你醒来了。"})

    try:
        content, rounds = await _complete_with_tools(db, messages)
    except LLMError as exc:
        logger.warning("心跳 LLM 失败: %s", exc)
        return {"ok": False, "reason": f"AI 调用失败: {exc}"}
    except Exception as exc:
        logger.exception("心跳执行异常")
        return {"ok": False, "reason": f"心跳异常: {exc}"}

    if not content:
        return {"ok": False, "reason": "AI 未产出内容"}

    night = night_id(moment)
    count = st["count"] + 1

    db.add(
        NightNote(
            date=night,
            time=moment.strftime("%H:%M"),
            content=content[:8000],
        )
    )
    db.add(
        AiMessage(
            session_id="home",
            role="assistant",
            content=content[:8000],
            thinking=f"心跳自动唤醒（工具轮数 {rounds}）" if rounds else None,
        )
    )
    await _set_setting(db, "heartbeat_night", night.isoformat())
    await _set_setting(db, "heartbeat_count", str(count))
    await _set_setting(db, "heartbeat_last_at", moment.isoformat())

    note = await push_notification(db, "heartbeat", "夜里的便条", content[:500])
    await db.commit()
    logger.info(
        "心跳完成：今晚第 %d 次，夜记 %d 字，通知 id=%s",
        count,
        len(content),
        note.id,
    )
    return {
        "ok": True,
        "night_id": night.isoformat(),
        "count": count,
        "message": content[:200],
    }
