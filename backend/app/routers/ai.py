"""AI 伴侣路由：chat（SSE）、history、memories、persona、notifications、push-token 等。"""

import hashlib
import json
import logging
from contextlib import asynccontextmanager
from datetime import date, datetime

from fastapi import APIRouter, Depends, HTTPException, Query
from fastapi.responses import StreamingResponse
from sqlalchemy import delete, or_, select, text
from sqlalchemy.ext.asyncio import AsyncSession

from app.ai.chat import run_chat
from app.ai.context import load_persona
from app.ai.heartbeat import (
    heartbeat_state,
    run_heartbeat,
    set_heartbeat_on,
)
from app.ai.memory import remember
from app.ai.providers import get_active_provider, provider_status
from app.config import get_settings
from app.database import get_db
from app.services.push import get_push_provider, push_notification, set_push_on
from app.models.ai import (
    AiMessage,
    AiNotification,
    AiPersona,
    AiSetting,
    CalEvent,
    CalMood,
    DiaryQuote,
    HerDiaryEntry,
    MemoryItem,
    NightNote,
    PushToken,
    StoryEntry,
    UserProfile,
    Whisper,
)
from app.schemas.ai import (
    CalEventCreate,
    ChatRequest,
    HerDiaryCreate,
    HistoryImportRequest,
    MemoryCreate,
    MemoryUpdate,
    MoodUpdate,
    PersonaUpdate,
    ProviderUpdate,
    PushTokenCreate,
    QuoteCreate,
    UserProfileUpdate,
    WhisperCreate,
)
from app.schemas.common import success
from app.security import chat_rate_limit, push_rate_limit

router = APIRouter(prefix="/api/v1/ai", tags=["ai"])
logger = logging.getLogger(__name__)


def _ts_key(dt: datetime | None) -> str:
    """去重时间键：统一为 naive 本地墙钟秒级 isoformat。

    App 端补录发 `Instant.toString()` 的 UTC 带 Z 字符串（含毫秒），落库前
    import_history 已 astimezone() 转成本地墙钟；在线消息 created_at 走 MySQL
    NOW() 本来就是本地墙钟——两者同基准，读回都是 naive 本地墙钟。
    这里把 tz-aware 先 astimezone()（转本地）再丢 tzinfo，与落库墙钟对齐。
    """
    if dt is None:
        return ""
    if dt.tzinfo is not None:
        dt = dt.astimezone().replace(tzinfo=None)
    return dt.isoformat(timespec="seconds")


@asynccontextmanager
async def _history_import_lock(db: AsyncSession, session_id: str):
    """Serialize imports for one session across all backend worker processes.

    MySQL advisory locks belong to a DB connection, not a transaction. Keep a
    dedicated connection checked out until the caller's data transaction has
    committed, then release the lock on that same connection.
    """
    bind = db.bind
    if bind is None or bind.dialect.name not in {"mysql", "mariadb"}:
        # Production uses MySQL. Keep non-MySQL test/development databases usable.
        yield
        return

    lock_name = "ai-history-import:" + hashlib.sha256(
        session_id.encode("utf-8")
    ).hexdigest()[:40]
    lock_connection = await bind.connect()
    acquired = False
    try:
        result = await lock_connection.execute(
            text("SELECT GET_LOCK(:lock_name, :timeout)"),
            {"lock_name": lock_name, "timeout": 15},
        )
        if result.scalar_one() != 1:
            raise HTTPException(
                status_code=503,
                detail="会话历史正在补录，请稍后重试",
                headers={"Retry-After": "1"},
            )
        acquired = True
        # End the SELECT transaction while retaining the connection-level lock.
        await lock_connection.commit()
        yield
    finally:
        try:
            if acquired:
                await lock_connection.execute(
                    text("SELECT RELEASE_LOCK(:lock_name)"),
                    {"lock_name": lock_name},
                )
                await lock_connection.commit()
        finally:
            await lock_connection.close()


def _sse_format(event: dict) -> str:
    kind = event.pop("kind", "message")
    return f"event: {kind}\ndata: {json.dumps(event, ensure_ascii=False)}\n\n"


@router.post("/chat", dependencies=[Depends(chat_rate_limit)])
async def chat(
    payload: ChatRequest,
    db: AsyncSession = Depends(get_db),
) -> StreamingResponse:
    async def event_stream():
        async for event in run_chat(
            db,
            payload.message,
            payload.session_id,
            health_summary=payload.health_summary
        ):
            yield _sse_format(event)

    return StreamingResponse(
        event_stream(),
        media_type="text/event-stream",
        headers={
            "Cache-Control": "no-cache",
            "X-Accel-Buffering": "no",
        },
    )


@router.get("/history")
async def history(
    session_id: str = "home",
    limit: int = Query(default=50, ge=1, le=200),
    db: AsyncSession = Depends(get_db),
) -> dict:
    rows = (
        await db.execute(
            select(AiMessage)
            .where(AiMessage.session_id == session_id)
            .order_by(AiMessage.id.desc())
            .limit(limit)
        )
    ).scalars().all()
    return success(
        data=[
            {
                "id": m.id,
                "role": m.role,
                "content": m.content,
                "thinking": m.thinking,
                "created_at": m.created_at.isoformat(),
            }
            for m in reversed(rows)
        ],
        message="获取会话历史成功",
    )


@router.post("/history/import")
async def import_history(
    payload: HistoryImportRequest,
    db: AsyncSession = Depends(get_db),
) -> dict:
    """离线直连消息补录：按提交顺序追加进会话历史（不触发 AI 回复）。

    幂等（4.41 双写修复）：键 = (role, content, created_at) 对**全会话**精确去重，
    不再只看尾部 N 条——旧实现「最后 N 条窗口」在两次补录之间夹入任何新消息
    （如在线对话）就会把已补录的批次挤出窗口，重传再插一遍，滚雪球式双写。
    同一秒内同角色同内容的两条消息视为同一条（真人场景概率≈0，合并无损失）。
    时间基准：落库统一**本地墙钟**（tz-aware 先 astimezone 转本地），与在线消息
    MySQL NOW() 同基准；4.42 曾归一化 UTC，但补录(UTC)与在线(本地)仍差 8 小时，
    4.43 改为统一本地墙钟，App 端按本地解析显示即正确。
    """
    async with _history_import_lock(db, payload.session_id):
        rows = (
            await db.execute(
                select(AiMessage).where(AiMessage.session_id == payload.session_id)
            )
        ).scalars().all()
        existing_keys = {
            (m.role, m.content, _ts_key(m.created_at))
            for m in rows
        }
        # 别名键：App 端补录恒带时间戳；无时间戳的提交按内容匹配（仅异常路径会走到）
        existing_keys |= {(m.role, m.content, "") for m in rows}

        imported = 0
        for item in payload.messages:
            created: datetime | None = None
            if item.created_at:
                try:
                    created = datetime.fromisoformat(item.created_at)
                except ValueError:
                    created = None
            key = (item.role, item.content, _ts_key(created))
            if key in existing_keys:
                continue
            # 落库统一本地墙钟（tz-aware 先 astimezone 转本地）——与在线消息 NOW() 同基准，
            # App 端按本地解析即可显示正确时间（此前补录存 UTC 墙钟，与在线差 8 小时）。
            actual = (created.astimezone().replace(tzinfo=None) if created and created.tzinfo else created) or datetime.now()
            existing_keys.add(key)
            if created is None:
                # 无时间戳的项按插入时刻落库；同时登记「无时间别名键」，重传才稳命中
                existing_keys.add((item.role, item.content, _ts_key(actual)))
            db.add(
                AiMessage(
                    session_id=payload.session_id,
                    role=item.role,
                    content=item.content,
                    thinking=item.thinking,
                    created_at=actual,
                )
            )
            imported += 1
        await db.commit()
    return success(data={"imported": imported, "received": len(payload.messages)}, message="历史补录完成")


def _importance_for_layer(layer: str) -> int:
    return {"L1": 2, "L2": 4, "L3": 5}.get(layer, 3)


def _layer_for_importance(importance: int) -> str:
    if importance >= 5:
        return "L3"
    if importance >= 3:
        return "L2"
    return "L1"


def _source_message_ids(item: MemoryItem) -> list[int]:
    try:
        value = json.loads(item.source_message_ids or "[]")
    except (json.JSONDecodeError, TypeError):
        value = None
    if isinstance(value, list) and all(type(message_id) is int for message_id in value):
        return value
    logger.warning("memory id=%s has invalid source_message_ids; using an empty list", item.id)
    return []


def _memory_data(item: MemoryItem) -> dict:
    return {
        "id": item.id,
        "title": item.title or item.content[:120],
        "type": item.type,
        "content": item.content,
        "importance": item.importance,
        "layer": item.layer,
        "status": item.status,
        "injection_enabled": item.injection_enabled,
        "source_message_ids": _source_message_ids(item),
        "is_unresolved": item.is_unresolved,
        "ref_date": item.ref_date.isoformat() if item.ref_date else None,
        "tags": item.tags,
        "created_at": item.created_at.isoformat(),
        "updated_at": item.updated_at.isoformat(),
    }


@router.get("/memories")
async def list_memories(
    query: str | None = None,
    layer: str | None = Query(default=None, pattern="^L[123]$"),
    status: str | None = Query(default=None, pattern="^(approved|pending)$"),
    injection_enabled: bool | None = None,
    limit: int = Query(default=50, ge=1, le=200),
    db: AsyncSession = Depends(get_db),
) -> dict:
    stmt = select(MemoryItem).order_by(MemoryItem.importance.desc(), MemoryItem.id.desc())
    if query:
        stmt = stmt.where(or_(MemoryItem.title.like(f"%{query}%"), MemoryItem.content.like(f"%{query}%")))
    if layer:
        stmt = stmt.where(MemoryItem.layer == layer)
    if status:
        stmt = stmt.where(MemoryItem.status == status)
    if injection_enabled is not None:
        stmt = stmt.where(MemoryItem.injection_enabled == injection_enabled)
    rows = (await db.execute(stmt.limit(limit))).scalars().all()
    return success(
        data=[
            _memory_data(m)
            for m in rows
        ],
        message="获取记忆列表成功",
    )


@router.post("/memories")
async def create_memory(
    payload: MemoryCreate,
    db: AsyncSession = Depends(get_db),
) -> dict:
    item, created = await remember(
        db,
        payload.content,
        title=payload.title,
        type_=payload.type,
        importance=_importance_for_layer(payload.layer) if payload.layer else payload.importance,
        layer=payload.layer,
        status=payload.status,
        injection_enabled=payload.injection_enabled,
        source_message_ids=payload.source_message_ids,
        tags=payload.tags,
        ref_date=payload.ref_date,
        source="user",
    )
    return success(data={"id": item.id}, message="记忆已保存" if created else "这条记忆已存在")


@router.put("/memories/{memory_id}")
async def update_memory(
    memory_id: int,
    payload: MemoryUpdate,
    db: AsyncSession = Depends(get_db),
) -> dict:
    item = await db.get(MemoryItem, memory_id)
    if item is None:
        raise HTTPException(status_code=404, detail="记忆不存在")
    values = payload.model_dump(exclude_unset=True)
    layer = values.pop("layer", None)
    importance = values.pop("importance", None)
    source_ids = values.pop("source_message_ids", None)
    for name, value in values.items():
        setattr(item, name, value)
    if layer is not None:
        item.layer = layer
        item.importance = _importance_for_layer(layer)
    elif importance is not None:
        item.importance = importance
        item.layer = _layer_for_importance(importance)
    if source_ids is not None:
        item.source_message_ids = json.dumps(sorted(set(source_ids)))
    await db.commit()
    await db.refresh(item)
    return success(data=_memory_data(item), message="记忆已更新")


@router.delete("/memories/{memory_id}")
async def delete_memory(
    memory_id: int,
    db: AsyncSession = Depends(get_db),
) -> dict:
    await db.execute(delete(MemoryItem).where(MemoryItem.id == memory_id))
    await db.commit()
    return success(message="记忆已删除")


@router.get("/persona")
async def get_persona(db: AsyncSession = Depends(get_db)) -> dict:
    return success(data={"content": await load_persona(db)}, message="获取人设成功")


@router.put("/persona")
async def update_persona(
    payload: PersonaUpdate,
    db: AsyncSession = Depends(get_db),
) -> dict:
    row = (
        await db.execute(select(AiPersona).where(AiPersona.id == 1))
    ).scalar_one_or_none()
    if row is None:
        db.add(AiPersona(id=1, content=payload.content))
    else:
        row.content = payload.content
    await db.commit()
    return success(message="人设已更新")


@router.get("/user-profile")
async def get_user_profile(db: AsyncSession = Depends(get_db)) -> dict:
    row = (
        await db.execute(select(UserProfile).where(UserProfile.id == 1))
    ).scalar_one_or_none()
    data = {
        "nickname": row.nickname if row else "",
        "relationship": row.relationship if row else "",
        "preferences": row.preferences if row else "",
        "habits": row.habits if row else "",
        "notes": row.notes if row else "",
    }
    return success(data=data, message="获取用户个性化成功")


@router.put("/user-profile")
async def update_user_profile(
    payload: UserProfileUpdate,
    db: AsyncSession = Depends(get_db),
) -> dict:
    row = (
        await db.execute(select(UserProfile).where(UserProfile.id == 1))
    ).scalar_one_or_none()
    if row is None:
        row = UserProfile(id=1)
        db.add(row)
    for field, value in payload.model_dump(exclude_unset=True).items():
        setattr(row, field, value.strip() if isinstance(value, str) else value)
    await db.commit()
    return success(message="用户个性化已更新")


@router.get("/notifications")
async def notifications(
    since: int = Query(default=0, ge=0),
    db: AsyncSession = Depends(get_db),
) -> dict:
    rows = (
        await db.execute(
            select(AiNotification)
            .where(AiNotification.id > since)
            .order_by(AiNotification.id.desc())
            .limit(100)
        )
    ).scalars().all()
    return success(
        data=[
            {
                "id": n.id,
                "type": n.type,
                "title": n.title,
                "body": n.body,
                "created_at": n.created_at.isoformat(),
            }
            for n in reversed(rows)
        ],
        message="获取通知成功",
    )


@router.post("/push-token")
async def register_push_token(
    payload: PushTokenCreate,
    db: AsyncSession = Depends(get_db),
) -> dict:
    existing = (
        await db.execute(
            select(PushToken).where(
                PushToken.channel == payload.channel, PushToken.token == payload.token
            )
        )
    ).scalar_one_or_none()
    if existing is None:
        db.add(
            PushToken(
                channel=payload.channel,
                token=payload.token,
                device=payload.device,
            )
        )
        await db.commit()
    return success(message="推送 token 已注册")


@router.post("/push/test", dependencies=[Depends(push_rate_limit)])
async def push_test(db: AsyncSession = Depends(get_db)) -> dict:
    """验收端点：真发一条测试推送（force 跳过总开关，落库照常）。

    delivered=false 的两种情形靠 provider 字段区分：
    通道未配置（provider=none）或 ntfy 发送失败（网络/服务端拒绝）。
    """
    s = get_settings()
    provider = get_push_provider()
    note = await push_notification(
        db,
        "test",
        "测试推送",
        "这是小棠后端的测试推送——收到这条，说明夜里便条的链路是通的。",
        force=True,
    )
    delivered = note.delivered_at is not None
    return success(
        data={
            "id": note.id,
            "delivered": delivered,
            "provider": s.PUSH_PROVIDER if provider is not None else "none",
            "topic": s.NTFY_TOPIC if provider is not None else "",
        },
        message="测试推送已送达" if delivered else "推送未送达（通道未配置或发送失败）",
    )


@router.get("/heartbeat")
async def heartbeat_status(db: AsyncSession = Depends(get_db)) -> dict:
    st = await heartbeat_state(db)
    s = get_settings()
    return success(
        data={
            "on": st["on"],
            "push_on": st["push_on"],
            "count": st["count"],
            "max": st["max"],
            "last_at": st["last_at"].isoformat() if st["last_at"] else None,
            "provider": s.PUSH_PROVIDER,
            "topic_configured": bool(s.NTFY_TOPIC),
            "topic": s.NTFY_TOPIC if s.PUSH_PROVIDER == "ntfy" and s.NTFY_TOPIC else "",
        },
        message="获取心跳状态成功",
    )


@router.post("/heartbeat")
async def heartbeat_switch(
    on: bool,
    push_on: bool | None = None,
    db: AsyncSession = Depends(get_db),
) -> dict:
    await set_heartbeat_on(db, on)
    data: dict = {"on": on}
    if push_on is not None:
        await set_push_on(db, push_on)
        data["push_on"] = push_on
    return success(data=data, message="心跳开关已更新")


@router.post("/heartbeat/trigger")
async def trigger_heartbeat(
    db: AsyncSession = Depends(get_db),
) -> dict:
    """调试/验收端点：立即执行一次心跳（跳过时间窗与 40 分钟条件，仍遵守开关与配额）。"""
    result = await run_heartbeat(db, force_window=True, force_idle=True)
    if result.get("ok"):
        return success(data=result, message="心跳已执行")
    return success(data=result, message=result.get("reason", "心跳未执行"))


@router.get("/provider")
async def get_provider(db: AsyncSession = Depends(get_db)) -> dict:
    active = await get_active_provider(db)
    return success(data=provider_status(active), message="获取模型供应商成功")


@router.put("/provider")
async def set_provider(
    payload: ProviderUpdate,
    db: AsyncSession = Depends(get_db),
) -> dict:
    config = get_settings().ai_provider_config(payload.provider)
    if not config.configured:
        raise HTTPException(
            status_code=409,
            detail=f"{payload.provider.upper()} 尚未在服务器 .env 中配置 API Key",
        )
    row = (
        await db.execute(select(AiSetting).where(AiSetting.key == "provider_override"))
    ).scalar_one_or_none()
    if row is None:
        db.add(AiSetting(key="provider_override", value=payload.provider))
    else:
        row.value = payload.provider
    await db.commit()
    return success(data=provider_status(payload.provider), message="后端模型已切换")


# ---------- 悄悄话 ----------


@router.get("/whispers")
async def list_whispers(
    limit: int = Query(default=200, ge=1, le=500),
    db: AsyncSession = Depends(get_db),
) -> dict:
    rows = (
        await db.execute(select(Whisper).order_by(Whisper.id.desc()).limit(limit))
    ).scalars().all()
    return success(
        data=[
            {
                "id": w.id,
                "who": w.who,
                "text": w.text,
                "created_at": w.created_at.isoformat(),
            }
            for w in reversed(rows)
        ],
        message="获取悄悄话成功",
    )


@router.post("/whispers")
async def create_whisper(
    payload: WhisperCreate,
    db: AsyncSession = Depends(get_db),
) -> dict:
    db.add(Whisper(who=payload.who, text=payload.text))
    await db.commit()
    return success(message="已放下")


@router.delete("/whispers/{whisper_id}")
async def delete_whisper(
    whisper_id: int,
    db: AsyncSession = Depends(get_db),
) -> dict:
    await db.execute(delete(Whisper).where(Whisper.id == whisper_id))
    await db.commit()
    return success(message="已删除")


# ---------- 日历 ----------


@router.get("/cal")
async def get_calendar(
    year: int = Query(ge=2000, le=2100),
    month: int = Query(ge=1, le=12),
    db: AsyncSession = Depends(get_db),
) -> dict:
    start = date(year, month, 1)
    end = date(year + 1, 1, 1) if month == 12 else date(year, month + 1, 1)
    events = (
        await db.execute(
            select(CalEvent)
            .where(CalEvent.date >= start, CalEvent.date < end)
            .order_by(CalEvent.date.asc(), CalEvent.time.asc())
        )
    ).scalars().all()
    moods = (
        await db.execute(select(CalMood).where(CalMood.date >= start, CalMood.date < end))
    ).scalars().all()
    return success(
        data={
            "events": [
                {
                    "id": e.id,
                    "date": e.date.isoformat(),
                    "text": e.text,
                    "time": e.time,
                    "yearly": e.yearly,
                    "special": e.special,
                }
                for e in events
            ],
            "moods": {
                m.date.isoformat(): {"mood": m.mood, "note": m.note}
                for m in moods
            },
        },
        message="获取日历成功",
    )


@router.post("/cal/events")
async def add_cal_event(
    payload: CalEventCreate,
    db: AsyncSession = Depends(get_db),
) -> dict:
    db.add(
        CalEvent(
            date=payload.date,
            text=payload.text,
            time=payload.time,
            yearly=payload.yearly,
            special=payload.special,
        )
    )
    await db.commit()
    return success(message="已记入日历")


@router.delete("/cal/events/{event_id}")
async def remove_cal_event(
    event_id: int,
    db: AsyncSession = Depends(get_db),
) -> dict:
    await db.execute(delete(CalEvent).where(CalEvent.id == event_id))
    await db.commit()
    return success(message="日历事件已删除")


@router.put("/cal/mood")
async def update_mood(
    payload: MoodUpdate,
    db: AsyncSession = Depends(get_db),
) -> dict:
    row = (
        await db.execute(select(CalMood).where(CalMood.date == payload.date))
    ).scalar_one_or_none()
    if row is None:
        db.add(CalMood(date=payload.date, mood=payload.mood, note=payload.note))
    else:
        row.mood = payload.mood
        row.note = payload.note
    await db.commit()
    return success(message="心情已记录")


# ---------- 日记 ----------


def _story_out(s: StoryEntry) -> dict:
    return {
        "id": s.id,
        "date": s.date.isoformat(),
        "title": s.title,
        "content": s.content,
        "keywords": s.keywords,
        "intensity": s.intensity,
        "valence": s.valence,
        "arousal": s.arousal,
        "unresolved": s.unresolved,
        "created_at": s.created_at.isoformat(),
    }


@router.get("/diary")
async def get_diary(
    view: str = Query(default="timeline", pattern="^(timeline|wall|hers|night|quotes)$"),
    limit: int = Query(default=100, ge=1, le=500),
    db: AsyncSession = Depends(get_db),
) -> dict:
    if view in ("timeline", "wall"):
        rows = (
            await db.execute(
                select(StoryEntry)
                .order_by(StoryEntry.date.desc(), StoryEntry.id.desc())
                .limit(limit)
            )
        ).scalars().all()
        return success(data=[_story_out(s) for s in rows], message="获取日记成功")
    if view == "hers":
        rows = (
            await db.execute(
                select(HerDiaryEntry).order_by(HerDiaryEntry.id.desc()).limit(limit)
            )
        ).scalars().all()
        return success(
            data=[
                {"id": h.id, "text": h.text, "created_at": h.created_at.isoformat()}
                for h in rows
            ],
            message="获取碎碎念成功",
        )
    if view == "night":
        rows = (
            await db.execute(
                select(NightNote)
                .order_by(NightNote.date.desc(), NightNote.id.desc())
                .limit(limit)
            )
        ).scalars().all()
        return success(
            data=[
                {
                    "id": n.id,
                    "date": n.date.isoformat(),
                    "time": n.time,
                    "content": n.content,
                }
                for n in rows
            ],
            message="获取夜记成功",
        )
    rows = (
        await db.execute(
            select(DiaryQuote)
            .where(DiaryQuote.retired_at.is_(None))
            .order_by(DiaryQuote.id.desc())
            .limit(limit)
        )
    ).scalars().all()
    return success(
        data=[
            {
                "id": q.id,
                "quote": q.quote,
                "note": q.note,
                "ref_date": q.ref_date.isoformat() if q.ref_date else None,
            }
            for q in rows
        ],
        message="获取摘录成功",
    )


@router.post("/diary/hers")
async def add_her_diary(
    payload: HerDiaryCreate,
    db: AsyncSession = Depends(get_db),
) -> dict:
    db.add(HerDiaryEntry(text=payload.text))
    await db.commit()
    return success(message="已记下")


@router.post("/diary/quotes")
async def add_quote(
    payload: QuoteCreate,
    db: AsyncSession = Depends(get_db),
) -> dict:
    active = (
        await db.execute(select(DiaryQuote).where(DiaryQuote.retired_at.is_(None)))
    ).scalars().all()
    if len(active) >= 10:
        oldest = min(active, key=lambda q: q.id)
        oldest.retired_at = datetime.now()
    db.add(DiaryQuote(quote=payload.quote, note=payload.note, ref_date=payload.ref_date))
    await db.commit()
    return success(message="已摘录")


@router.delete("/diary/hers/{entry_id}")
async def remove_her_diary(
    entry_id: int,
    db: AsyncSession = Depends(get_db),
) -> dict:
    await db.execute(delete(HerDiaryEntry).where(HerDiaryEntry.id == entry_id))
    await db.commit()
    return success(message="本子条目已删除")


@router.delete("/diary/night/{note_id}")
async def remove_night_note(
    note_id: int,
    db: AsyncSession = Depends(get_db),
) -> dict:
    await db.execute(delete(NightNote).where(NightNote.id == note_id))
    await db.commit()
    return success(message="夜记已删除")


@router.delete("/diary/quotes/{quote_id}")
async def remove_quote(
    quote_id: int,
    db: AsyncSession = Depends(get_db),
) -> dict:
    await db.execute(delete(DiaryQuote).where(DiaryQuote.id == quote_id))
    await db.commit()
    return success(message="摘录已删除")


# ---------- 记忆库备份与读档 ----------


@router.get("/backups")
async def backups_list() -> dict:
    """备份目录内快照列表（新→旧）；未配置目录返回空。"""
    from app.services.backup import list_backups

    return success(data=list_backups(), message="获取备份列表成功")


@router.post("/backups/run")
async def backups_run(db: AsyncSession = Depends(get_db)) -> dict:
    """立即做一份快照（手动触发；TF 卡插上即可备）。"""
    from app.services.backup import create_backup

    result = await create_backup(db)
    if not result.get("ok"):
        return success(data=result, message=result.get("reason", "备份未执行"))
    return success(data=result, message="备份完成")


@router.post("/backups/restore")
async def backups_restore(
    filename: str = Query(min_length=1, max_length=200),
    confirm: str = Query(min_length=1, max_length=20),
    db: AsyncSession = Depends(get_db),
) -> dict:
    """读档：整库回滚 AI 域到指定快照。confirm 必须为 REPLACE（防误触）。

    恢复前自动做一份 pre_restore 快照，回滚错了还能再滚回来。
    """
    if confirm != "REPLACE":
        raise HTTPException(status_code=400, detail="confirm 必须为 REPLACE")
    from app.services.backup import restore_backup

    result = await restore_backup(db, filename)
    if not result.get("ok"):
        return success(data=result, message=result.get("reason", "恢复未执行"))
    return success(data=result, message="读档完成")
