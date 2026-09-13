"""同一进程内按事件循环和会话隔离 AI 轮次。"""

import asyncio
import threading
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from weakref import WeakKeyDictionary

_LOCKS_BY_LOOP: WeakKeyDictionary[
    asyncio.AbstractEventLoop, dict[str, asyncio.Lock]
] = WeakKeyDictionary()
_REGISTRY_LOCK = threading.Lock()


def _session_lock(session_id: str) -> asyncio.Lock:
    loop = asyncio.get_running_loop()
    with _REGISTRY_LOCK:
        locks = _LOCKS_BY_LOOP.setdefault(loop, {})
        return locks.setdefault(session_id, asyncio.Lock())


@asynccontextmanager
async def session_guard(session_id: str) -> AsyncIterator[None]:
    """让同一事件循环中的同会话 AI 轮次完整串行。"""
    async with _session_lock(session_id):
        yield
