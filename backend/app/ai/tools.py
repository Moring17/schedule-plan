"""AI 工具注册与执行：计划（权限 A）、日历、日记、悄悄话、记忆、心跳额度。"""

import json
from datetime import date, datetime, time, timedelta
from typing import Any

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.ai import (
    CalEvent,
    CalMood,
    HerDiaryEntry,
    MemoryItem,
    StoryEntry,
    Whisper,
)
from app.models.plan import Plan, PlanStatus
from app.models.tag import Tag
from app.ai.memory import remember, retrieve_memories
from app.config import get_settings
from app.mcp.focus_client import FocusAnalysisClient
from app.mcp.focus_contract import TOOL_NAME, failure
from app.mcp.focus_contract import REPORT_TOOL_NAME, report_failure, report_scope, same_scope
from app.services.focus_ingestion import OwnerContext
from app.schemas.ai import FocusReviewContext, FocusAnalysisContext


def _ok(**kwargs: Any) -> dict[str, Any]:
    return {"ok": True, **kwargs}


def _err(message: str) -> dict[str, Any]:
    return {"ok": False, "error": message}


def _parse_date(value: str | None) -> date | None:
    if not value:
        return None
    try:
        return date.fromisoformat(value[:10])
    except ValueError:
        return None


def _parse_dt(value: str | None) -> datetime | None:
    if not value:
        return None
    try:
        return datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError:
        return None


TOOL_SPECS: list[dict[str, Any]] = [
    {
        "type": "function",
        "function": {
            "name": "list_plans",
            "description": "查看某日期范围内的计划（含 AI 创建的计划）。",
            "parameters": {
                "type": "object",
                "properties": {
                    "start_date": {"type": "string", "description": "YYYY-MM-DD，默认今天"},
                    "end_date": {"type": "string", "description": "YYYY-MM-DD，默认明天"},
                },
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "create_plan",
            "description": "创建一条计划（标记为 AI 创建）。用户交代的事直接记，不要问要不要记。",
            "parameters": {
                "type": "object",
                "properties": {
                    "title": {"type": "string"},
                    "description": {"type": "string"},
                    "start_time": {"type": "string", "description": "ISO 时间，如 2026-08-28T14:00"},
                    "end_time": {"type": "string", "description": "ISO 时间"},
                    "priority": {"type": "string", "enum": ["high", "medium", "low"]},
                },
                "required": ["title"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "complete_plan",
            "description": "完成一条计划。只能完成 AI 自己创建的计划，不能完成/修改用户创建的计划。",
            "parameters": {
                "type": "object",
                "properties": {"plan_id": {"type": "integer"}},
                "required": ["plan_id"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "add_cal_event",
            "description": "往日历加一条事件。用户说了某天要做什么，直接记，不要问要不要记。",
            "parameters": {
                "type": "object",
                "properties": {
                    "date": {"type": "string", "description": "YYYY-MM-DD"},
                    "text": {"type": "string"},
                    "time": {"type": "string", "description": "HH:MM 可选"},
                    "yearly": {"type": "boolean", "description": "每年重复（生日/纪念日）"},
                    "special": {"type": "boolean", "description": "重要日子"},
                },
                "required": ["date", "text"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "set_mood",
            "description": "记录某天的心情（五选一：开心/平静/累/烦/难受）。",
            "parameters": {
                "type": "object",
                "properties": {
                    "date": {"type": "string", "description": "YYYY-MM-DD"},
                    "mood": {"type": "string", "enum": ["开心", "平静", "累", "烦", "难受"]},
                    "note": {"type": "string"},
                },
                "required": ["date", "mood"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "write_story",
            "description": "给自己写一段日记记忆。正文自由写，不要填表；带情绪三标记（强度 1-5、效价 -5..5、唤醒度 1-5）。",
            "parameters": {
                "type": "object",
                "properties": {
                    "date": {"type": "string", "description": "YYYY-MM-DD，默认今天"},
                    "content": {"type": "string"},
                    "keywords": {"type": "string"},
                    "intensity": {"type": "integer", "minimum": 1, "maximum": 5},
                    "valence": {"type": "integer", "minimum": -5, "maximum": 5},
                    "arousal": {"type": "integer", "minimum": 1, "maximum": 5},
                    "unresolved": {"type": "boolean", "description": "还压在心头没放下"},
                },
                "required": ["content"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "read_whispers",
            "description": "读取悄悄话（用户写在抽屉里的话，知道但不说破）。",
            "parameters": {
                "type": "object",
                "properties": {"limit": {"type": "integer"}},
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "write_whisper",
            "description": "写一条悄悄话（写在抽屉里，不在聊天里提）。",
            "parameters": {
                "type": "object",
                "properties": {"text": {"type": "string"}},
                "required": ["text"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "remember",
            "description": "记住一件重要的事。重要的必须稀缺，不要记琐碎内容。",
            "parameters": {
                "type": "object",
                "properties": {
                    "content": {"type": "string"},
                    "type": {"type": "string", "enum": ["profile", "preference", "event", "relationship", "lesson"]},
                    "importance": {"type": "integer", "minimum": 1, "maximum": 5},
                    "tags": {"type": "string"},
                },
                "required": ["content"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "note_trivia",
            "description": "把小本本（碎碎念）记一条：他随口说的小事、喜好、日常碎语。跟 remember 的区别：这些是琐碎、不重要的内容，不值得进记忆库，但可以记在本子上。",
            "parameters": {
                "type": "object",
                "properties": {
                    "text": {"type": "string", "description": "碎碎念内容，尽量保留原话"},
                },
                "required": ["text"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "retrieve_memories",
            "description": "按关键词检索记忆库。",
            "parameters": {
                "type": "object",
                "properties": {"query": {"type": "string"}, "limit": {"type": "integer"}},
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "check_heartbeat_quota",
            "description": "查看心跳开关与今晚已醒次数。",
            "parameters": {"type": "object", "properties": {}},
        },
    },
]


async def execute_tool(db: AsyncSession, name: str, args: dict[str, Any], *,
                       focus_owner: OwnerContext | None = None,
                       focus_context: FocusReviewContext | None = None,
                       focus_analysis_context: FocusAnalysisContext | None = None) -> dict[str, Any]:
    """按名称执行工具，返回给模型的结果（dict，最终会序列化为 JSON）。"""
    if focus_analysis_context is not None and name != REPORT_TOOL_NAME:
        return {**report_failure("TOOL_NOT_ALLOWED").model_dump(mode="json", by_alias=True),
                "message": "标签分析只允许读取选定范围报告，不能修改计划、标签、记忆或调用其他工具。"}
    if focus_context is not None and name != TOOL_NAME:
        return {**failure("TOOL_NOT_ALLOWED").model_dump(mode="json", by_alias=True),
                "message": "专注复盘只允许读取选定会话，不能修改计划、标签或调用其他工具。"}
    if name == REPORT_TOOL_NAME:
        if not get_settings().FOCUS_MCP_ENABLED:
            result = report_failure("TOOL_NOT_ALLOWED")
        elif focus_owner is None:
            result = report_failure("AUTH_REQUIRED")
        elif focus_analysis_context is None:
            result = report_failure("INVALID_FIELD")
        else:
            try:
                scope = report_scope(args)
                matched = same_scope(scope, focus_analysis_context.scope())
            except ValueError:
                matched = False
            result = (await FocusAnalysisClient().get_focus_tag_report(focus_owner, args)
                      if matched else report_failure("INVALID_FIELD"))
        data = result.model_dump(mode="json", by_alias=True)
        data["message"] = ("标签报告已读取；样本不足的分支保持数据积累中，不推断关联。" if result.ok else
            f"标签报告暂不可用（{result.error_code}），可继续普通对话；请勿推断未验证的统计事实。")
        return data
    if name == TOOL_NAME:
        if not get_settings().FOCUS_MCP_ENABLED:
            result = failure("TOOL_NOT_ALLOWED")
        elif focus_owner is None:
            result = failure("AUTH_REQUIRED")
        elif not isinstance(args, dict) or set(args) != {"session_id"}:
            result = failure("INVALID_FIELD")
        elif focus_context is not None and args["session_id"] != focus_context.server_session_id:
            result = failure("INVALID_FIELD")
        else:
            result = await FocusAnalysisClient().get_focus_session_summary(focus_owner, args["session_id"])
            if result.ok and focus_context is not None and (
                result.summary.client_session_id != focus_context.client_session_id
                or result.summary.client_updated_at != focus_context.client_updated_at
            ):
                result = failure("INVALID_RESPONSE")
        data = result.model_dump(mode="json", by_alias=True)
        data["message"] = ("专注摘要已读取" if result.ok else
                           f"专注数据暂不可用（{result.error_code}），可继续普通对话；请勿推断缺失数据。")
        return data
    handler = _HANDLERS.get(name)
    if handler is None:
        return _err(f"未知工具: {name}")
    try:
        return await handler(db, args)
    except Exception as exc:  # 工具异常不能把对话带崩
        return _err(f"{name} 执行失败: {exc}")


async def _list_plans(db: AsyncSession, args: dict[str, Any]) -> dict[str, Any]:
    today = date.today()
    start = _parse_date(args.get("start_date")) or today
    end = _parse_date(args.get("end_date")) or today + timedelta(days=1)
    start_dt = datetime.combine(start, time.min)
    end_dt = datetime.combine(end + timedelta(days=1), time.min)
    rows = (
        await db.execute(
            select(Plan)
            .where(
                Plan.deleted_at.is_(None),
                Plan.start_time >= start_dt,
                Plan.start_time < end_dt,
            )
            .order_by(Plan.start_time.asc())
        )
    ).scalars().all()
    return _ok(
        plans=[
            {
                "id": p.id,
                "title": p.title,
                "start_time": p.start_time.isoformat() if p.start_time else None,
                "end_time": p.end_time.isoformat() if p.end_time else None,
                "priority": p.priority,
                "status": p.status,
                "source": p.source,
            }
            for p in rows
        ]
    )


async def _create_plan(db: AsyncSession, args: dict[str, Any]) -> dict[str, Any]:
    title = (args.get("title") or "").strip()
    if not title:
        return _err("计划标题不能为空")
    plan = Plan(
        title=title[:200],
        description=(args.get("description") or "").strip()[:2000] or None,
        start_time=_parse_dt(args.get("start_time")),
        end_time=_parse_dt(args.get("end_time")),
        priority=(args.get("priority") or "medium"),
        status=PlanStatus.TODO.value,
        source="ai",
    )
    db.add(plan)
    await db.commit()
    await db.refresh(plan)
    return _ok(plan_id=plan.id, title=plan.title, message="已记入你的计划")


async def _complete_plan(db: AsyncSession, args: dict[str, Any]) -> dict[str, Any]:
    plan_id = args.get("plan_id")
    if not isinstance(plan_id, int):
        return _err("plan_id 必须是整数")
    plan = (
        await db.execute(select(Plan).where(Plan.id == plan_id, Plan.deleted_at.is_(None)))
    ).scalar_one_or_none()
    if plan is None:
        return _err("计划不存在")
    if plan.source != "ai":
        return _err("权限：只能完成自己创建的计划，不能动用户的计划")
    plan.status = PlanStatus.DONE.value
    await db.commit()
    return _ok(plan_id=plan.id, message="已完成")


async def _add_cal_event(db: AsyncSession, args: dict[str, Any]) -> dict[str, Any]:
    day = _parse_date(args.get("date"))
    text = (args.get("text") or "").strip()
    if day is None or not text:
        return _err("date 与 text 必填")
    event = CalEvent(
        date=day,
        text=text[:200],
        time=args.get("time") or None,
        yearly=bool(args.get("yearly", False)),
        special=bool(args.get("special", False)),
    )
    db.add(event)
    await db.commit()
    await db.refresh(event)
    return _ok(event_id=event.id, message="已记入日历")


async def _set_mood(db: AsyncSession, args: dict[str, Any]) -> dict[str, Any]:
    day = _parse_date(args.get("date"))
    mood = (args.get("mood") or "").strip()
    if day is None or not mood:
        return _err("date 与 mood 必填")
    existing = (
        await db.execute(select(CalMood).where(CalMood.date == day))
    ).scalar_one_or_none()
    if existing:
        existing.mood = mood
        existing.note = (args.get("note") or existing.note or "").strip() or None
    else:
        db.add(CalMood(date=day, mood=mood, note=(args.get("note") or "").strip() or None))
    await db.commit()
    return _ok(message=f"已记录 {day.isoformat()} 的心情")


async def _write_story(db: AsyncSession, args: dict[str, Any]) -> dict[str, Any]:
    content = (args.get("content") or "").strip()
    if not content:
        return _err("content 必填")
    entry = StoryEntry(
        date=_parse_date(args.get("date")) or date.today(),
        content=content[:8000],
        title=(args.get("title") or "").strip()[:200] or None,
        keywords=(args.get("keywords") or "").strip()[:500] or None,
        intensity=int(args.get("intensity", 3)),
        valence=int(args.get("valence", 0)),
        arousal=int(args.get("arousal", 3)),
        unresolved=bool(args.get("unresolved", False)),
    )
    db.add(entry)
    await db.commit()
    await db.refresh(entry)
    return _ok(story_id=entry.id, message="日记已写下")


async def _read_whispers(db: AsyncSession, args: dict[str, Any]) -> dict[str, Any]:
    limit = min(int(args.get("limit", 20)), 50)
    rows = (
        await db.execute(select(Whisper).order_by(Whisper.id.desc()).limit(limit))
    ).scalars().all()
    return _ok(
        whispers=[
            {"who": w.who, "text": w.text, "at": w.created_at.isoformat()}
            for w in reversed(rows)
        ]
    )


async def _write_whisper(db: AsyncSession, args: dict[str, Any]) -> dict[str, Any]:
    text = (args.get("text") or "").strip()
    if not text:
        return _err("text 必填")
    db.add(Whisper(who="ai", text=text[:2000]))
    await db.commit()
    return _ok(message="已放进抽屉")


async def _remember(db: AsyncSession, args: dict[str, Any]) -> dict[str, Any]:
    content = (args.get("content") or "").strip()
    if not content:
        return _err("content 必填")
    item, created = await remember(
        db,
        content,
        type_=(args.get("type") or "event"),
        importance=int(args.get("importance", 3)),
        tags=(args.get("tags") or "").strip() or None,
        source="ai",
    )
    return _ok(memory_id=item.id, message="已记住" if created else "这件事已经记过了")


async def _note_trivia(db: AsyncSession, args: dict[str, Any]) -> dict[str, Any]:
    text = (args.get("text") or "").strip()
    if not text:
        return _err("text 必填")
    db.add(HerDiaryEntry(text=text[:2000]))
    await db.commit()
    return _ok(message="记在小本本上了")


async def _retrieve_memories(db: AsyncSession, args: dict[str, Any]) -> dict[str, Any]:
    items = await retrieve_memories(
        db, query=args.get("query"), limit=min(int(args.get("limit", 8)), 20)
    )
    return _ok(
        memories=[
            {"id": m.id, "content": m.content, "importance": m.importance}
            for m in items
        ]
    )


async def _check_heartbeat_quota(db: AsyncSession, args: dict[str, Any]) -> dict[str, Any]:
    # 函数内导入避免与 heartbeat.py（引用了 TOOL_SPECS）循环依赖
    from app.ai.heartbeat import heartbeat_state, quota_ok
    from app.ai.heartbeat import now_local

    st = await heartbeat_state(db)
    ok, why = await quota_ok(db, now_local())
    return _ok(
        on=st["on"],
        push_on=st["push_on"],
        count=st["count"],
        max=st["max"],
        last_at=st["last_at"].isoformat() if st["last_at"] else None,
        can_wake=ok,
        note=why or "今晚还有心跳额度",
    )


_HANDLERS = {
    "list_plans": _list_plans,
    "create_plan": _create_plan,
    "complete_plan": _complete_plan,
    "add_cal_event": _add_cal_event,
    "set_mood": _set_mood,
    "write_story": _write_story,
    "read_whispers": _read_whispers,
    "write_whisper": _write_whisper,
    "remember": _remember,
    "note_trivia": _note_trivia,
    "retrieve_memories": _retrieve_memories,
    "check_heartbeat_quota": _check_heartbeat_quota,
}
