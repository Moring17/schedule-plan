"""访问护栏测试：共享密钥校验、CORS 收敛与速率限制（风险清单 R-01/R-02/R-04）。

这些用例只覆盖护栏本身的行为，不触碰数据库与外部服务。
"""

import pytest
from fastapi import HTTPException
from fastapi.testclient import TestClient

from app import security
from app.config import get_settings
from app.main import app

client = TestClient(app)


@pytest.fixture(autouse=True)
def _reset_limiters():
    """每个用例前重置限流计数，避免相互干扰。"""
    security.reset_limiters()
    yield
    security.reset_limiters()


@pytest.fixture
def with_key(monkeypatch):
    """临时启用共享密钥。"""
    settings = get_settings()
    monkeypatch.setattr(settings, "API_SHARED_KEY", "test-secret")
    return "test-secret"


# --- 共享密钥：未配置时放行 -------------------------------------------------


def test_unconfigured_key_allows_requests(monkeypatch) -> None:
    """未配置密钥 = 尚未启用鉴权，保持旧行为（避免升级期 App 全量 401）。"""
    monkeypatch.setattr(get_settings(), "API_SHARED_KEY", "")
    assert client.get("/api/v1/plans").status_code != 401


def test_health_never_requires_key(with_key) -> None:
    """健康检查不挂密钥护栏——看门狗需在密钥缺失时仍能探测服务存活。"""
    assert client.get("/health").status_code == 200


# --- 共享密钥：配置后强制校验 -----------------------------------------------


def test_missing_key_is_rejected(with_key) -> None:
    resp = client.get("/api/v1/plans")
    assert resp.status_code == 401
    assert "X-API-Key" in resp.json()["detail"]


def test_wrong_key_is_rejected(with_key) -> None:
    resp = client.get("/api/v1/plans", headers={"X-API-Key": "wrong"})
    assert resp.status_code == 401


def test_correct_key_passes_guard(with_key) -> None:
    """密钥正确时应越过护栏进入业务层。

    不断言业务成功（用例环境无数据库）；关键是被拒状态不出现。
    """
    resp = client.get("/api/v1/plans", headers={"X-API-Key": with_key})
    assert resp.status_code != 401


def test_preflight_options_bypasses_key(with_key) -> None:
    """CORS 预检不携带自定义头，必须放行，否则真实错误会被预检失败掩盖。"""
    resp = client.options(
        "/api/v1/plans",
        headers={"Origin": "http://example.local", "Access-Control-Request-Method": "GET"},
    )
    assert resp.status_code != 401


def test_restore_endpoint_protected_by_key(with_key) -> None:
    """R-01：恢复端点即使密钥正确，也必须仍然要求 confirm=REPLACE。"""
    resp = client.post(
        "/api/v1/ai/backups/restore",
        params={"filename": "x.json", "confirm": "wrong"},
        headers={"X-API-Key": with_key},
    )
    # 密钥通过后，落到原有的 confirm 校验（400），而非 401
    assert resp.status_code == 400


def test_restore_endpoint_rejected_without_key(with_key) -> None:
    """R-01：无密钥时恢复端点应在进入业务逻辑前就被拒绝。"""
    resp = client.post(
        "/api/v1/ai/backups/restore",
        params={"filename": "x.json", "confirm": "REPLACE"},
    )
    assert resp.status_code == 401


# --- 速率限制 ---------------------------------------------------------------


def test_chat_rate_limit_blocks_after_threshold(monkeypatch) -> None:
    """R-04：/chat 超过配额后返回 429 并带 Retry-After。

    直接调用依赖函数，避免触发真实 LLM 与数据库调用。
    """
    limiter = security.RateLimiter(2, 60)
    monkeypatch.setattr(security, "_chat_limiter", limiter)

    def fake_request(ip: str = "1.2.3.4"):
        class _Client:
            host = ip

        class _Req:
            headers: dict[str, str] = {}
            client = _Client()

        return _Req()

    security.chat_rate_limit(fake_request())
    security.chat_rate_limit(fake_request())
    with pytest.raises(HTTPException) as exc:
        security.chat_rate_limit(fake_request())
    assert exc.value.status_code == 429
    assert exc.value.headers.get("Retry-After")


def test_push_rate_limit_shares_guard_behavior(monkeypatch) -> None:
    """R-04：推送端点使用同一限流机制，避免对手机持续轰炸。"""
    limiter = security.RateLimiter(1, 60)
    monkeypatch.setattr(security, "_push_limiter", limiter)

    class _Client:
        host = "5.6.7.8"

    class _Req:
        headers: dict[str, str] = {}
        client = _Client()

    security.push_rate_limit(_Req())
    with pytest.raises(HTTPException) as exc:
        security.push_rate_limit(_Req())
    assert exc.value.status_code == 429


def test_limiter_window_expiry_allows_new_requests() -> None:
    """窗口过期后应重新放行。"""
    limiter = security.RateLimiter(1, 0)  # 0 秒窗口 = 立即过期
    assert limiter.check("ip")[0] is True
    assert limiter.check("ip")[0] is True


def test_limiter_separates_clients() -> None:
    """不同客户端互不影响配额。"""
    limiter = security.RateLimiter(1, 60)
    assert limiter.check("a")[0] is True
    assert limiter.check("a")[0] is False
    assert limiter.check("b")[0] is True


# --- CORS 收敛 ---------------------------------------------------------------


def test_cors_origins_default_is_wildcard(monkeypatch) -> None:
    monkeypatch.setattr(get_settings(), "CORS_ALLOW_ORIGINS", "")
    from app.main import _cors_origins

    assert _cors_origins() == ["*"]


def test_cors_origins_parses_explicit_whitelist(monkeypatch) -> None:
    """R-02：配置后收敛为显式白名单。"""
    monkeypatch.setattr(
        get_settings(), "CORS_ALLOW_ORIGINS", "http://a.local, http://b.local"
    )
    from app.main import _cors_origins

    assert _cors_origins() == ["http://a.local", "http://b.local"]
