"""访问护栏：共享密钥校验与进程内速率限制。

项目定位为「单人 · 仅局域网 · 无账号」，因此这里不引入用户体系，
只提供两道低成本护栏：

1. **共享密钥**（`api_key_middleware`）：给业务端点加一层身份校验，
   避免任意可达进程凭猜测的 URL 直接清库。密钥走 `.env`（`API_SHARED_KEY`）。
   未配置密钥时**保持放行**，以兼容尚未升级密钥的旧客户端；
   显式配置后缺失/错误密钥一律拒绝。启用前后的发布顺序见风险清单 R-02。
   走中间件而非全局 `dependencies`，因为后者**无法按路径豁免**，而健康检查
   与文档页必须保持无鉴权可达。

2. **速率限制**（`RateLimiter`）：对烧额度/可骚扰的端点做每客户端配额，
   默认按来源 IP 计数，进程内滑动窗口，无外部依赖。
"""

from __future__ import annotations

import threading
import time
from collections import deque
from typing import Awaitable, Callable, Deque

from fastapi import Header, HTTPException, Request, Response
from starlette.responses import JSONResponse

from app.config import get_settings

# 无需共享密钥即可访问的路径：健康检查（App 看门狗探测）与文档页。
_EXEMPT_PATHS: frozenset[str] = frozenset({"/health", "/docs", "/openapi.json", "/redoc"})
# 无需密钥的前缀：文档页静态资源
_EXEMPT_PREFIXES: tuple[str, ...] = ("/docs/", "/redoc/")


# ---------------------------------------------------------------------------
# 共享密钥
# ---------------------------------------------------------------------------


async def api_key_middleware(
    request: Request,
    call_next: Callable[[Request], Awaitable[Response]],
) -> Response:
    """校验共享密钥；未配置密钥或命中豁免路径时放行。

    仅在配置了 `API_SHARED_KEY` 时强制校验，便于「先发客户端、再启用后端」的
    渐进发布顺序（见风险清单 R-02）。
    """
    expected = get_settings().API_SHARED_KEY.strip()
    if not expected:
        # 未配置 = 尚未启用鉴权，保持旧行为，避免升级期间 App 全量 401。
        return await call_next(request)

    path = request.url.path
    if path in _EXEMPT_PATHS or path.startswith(_EXEMPT_PREFIXES):
        return await call_next(request)

    # 浏览器对 CORS 预检不携带自定义头，需放行，否则预检失败会掩盖真实错误。
    if request.method == "OPTIONS":
        return await call_next(request)

    if request.headers.get("x-api-key") != expected:
        if path.startswith("/api/v1/focus/"):
            return JSONResponse(
                status_code=401,
                content={"detail": {"errorCode": "AUTH_REQUIRED", "message": "AUTH_REQUIRED",
                                    "retryable": False, "safeContext": {}}},
                headers={"WWW-Authenticate": "X-API-Key"},
            )
        return JSONResponse(
            status_code=401,
            content={"detail": "缺少或错误的 X-API-Key"},
            headers={"WWW-Authenticate": "X-API-Key"},
        )
    return await call_next(request)


# ---------------------------------------------------------------------------
# 速率限制
# ---------------------------------------------------------------------------


class RateLimiter:
    """进程内滑动窗口限流器。

    按 key（默认来源 IP）记录时间戳，超出 `limit` 次/`window_seconds` 即拒绝。
    进程内实现，单 worker 部署下足够；多 worker 需改为共享存储（风险清单 R-06）。
    """

    def __init__(self, limit: int, window_seconds: int) -> None:
        self._limit = limit
        self._window = window_seconds
        self._hits: dict[str, Deque[float]] = {}
        self._lock = threading.Lock()

    def check(self, key: str) -> tuple[bool, int]:
        """返回 (是否允许, 建议的 Retry-After 秒数)。"""
        now = time.monotonic()
        cutoff = now - self._window
        with self._lock:
            bucket = self._hits.setdefault(key, deque())
            while bucket and bucket[0] <= cutoff:
                bucket.popleft()
            if len(bucket) >= self._limit:
                retry_after = max(1, int(bucket[0] + self._window - now) + 1)
                return False, retry_after
            bucket.append(now)
            return True, 0

    def reset(self) -> None:
        """清空计数（测试用）。"""
        with self._lock:
            self._hits.clear()


def _client_key(request: Request) -> str:
    """限流键：优先 X-Forwarded-For 首段，否则对端地址。"""
    forwarded = request.headers.get("x-forwarded-for", "")
    if forwarded:
        first = forwarded.split(",")[0].strip()
        if first:
            return first
    return request.client.host if request.client else "unknown"


def _build_chat_limiter() -> RateLimiter:
    settings = get_settings()
    return RateLimiter(settings.RATE_LIMIT_CHAT_PER_MINUTE, 60)


def _build_push_limiter() -> RateLimiter:
    settings = get_settings()
    return RateLimiter(settings.RATE_LIMIT_PUSH_PER_MINUTE, 60)


_chat_limiter = _build_chat_limiter()
_push_limiter = _build_push_limiter()


def chat_rate_limit(request: Request) -> None:
    """`/chat` 等烧额度端点的限流依赖。"""
    allowed, retry_after = _chat_limiter.check(_client_key(request))
    if not allowed:
        raise HTTPException(
            status_code=429,
            detail="请求过于频繁，请稍后再试",
            headers={"Retry-After": str(retry_after)},
        )


def push_rate_limit(request: Request) -> None:
    """推送类可骚扰端点的限流依赖。"""
    allowed, retry_after = _push_limiter.check(_client_key(request))
    if not allowed:
        raise HTTPException(
            status_code=429,
            detail="推送请求过于频繁，请稍后再试",
            headers={"Retry-After": str(retry_after)},
        )


def reset_limiters() -> None:
    """重置全部限流计数（测试用）。"""
    _chat_limiter.reset()
    _push_limiter.reset()
