"""服务器主动推送：PushProvider 抽象 + ntfy 起步，通知落库对账。

通道矩阵：ntfy（第一版）→ 小米推送 / FCM（后置）。业务代码只依赖
push_notification / redeliver_pending，新增通道只加 Provider 实现。
"""

import logging
from datetime import datetime
from typing import Protocol

import httpx
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import get_settings
from app.models.ai import AiNotification, AiSetting

logger = logging.getLogger(__name__)


class PushProvider(Protocol):
    """推送通道实现约定：send 返回是否送达成功。"""

    async def send(self, title: str, body: str) -> bool: ...


class NtfyProvider:
    """ntfy：HTTP POST 即推送，零注册，Android 官方 App 订阅 topic 即可收到。"""

    def __init__(self, base_url: str, topic: str) -> None:
        self.base_url = base_url.rstrip("/")
        self.topic = topic.strip("/")

    async def send(self, title: str, body: str) -> bool:
        # JSON 发布（而非 Title header）：header 只允许 latin-1，中文标题会炸
        # ascii codec 错误；JSON body 原生支持 Unicode。
        url = self.base_url
        payload = {
            "topic": self.topic,
            "title": title[:200],
            "message": body,
            "priority": 3,  # default
        }
        timeout = httpx.Timeout(15.0, connect=8.0)
        try:
            async with httpx.AsyncClient(timeout=timeout) as client:
                resp = await client.post(url, json=payload)
            return resp.status_code in (200, 201, 202)
        except Exception as exc:  # 推送失败不影响主链路
            logger.warning("ntfy 推送失败: %s", exc)
            return False


def get_push_provider() -> PushProvider | None:
    """按配置返回当前通道；未配置返回 None（只落库，不外发）。"""
    s = get_settings()
    if s.PUSH_PROVIDER == "ntfy" and s.NTFY_TOPIC:
        return NtfyProvider(s.NTFY_BASE_URL, s.NTFY_TOPIC)
    return None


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


async def push_on(db: AsyncSession) -> bool:
    """推送总开关（ai_settings.push_on，默认开）。"""
    return await _get_setting(db, "push_on", "1") != "0"


async def set_push_on(db: AsyncSession, on: bool) -> None:
    await _set_setting(db, "push_on", "1" if on else "0")
    await db.commit()


async def push_notification(
    db: AsyncSession,
    type_: str,
    title: str,
    body: str,
    *,
    force: bool = False,
) -> AiNotification:
    """落库一条通知；开关打开且通道配置好时立即外发，成功后标记 delivered_at。"""
    notification = AiNotification(
        type=type_,
        title=title[:200],
        body=(body or "")[:4000],
    )
    db.add(notification)
    await db.flush()

    if not force and not await push_on(db):
        await db.commit()
        return notification

    provider = get_push_provider()
    if provider is not None and await provider.send(notification.title, notification.body[:2000]):
        notification.delivered_at = datetime.now()
    await db.commit()
    await db.refresh(notification)
    return notification


async def redeliver_pending(db: AsyncSession, limit: int = 5) -> int:
    """把历史未投递的通知补发一次（前台 SSE/对账兜底之外的通道重试）。"""
    if not await push_on(db):
        return 0
    provider = get_push_provider()
    if provider is None:
        return 0
    rows = (
        (
            await db.execute(
                select(AiNotification)
                .where(AiNotification.delivered_at.is_(None))
                .order_by(AiNotification.id.asc())
                .limit(limit)
            )
        )
        .scalars()
        .all()
    )
    sent = 0
    for n in rows:
        try:
            if await provider.send(n.title, n.body[:2000]):
                n.delivered_at = datetime.now()
                sent += 1
        except Exception:
            logger.exception("补发通知 %s 失败", n.id)
    await db.commit()
    return sent
