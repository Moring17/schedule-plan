"""AI 记忆库备份与恢复：MySQL（主存储）→ TF 卡/任意目录（冷备份）。

设计边界（2026-08-30 与用户确认）：
- 主存储永远是 PC 上的 MySQL；TF 卡只做定期冷备份（TF 卡可靠性不适合当主存储）；
- 备份为可读 JSON（每表一节数组），人可直接打开核对——"她记错了"时先对照；
- 恢复三层用法：人工对照按条删改（常态）→ 单份快照整库回滚（确认记忆被写坏）→
  恢复前自动再做一份快照，双保险防误回滚；
- 目录不可写/未配置时静默跳过并记日志，绝不影响聊天主链路。
"""

import json
import asyncio
import logging
from datetime import date, datetime
from pathlib import Path

from sqlalchemy import delete, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import get_settings
from app.models.ai import (
    AiMessage,
    AiNotification,
    AiPersona,
    AiSetting,
    CalEvent,
    CalMood,
    ConversationSummary,
    DiaryQuote,
    HerDiaryEntry,
    MemoryItem,
    NightNote,
    PushToken,
    StoryEntry,
    UserProfile,
    Whisper,
)

logger = logging.getLogger(__name__)

# AI 伴侣域全表（plans/tags 等业务数据不在此列——读档只动"她的记忆"）
BACKUP_TABLES: list[type] = [
    AiSetting,
    AiPersona,
    UserProfile,
    Whisper,
    CalEvent,
    CalMood,
    StoryEntry,
    NightNote,
    HerDiaryEntry,
    DiaryQuote,
    AiMessage,
    MemoryItem,
    ConversationSummary,
    AiNotification,
    PushToken,
]

_PREFIX = "ai_backup_"
_RESTORE_LOCK = asyncio.Lock()


def backup_dir() -> Path | None:
    """配置了 AI_BACKUP_DIR 且可创建时返回目录，否则 None。"""
    raw = (get_settings().AI_BACKUP_DIR or "").strip()
    if not raw:
        return None
    path = Path(raw)
    try:
        path.mkdir(parents=True, exist_ok=True)
    except OSError:
        return None
    return path


def _row_to_dict(obj) -> dict:
    out = {}
    for col in obj.__table__.columns:
        value = getattr(obj, col.name)
        # datetime 先判（它是 date 的子类）
        if isinstance(value, (datetime, date)):
            out[col.name] = value.isoformat()
        else:
            out[col.name] = value
    return out


def _dict_to_row(model, data: dict) -> dict:
    out = {}
    for col in model.__table__.columns:
        if col.name not in data or data[col.name] is None:
            out[col.name] = None
            continue
        value = data[col.name]
        py_type = col.type.python_type
        if py_type is datetime and isinstance(value, str):
            value = datetime.fromisoformat(value)
        elif py_type is date and isinstance(value, str):
            value = datetime.fromisoformat(value).date()
        out[col.name] = value
    return out


async def create_backup(db: AsyncSession, *, tag: str = "") -> dict:
    """全量快照 AI 域 15 张表 → 单份 JSON 写入备份目录；返回摘要。"""
    target = backup_dir()
    if target is None:
        return {"ok": False, "reason": "AI_BACKUP_DIR 未配置或目录不可创建"}

    payload: dict = {"version": 1, "created_at": datetime.now().isoformat(), "tables": {}}
    total_rows = 0
    for model in BACKUP_TABLES:
        rows = (await db.execute(select(model))).scalars().all()
        payload["tables"][model.__tablename__] = [_row_to_dict(r) for r in rows]
        total_rows += len(rows)

    stamp = datetime.now().strftime("%Y%m%d_%H%M%S")
    suffix = f"_{tag}" if tag else ""
    name = f"{_PREFIX}{stamp}{suffix}.json"
    final_path = target / name
    tmp_path = target / (name + ".tmp")
    tmp_path.write_text(json.dumps(payload, ensure_ascii=False, indent=1), encoding="utf-8")
    tmp_path.replace(final_path)  # 原子改名，杜绝半文件快照

    _rotate(target)
    size_kb = final_path.stat().st_size // 1024
    logger.info("记忆库备份完成：%s（%s 表 %s 行 %sKB）", name, len(payload["tables"]), total_rows, size_kb)
    return {"ok": True, "file": name, "rows": total_rows, "kb": size_kb, "dir": str(target)}


def _rotate(target: Path, keep: int | None = None) -> int:
    """按时间戳轮转，保留最近 keep 份。返回删除数。"""
    keep = keep if keep is not None else get_settings().AI_BACKUP_KEEP
    files = sorted(target.glob(f"{_PREFIX}*.json"))
    removed = 0
    for old in files[:-keep] if keep > 0 else files:
        try:
            old.unlink()
            removed += 1
        except OSError:
            pass
    return removed


def list_backups() -> list[dict]:
    """备份目录内快照列表（新→旧）。"""
    target = backup_dir()
    if target is None:
        return []
    out = []
    for f in sorted(target.glob(f"{_PREFIX}*.json"), reverse=True):
        out.append(
            {
                "file": f.name,
                "kb": max(1, f.stat().st_size // 1024),
                "modified": datetime.fromtimestamp(f.stat().st_mtime).isoformat(timespec="seconds"),
            }
        )
    return out


def last_backup_at() -> datetime | None:
    files = list_backups()
    if not files:
        return None
    return datetime.fromisoformat(files[0]["modified"])


async def backup_if_due(db: AsyncSession) -> dict:
    """距上次成功备份超过 AI_BACKUP_HOURS 才备份（调度 tick 与启动时用）。"""
    if backup_dir() is None:
        return {"ok": False, "reason": "未配置备份目录"}
    last = last_backup_at()
    if last is not None:
        hours = (datetime.now() - last).total_seconds() / 3600
        if hours < get_settings().AI_BACKUP_HOURS:
            return {"ok": False, "reason": f"上次备份距今 {hours:.1f}h，未到期"}
    return await create_backup(db)


async def restore_backup(db: AsyncSession, filename: str) -> dict:
    """在单个后端进程内串行执行破坏性恢复。"""
    async with _RESTORE_LOCK:
        return await _restore_backup_locked(db, filename)


async def _restore_backup_locked(db: AsyncSession, filename: str) -> dict:
    """用指定快照整库回滚 AI 域（replace 语义）；恢复前自动先做一份 pre_restore 快照。"""
    target = backup_dir()
    if target is None:
        return {"ok": False, "reason": "AI_BACKUP_DIR 未配置"}
    path = (target / Path(filename).name).resolve()
    if path.parent != target.resolve() or not path.is_file():
        return {"ok": False, "reason": f"快照不存在：{filename}"}

    try:
        payload = json.loads(path.read_text(encoding="utf-8"))
        by_name = {m.__tablename__: m for m in BACKUP_TABLES}
        if not isinstance(payload, dict) or payload.get("version") != 1:
            raise ValueError("快照版本无效")
        tables = payload.get("tables")
        if not isinstance(tables, dict) or set(tables) != set(by_name):
            raise ValueError("快照表集合不完整或含未知表")
        if any(not isinstance(rows, list) for rows in tables.values()):
            raise ValueError("快照表内容必须是数组")
        for model in BACKUP_TABLES:
            columns = {column.name: column for column in model.__table__.columns}
            required = {
                column.name
                for column in columns.values()
                if not column.nullable
                and column.default is None
                and column.server_default is None
                and not (column.primary_key and column.autoincrement)
            }
            for row in tables[model.__tablename__]:
                if not isinstance(row, dict) or set(row) - set(columns):
                    raise ValueError("快照行包含未知字段或类型错误")
                if any(row.get(name) is None for name in required):
                    raise ValueError("快照行缺少必填字段")
                _dict_to_row(model, row)
    except (OSError, ValueError, TypeError):
        return {"ok": False, "reason": "快照格式无效或不完整，原数据未修改"}

    pre = await create_backup(db, tag="pre_restore")
    if not pre.get("ok"):
        return {"ok": False, "reason": "恢复前快照失败，已中止回滚（双保险）"}

    counts: dict[str, int] = {}
    try:
        for model in reversed(BACKUP_TABLES):
            await db.execute(delete(model))
        for model in BACKUP_TABLES:
            rows = payload["tables"].get(model.__tablename__) or []
            for data in rows:
                db.add(model(**_dict_to_row(model, data)))
            counts[model.__tablename__] = len(rows)
        await db.commit()
    except Exception as exc:
        await db.rollback()
        logger.exception("恢复失败")
        return {"ok": False, "reason": "恢复失败，原数据已回滚；pre_restore 快照可供核对"}

    logger.info("记忆库已回滚到 %s（pre_restore 快照：%s）", filename, pre.get("file"))
    return {"ok": True, "restored_from": path.name, "counts": counts, "pre_restore": pre.get("file")}
