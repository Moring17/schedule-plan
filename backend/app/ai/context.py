"""上下文组装：把 persona、规矩、记忆、计划、悄悄话、日历、日记、健康、历史拼成系统提示。"""

from datetime import date, datetime, time, timedelta
from pathlib import Path

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.ai.memory import memory_block
from app.config import get_settings
from app.models.ai import (
    AiMessage,
    AiPersona,
    AiSetting,
    CalEvent,
    CalMood,
    ConversationSummary,
    HerDiaryEntry,
    StoryEntry,
    UserProfile,
    Whisper,
)
from app.models.daily_record import DailyRecord
from app.models.plan import Plan

_PERSONA_PATH = Path(__file__).parent / "persona.md"
_RULES_PATH = Path(__file__).parent / "rules.md"


def load_persona_base() -> str:
    return _read_file(_PERSONA_PATH)


async def load_persona(db: AsyncSession) -> str:
    """人设以数据库为准（App 记忆页编辑保存处）；无记录时回退 persona.md 并落库种子。

    修复（排障 4.39）：此前 build_system_prompt 只读 persona.md 文件，
    App 端人设编辑（PUT /ai/persona 写 ai_persona 表）对在线对话从未生效。
    """
    row = (
        await db.execute(select(AiPersona).where(AiPersona.id == 1))
    ).scalar_one_or_none()
    if row is not None:
        return row.content
    base = _read_file(_PERSONA_PATH)
    db.add(AiPersona(id=1, content=base))
    await db.commit()
    return base


def load_rules() -> str:
    return _read_file(_RULES_PATH)


def _read_file(path: Path) -> str:
    try:
        return path.read_text(encoding="utf-8").strip()
    except OSError:
        return ""


_PLAN_STATUS_LABEL = {
    "todo": "待办",
    "in_progress": "进行中",
    "done": "已完成",
    "cancelled": "已取消",
}


async def _plans_block(db: AsyncSession, today: date) -> str:
    start = datetime.combine(today, time.min)
    end = datetime.combine(today + timedelta(days=2), time.min) - timedelta(seconds=1)
    rows = (
        await db.execute(
            select(Plan)
            .where(
                Plan.deleted_at.is_(None),
                # 只注入未完成计划——已完成的注入只会诱导 AI 反复提及旧事
                Plan.status.in_(["todo", "in_progress"]),
                Plan.start_time >= start,
                Plan.start_time <= end,
            )
            .order_by(Plan.start_time.asc())
        )
    ).scalars().all()
    if not rows:
        return ""
    now = datetime.now()
    lines = ["【计划】今天与明天的安排："]
    for p in rows:
        when = p.start_time.strftime("%m-%d %H:%M") if p.start_time else "未定时间"
        src = "（AI 创建）" if p.source == "ai" else ""
        overdue = "（已过点，他自己知道，别催）" if p.start_time and p.start_time < now else ""
        lines.append(
            f"- {when} {p.title} [{_PLAN_STATUS_LABEL.get(p.status, p.status)}]{overdue}{src}"
        )
    # 重复提醒压制：计划块每次对话都注入，不抑制则 AI 每轮都提"账本/该做了"
    lines.append("（这些安排已告知过；除非他主动问起或状态有变化，不要重复提醒或催促。）")
    return "\n".join(lines)


async def _whispers_block(db: AsyncSession, limit: int = 5) -> str:
    rows = (
        await db.execute(select(Whisper).order_by(Whisper.created_at.desc()).limit(limit))
    ).scalars().all()
    if not rows:
        return ""
    lines = ["【悄悄话】（用户写在这个抽屉里的，你能看见，但不说破）"]
    for w in reversed(rows):
        who = "他" if w.who == "her" else "我"
        at = w.created_at.strftime("%m-%d %H:%M")
        lines.append(f"- {at} {who}：{w.text[:200]}")
    return "\n".join(lines)


async def _hers_block(db: AsyncSession, limit: int = 8) -> str:
    """碎碎念（你的本子）：他随手记的小事，你能看见也能提，不占记忆库位置。"""
    rows = (
        await db.execute(
            select(HerDiaryEntry).order_by(HerDiaryEntry.created_at.desc()).limit(limit)
        )
    ).scalars().all()
    if not rows:
        return ""
    lines = ["【碎碎念】（他在本子里随手记的小事，你可以自然地提起，但别刻意复述整段）"]
    for h in reversed(rows):
        at = h.created_at.strftime("%m-%d %H:%M")
        lines.append(f"- {at}：{h.text[:200]}")
    return "\n".join(lines)


async def _calendar_block(db: AsyncSession, today: date) -> str:
    start = today - timedelta(days=2)
    events = (
        await db.execute(
            select(CalEvent)
            .where(CalEvent.date >= start, CalEvent.date <= today)
            .order_by(CalEvent.date.asc())
        )
    ).scalars().all()
    moods = (
        await db.execute(
            select(CalMood).where(CalMood.date >= start, CalMood.date <= today)
        )
    ).scalars().all()
    parts: list[str] = []
    if events:
        parts.append("【日历】" + "；".join(f"{e.date.isoformat()} {e.text}" for e in events))
    if moods:
        parts.append(
            "【心情】"
            + "；".join(f"{m.date.isoformat()} {m.mood}" for m in moods)
        )
    return "\n".join(parts)


async def _diary_block(db: AsyncSession, today: date) -> str:
    start = today - timedelta(days=2)
    rows = (
        await db.execute(
            select(StoryEntry).where(StoryEntry.date >= start).order_by(StoryEntry.date.desc())
        )
    ).scalars().all()
    if not rows:
        return ""
    parts = ["【最近日记】"]
    for s in rows[:2]:
        parts.append(f"- {s.date.isoformat()}：{s.content[:300]}")
    return "\n".join(parts)


async def _health_block(db: AsyncSession, today: date) -> str:
    row = (
        await db.execute(
            select(DailyRecord).where(DailyRecord.date == today).order_by(DailyRecord.id.desc())
        )
    ).scalar_one_or_none()
    if row is None:
        return ""
    return (
        "【身体】"
        f"步数 {row.steps or '-'}；静息/心率均值 {row.heart_rate_avg or '-'}；"
        f"睡眠 {row.sleep_hours or '-'} 小时（同步数字，不是实时）"
    )


def _msg_stamp(ts: datetime, prev_ts: datetime | None, prev_date: date | None) -> str | None:
    """历史消息的时间标注：只有需要时才标，控制 token 增量。

    规则（AI 从【当前时间】锚点就能推断"刚才"，无需每条都标）：
    - 第一条消息：必标 `MM-DD HH:mm`（没有前文可推断时刻）；
    - 跨天（日期变化）：标 `MM-DD HH:mm`（AI 要知道是"前一天"）；
    - 与上一条间隔 > 60 分钟：当天内标 `HH:mm`（AI 要知道是"几小时前"）；
    - 否则不标（连续对话，省 token 也保前缀缓存稳定）。
    """
    if prev_ts is None:
        return ts.strftime("%m-%d %H:%M")
    if ts.date() != (prev_date or prev_ts.date()):
        return ts.strftime("%m-%d %H:%M")
    if (ts - prev_ts).total_seconds() > 60 * 60:
        return ts.strftime("%H:%M")
    return None


async def _history_messages(db: AsyncSession, session_id: str, limit: int = 15) -> list[dict]:
    rows = (
        await db.execute(
            select(AiMessage)
            .where(AiMessage.session_id == session_id)
            .order_by(AiMessage.id.desc())
            .limit(limit)
        )
    ).scalars().all()
    messages = []
    prev_ts: datetime | None = None
    prev_date: date | None = None
    for m in reversed(rows):
        if m.role in {"user", "assistant"}:
            content = m.content or ""
            # 只给 user 消息标注时间（assistant 回复紧跟其 user，不需要）；
            # 间隔标注：第一条 / 跨天 / 间隔>60min 才带，token 增量最小化。
            if m.role == "user" and m.created_at is not None:
                stamp = _msg_stamp(m.created_at, prev_ts, prev_date)
                if stamp:
                    content = f"[{stamp}] {content}"
            messages.append({"role": m.role, "content": content})
            if m.created_at is not None:
                prev_ts = m.created_at
                prev_date = m.created_at.date()
    return messages


async def _summary_block(db: AsyncSession, session_id: str) -> str:
    row = (
        await db.execute(
            select(ConversationSummary)
            .where(ConversationSummary.session_id == session_id)
            .order_by(ConversationSummary.id.desc())
            .limit(1)
        )
    ).scalar_one_or_none()
    if row is None:
        return ""
    return f"【过往摘要】{row.summary[:800]}"


async def _heartbeat_block(db: AsyncSession) -> str:
    """心跳状态：今晚是否已醒、第几次（规则注入用）。"""
    night = ""
    count = 0
    for key in ("heartbeat_night", "heartbeat_count", "heartbeat_on"):
        row = (
            await db.execute(select(AiSetting).where(AiSetting.key == key))
        ).scalar_one_or_none()
        value = "" if row is None else row.value
        if key == "heartbeat_night":
            night = value
        elif key == "heartbeat_count":
            try:
                count = int(value or "0")
            except ValueError:
                count = 0
        elif key == "heartbeat_on" and value == "0":
            return ""
    # 夜晚归属日与心跳一致：23:30 之后属当天，凌晨属前一天
    current_night = (datetime.now() - timedelta(hours=23, minutes=30)).date().isoformat()
    if night == current_night and count > 0:
        return f"【心跳】今晚已醒来 {count} 次，额度 2 次；他可能已睡，说话轻一点。"
    return ""


async def _user_profile_block(db: AsyncSession) -> str:
    """用户个性化：他主动写下的称呼/关系/偏好/习惯，注入【关于你】。"""
    row = (
        await db.execute(select(UserProfile).where(UserProfile.id == 1))
    ).scalar_one_or_none()
    if row is None:
        return ""
    lines: list[str] = []
    if row.nickname:
        lines.append(f"称呼：{row.nickname}")
    if row.relationship:
        lines.append(f"关系：{row.relationship}")
    if row.preferences:
        lines.append(f"偏好：{row.preferences}")
    if row.habits:
        lines.append(f"习惯：{row.habits}")
    if row.notes:
        lines.append(f"其他：{row.notes}")
    if not lines:
        return ""
    return "【关于你】（他主动写下的，用来熟悉他，不要质疑或纠正）\n" + "\n".join(lines)


def _time_block() -> str:
    """当前时间锚点：精确到分钟、放在系统提示末尾——前缀（人设/规矩/记忆/计划…）
    不变则前缀缓存仍命中，时间块在末尾只损失自身几十 token 的缓存。
    用户明确要求 AI 知道具体时刻，4.44 起从整点改为分钟精度。"""
    now = datetime.now()
    weekday = "一二三四五六日"[now.weekday()]
    return (
        f"【当前时间】{now.year}年{now.month}月{now.day}日 星期{weekday} "
        f"{now.hour:02d}:{now.minute:02d}。"
        "「现在/今天/明天/昨晚」等时间表述以此为准，回答具体时刻时用这个时间。"
    )


async def build_system_prompt(
    db: AsyncSession, session_id: str, query: str | None = None
) -> str:
    """组装系统提示：persona + 规矩 + 记忆 + 生活数据 + 摘要。

    query = 用户最新消息，让记忆检索感知"现在正聊什么"（§12.2-1）。
    """
    today = date.today()
    blocks = [
        await load_persona(db),
        load_rules(),
        await _user_profile_block(db),
        await memory_block(db, query=query, limit=8),
        await _plans_block(db, today),
        await _whispers_block(db),
        await _hers_block(db),
        await _calendar_block(db, today),
        await _diary_block(db, today),
        await _health_block(db, today),
        await _summary_block(db, session_id),
        await _heartbeat_block(db),
        _time_block(),
    ]
    prompt = "\n\n".join(b for b in blocks if b)
    # 角色卡导入残留的 SillyTavern 占位符兜底（{{user}} 用户 / {{char}} 伴侣名）
    prompt = prompt.replace("{{user}}", "他").replace("{{char}}", "小棠")

    budget_chars = get_settings().AI_CONTEXT_TOKEN_BUDGET * 2
    if len(prompt) <= budget_chars:
        return prompt
    # 超预算时按优先级裁掉可选块
    ordered = ["【最近日记】", "【日历】", "【心情】", "【身体】", "【碎碎念】"]
    for marker in ordered:
        idx = prompt.find(marker)
        if idx >= 0 and len(prompt) > budget_chars:
            # 只保留 marker 之前的部分（含 persona/规矩/记忆/计划/悄悄话）
            prompt = prompt[:idx].rstrip()
    return prompt[:budget_chars]
