"""AI 伴侣接口冒烟测试（需要本机 MySQL 可用，否则自动跳过）。"""

import pytest
from fastapi.testclient import TestClient

from app.main import app


def _db_available() -> bool:
    try:
        import pymysql

        from app.config import get_settings

        s = get_settings()
        conn = pymysql.connect(
            host=s.MYSQL_HOST,
            port=s.MYSQL_PORT,
            user=s.MYSQL_USER,
            password=s.MYSQL_PASSWORD,
            database=s.MYSQL_DATABASE,
            connect_timeout=3,
        )
        conn.close()
        return True
    except Exception:
        return False


pytestmark = pytest.mark.skipif(
    not _db_available(), reason="MySQL 不可用，跳过 AI 接口冒烟测试"
)


@pytest.fixture()
def client():
    with TestClient(app) as c:
        yield c


def test_memories_crud(client: TestClient) -> None:
    r = client.post("/api/v1/ai/memories", json={"content": "冒烟测试记忆", "importance": 4})
    assert r.status_code == 200
    mid = r.json()["data"]["id"]
    r = client.get("/api/v1/ai/memories")
    assert r.status_code == 200
    assert any(m["id"] == mid for m in r.json()["data"])
    r = client.delete(f"/api/v1/ai/memories/{mid}")
    assert r.status_code == 200


def test_persona_roundtrip(client: TestClient) -> None:
    r = client.get("/api/v1/ai/persona")
    assert r.status_code == 200
    original = r.json()["data"]["content"]
    r = client.put("/api/v1/ai/persona", json={"content": original + "\n# 测试追加"})
    assert r.status_code == 200
    r = client.get("/api/v1/ai/persona")
    assert r.json()["data"]["content"].endswith("# 测试追加")
    client.put("/api/v1/ai/persona", json={"content": original})


def test_user_profile_roundtrip(client: TestClient) -> None:
    r = client.get("/api/v1/ai/user-profile")
    assert r.status_code == 200
    original = r.json()["data"]
    r = client.put(
        "/api/v1/ai/user-profile",
        json={
            "nickname": "测试昵称",
            "relationship": "测试关系",
            "preferences": "喜欢测试",
        },
    )
    assert r.status_code == 200
    r = client.get("/api/v1/ai/user-profile")
    data = r.json()["data"]
    assert data["nickname"] == "测试昵称"
    assert data["relationship"] == "测试关系"
    assert data["preferences"] == "喜欢测试"
    client.put("/api/v1/ai/user-profile", json=original)


def test_push_token_and_provider(client: TestClient) -> None:
    r = client.post(
        "/api/v1/ai/push-token", json={"channel": "ntfy", "token": "smoke-token"}
    )
    assert r.status_code == 200
    r = client.get("/api/v1/ai/provider")
    assert r.status_code == 200
    assert "provider" in r.json()["data"]


def test_chat_returns_sse_error_without_key(client: TestClient) -> None:
    from app.config import get_settings

    if get_settings().AI_API_KEY:
        pytest.skip("已配置 API Key，跳过无 Key 错误路径测试")
    with client.stream("POST", "/api/v1/ai/chat", json={"message": "你好"}) as resp:
        body = resp.read().decode("utf-8")
    assert "event: error" in body


def test_whispers_roundtrip(client: TestClient) -> None:
    r = client.post("/api/v1/ai/whispers", json={"who": "her", "text": "测试悄悄话"})
    assert r.status_code == 200
    r = client.get("/api/v1/ai/whispers")
    target = next(
        (w for w in r.json()["data"] if w["text"] == "测试悄悄话"), None
    )
    assert target is not None
    r = client.delete(f"/api/v1/ai/whispers/{target['id']}")
    assert r.status_code == 200


def test_calendar_roundtrip(client: TestClient) -> None:
    r = client.post(
        "/api/v1/ai/cal/events", json={"date": "2026-08-30", "text": "测试事件"}
    )
    assert r.status_code == 200
    r = client.put(
        "/api/v1/ai/cal/mood", json={"date": "2026-08-30", "mood": "开心"}
    )
    assert r.status_code == 200
    r = client.get("/api/v1/ai/cal", params={"year": 2026, "month": 8})
    data = r.json()["data"]
    event = next(e for e in data["events"] if e["text"] == "测试事件")
    assert data["moods"].get("2026-08-30", {}).get("mood") == "开心"
    r = client.delete(f"/api/v1/ai/cal/events/{event['id']}")
    assert r.status_code == 200


def test_diary_roundtrip(client: TestClient) -> None:
    r = client.post("/api/v1/ai/diary/hers", json={"text": "测试本子"})
    assert r.status_code == 200
    r = client.post("/api/v1/ai/diary/quotes", json={"quote": "测试摘录", "note": "备注"})
    assert r.status_code == 200
    r = client.get("/api/v1/ai/diary", params={"view": "hers"})
    hers = next((h for h in r.json()["data"] if h["text"] == "测试本子"), None)
    assert hers is not None
    r = client.get("/api/v1/ai/diary", params={"view": "quotes"})
    quote = next(
        (q for q in r.json()["data"] if q["quote"] == "测试摘录"), None
    )
    assert quote is not None
    r = client.delete(f"/api/v1/ai/diary/quotes/{quote['id']}")
    assert r.status_code == 200
    r = client.delete(f"/api/v1/ai/diary/hers/{hers['id']}")
    assert r.status_code == 200
    r = client.get("/api/v1/ai/diary", params={"view": "hers"})
    assert all(h["id"] != hers["id"] for h in r.json()["data"])


def test_diary_night_delete(client: TestClient) -> None:
    """夜记无创建接口（由心跳产出），用同步 pymysql 造一条再走删除。"""
    import datetime

    import pymysql

    from app.config import get_settings

    s = get_settings()
    conn = pymysql.connect(
        host=s.MYSQL_HOST,
        port=s.MYSQL_PORT,
        user=s.MYSQL_USER,
        password=s.MYSQL_PASSWORD,
        database=s.MYSQL_DATABASE,
        connect_timeout=3,
    )
    try:
        with conn.cursor() as cur:
            cur.execute(
                "INSERT INTO night_notes (date, time, content) VALUES (%s, %s, %s)",
                (datetime.date.today().isoformat(), "23:59", "测试夜记"),
            )
        conn.commit()
        note_id = cur.lastrowid
    finally:
        conn.close()

    r = client.get("/api/v1/ai/diary", params={"view": "night"})
    assert any(n["id"] == note_id for n in r.json()["data"])
    r = client.delete(f"/api/v1/ai/diary/night/{note_id}")
    assert r.status_code == 200
    r = client.get("/api/v1/ai/diary", params={"view": "night"})
    assert all(n["id"] != note_id for n in r.json()["data"])


def test_history_import_dedup(client: TestClient) -> None:
    """离线直连补录：首次全收，重传去重。"""
    import pymysql

    from app.config import get_settings

    # 测试不幂等防护：清掉上次运行残留的同会话消息（去重会误判为重传）
    s = get_settings()
    conn = pymysql.connect(
        host=s.MYSQL_HOST,
        port=s.MYSQL_PORT,
        user=s.MYSQL_USER,
        password=s.MYSQL_PASSWORD,
        database=s.MYSQL_DATABASE,
        connect_timeout=3,
    )
    try:
        with conn.cursor() as cur:
            cur.execute("DELETE FROM ai_messages WHERE session_id = %s", ("test-import",))
        conn.commit()
    finally:
        conn.close()

    payload = {
        "session_id": "test-import",
        "messages": [
            {"role": "user", "content": "离线测试消息一", "created_at": "2026-08-29T14:00:00"},
            {"role": "assistant", "content": "离线测试回复一"},
        ],
    }
    r = client.post("/api/v1/ai/history/import", json=payload)
    assert r.status_code == 200
    assert r.json()["data"] == {"imported": 2, "received": 2}
    r = client.post("/api/v1/ai/history/import", json=payload)
    assert r.status_code == 200
    assert r.json()["data"]["imported"] == 0
    r = client.get("/api/v1/ai/history", params={"session_id": "test-import"})
    contents = [m["content"] for m in r.json()["data"]]
    assert contents == ["离线测试消息一", "离线测试回复一"]


def test_history_import_dedup_app_utc_z_format(client: TestClient) -> None:
    """App 真实补录格式（Instant.toString()：UTC 带 Z 含毫秒）重传必须去重。

    回归 4.41 精确键的坑：App 发 `2026-08-29T14:00:00.123Z`，落库后 MySQL
    DATETIME 读回 naive `14:00:00`，直接 isoformat 比对（`+00:00` vs 无偏移）
    永不相等 → 同批重传全量重插（实测 imported=2/2）。归一化后必须 imported=0。
    """
    import pymysql

    from app.config import get_settings

    s = get_settings()
    conn = pymysql.connect(
        host=s.MYSQL_HOST,
        port=s.MYSQL_PORT,
        user=s.MYSQL_USER,
        password=s.MYSQL_PASSWORD,
        database=s.MYSQL_DATABASE,
        connect_timeout=3,
    )
    try:
        with conn.cursor() as cur:
            cur.execute("DELETE FROM ai_messages WHERE session_id = %s", ("test-import-tz",))
        conn.commit()
    finally:
        conn.close()

    # 首次：App 真实 payload（UTC Z + 毫秒）
    payload = {
        "session_id": "test-import-tz",
        "messages": [
            {"role": "user", "content": "UTC格式离线消息", "created_at": "2026-08-29T06:00:00.123Z"},
            {"role": "assistant", "content": "UTC格式离线回复", "created_at": "2026-08-29T06:00:05.456Z"},
        ],
    }
    r = client.post("/api/v1/ai/history/import", json=payload)
    assert r.status_code == 200
    assert r.json()["data"] == {"imported": 2, "received": 2}
    # 重传同批（逐字节相同）→ 必须 0 重复
    r = client.post("/api/v1/ai/history/import", json=payload)
    assert r.json()["data"]["imported"] == 0
    # 同一时刻的无时区写法（旧测试风格）也应命中归一化键 → 0 重复。
    # 注意：Z 版本 06:00Z = 本地 14:00（4.43 起落库统一本地墙钟），naive 要用同一本地时刻。
    naive_payload = {
        "session_id": "test-import-tz",
        "messages": [
            {"role": "user", "content": "UTC格式离线消息", "created_at": "2026-08-29T14:00:00"},
            {"role": "assistant", "content": "UTC格式离线回复", "created_at": "2026-08-29T14:00:05"},
        ],
    }
    r = client.post("/api/v1/ai/history/import", json=naive_payload)
    assert r.json()["data"]["imported"] == 0
    r = client.get("/api/v1/ai/history", params={"session_id": "test-import-tz"})
    assert len(r.json()["data"]) == 2


def test_history_import_dedup_window_eviction(client: TestClient) -> None:
    """4.41 双写回归：重传批次被后端新消息挤出旧实现的「尾部 N 条窗口」后仍不重复。"""
    import pymysql

    from app.config import get_settings

    s = get_settings()
    conn = pymysql.connect(
        host=s.MYSQL_HOST,
        port=s.MYSQL_PORT,
        user=s.MYSQL_USER,
        password=s.MYSQL_PASSWORD,
        database=s.MYSQL_DATABASE,
        connect_timeout=3,
    )
    try:
        with conn.cursor() as cur:
            cur.execute("DELETE FROM ai_messages WHERE session_id = %s", ("test-import",))
        conn.commit()
    finally:
        conn.close()

    offline_batch = {
        "session_id": "test-import",
        "messages": [
            {"role": "user", "content": "被挤出的直连消息", "created_at": "2026-08-29T15:00:00"},
            {"role": "assistant", "content": "被挤出的直连回复", "created_at": "2026-08-29T15:00:05"},
        ],
    }
    r = client.post("/api/v1/ai/history/import", json=offline_batch)
    assert r.json()["data"] == {"imported": 2, "received": 2}

    # 中间夹入一批新消息（模拟补录之间发生了在线对话），把直连批次挤出「尾部 2 条」窗口
    newer = {
        "session_id": "test-import",
        "messages": [
            {"role": "user", "content": "后来的在线消息甲", "created_at": "2026-08-29T16:00:00"},
            {"role": "assistant", "content": "后来的在线回复乙", "created_at": "2026-08-29T16:00:05"},
        ],
    }
    client.post("/api/v1/ai/history/import", json=newer)

    # 整段重传原直连批次：4.41 修复前会重插 2 条（窗口装不下），修复后应 0
    r = client.post("/api/v1/ai/history/import", json=offline_batch)
    assert r.json()["data"]["imported"] == 0

    r = client.get("/api/v1/ai/history", params={"session_id": "test-import"})
    contents = [m["content"] for m in r.json()["data"]]
    assert contents.count("被挤出的直连消息") == 1, "重传后不得双写"


def test_history_import_concurrent_requests_are_idempotent(client: TestClient) -> None:
    """Parallel retries for one offline batch must create exactly one copy."""
    from concurrent.futures import ThreadPoolExecutor
    from threading import Barrier
    from uuid import uuid4

    import pymysql

    from app.config import get_settings

    settings = get_settings()
    if settings.MYSQL_DATABASE != "scheduleplan_test":
        pytest.skip("并发补录测试只允许写入 scheduleplan_test")

    session_id = f"test-import-race-{uuid4().hex[:12]}"
    content = f"并发补录合成消息-{uuid4().hex}"
    payload = {
        "session_id": session_id,
        "messages": [
            {
                "role": "user",
                "content": content,
                "created_at": "2099-12-31T10:00:00.123Z",
            }
        ],
    }
    conn = pymysql.connect(
        host=settings.MYSQL_HOST,
        port=settings.MYSQL_PORT,
        user=settings.MYSQL_USER,
        password=settings.MYSQL_PASSWORD,
        database=settings.MYSQL_DATABASE,
        connect_timeout=3,
        autocommit=True,
    )
    try:
        barrier = Barrier(8)

        def import_batch(_: int):
            barrier.wait(timeout=10)
            return client.post("/api/v1/ai/history/import", json=payload)

        with ThreadPoolExecutor(max_workers=8) as pool:
            responses = list(pool.map(import_batch, range(8)))

        assert all(response.status_code == 200 for response in responses)
        imported = [response.json()["data"]["imported"] for response in responses]
        assert sum(imported) == 1

        with conn.cursor() as cur:
            cur.execute(
                "SELECT COUNT(*) FROM ai_messages "
                "WHERE session_id = %s AND role = %s AND content = %s",
                (session_id, "user", content),
            )
            assert cur.fetchone()[0] == 1
    finally:
        with conn.cursor() as cur:
            cur.execute("DELETE FROM ai_messages WHERE session_id = %s", (session_id,))
        conn.close()


def test_heartbeat_status_and_switch(client: TestClient) -> None:
    r = client.get("/api/v1/ai/heartbeat")
    assert r.status_code == 200
    data = r.json()["data"]
    assert "on" in data and "count" in data and "max" in data
    original_on = data["on"]

    try:
        r = client.post("/api/v1/ai/heartbeat", params={"on": False})
        assert r.status_code == 200
        r = client.get("/api/v1/ai/heartbeat")
        assert r.json()["data"]["on"] is False

        r = client.post(
            "/api/v1/ai/heartbeat", params={"on": True, "push_on": False}
        )
        assert r.status_code == 200
        r = client.get("/api/v1/ai/heartbeat")
        data = r.json()["data"]
        assert data["on"] is True
        assert data["push_on"] is False
    finally:
        client.post(
            "/api/v1/ai/heartbeat",
            params={"on": original_on, "push_on": True},
        )


def test_heartbeat_trigger_respects_switch(client: TestClient) -> None:
    """开关关闭时触发心跳应直接拒绝（不调用 LLM）。"""
    r = client.get("/api/v1/ai/heartbeat")
    original_on = r.json()["data"]["on"]
    try:
        client.post("/api/v1/ai/heartbeat", params={"on": False})
        r = client.post("/api/v1/ai/heartbeat/trigger")
        assert r.status_code == 200
        assert r.json()["data"]["ok"] is False
    finally:
        client.post("/api/v1/ai/heartbeat", params={"on": original_on})


def test_heartbeat_status_topic_field(client: TestClient, monkeypatch: pytest.MonkeyPatch) -> None:
    """推送状态显示：ntfy 配置好时吐 topic（App 据此提示订阅），未配置吐空。"""
    from app.config import get_settings
    # get_settings 有 lru_cache：直接改缓存实例属性（setenv 无效）
    s = get_settings()
    monkeypatch.setattr(s, "PUSH_PROVIDER", "ntfy")
    monkeypatch.setattr(s, "NTFY_TOPIC", "test-topic-xyz")
    r = client.get("/api/v1/ai/heartbeat")
    data = r.json()["data"]
    assert data["provider"] == "ntfy"
    assert data["topic_configured"] is True
    assert data["topic"] == "test-topic-xyz"

    monkeypatch.setattr(s, "PUSH_PROVIDER", "none")
    monkeypatch.setattr(s, "NTFY_TOPIC", "")
    r = client.get("/api/v1/ai/heartbeat")
    data = r.json()["data"]
    assert data["topic"] == ""


def test_push_test_delivered_with_fake_provider(
    client: TestClient, monkeypatch: pytest.MonkeyPatch
) -> None:
    """测试推送端点：fake provider 发送成功 → delivered=true，通知落库。"""
    from app.config import get_settings
    from app.services import push as push_svc

    class FakeProvider:
        async def send(self, title: str, body: str) -> bool:
            return True

    # push_notification 内部走 services.push 命名空间的 get_push_provider，patch 这里才生效
    monkeypatch.setattr(push_svc, "get_push_provider", lambda: FakeProvider())
    monkeypatch.setattr(get_settings(), "PUSH_PROVIDER", "ntfy")
    monkeypatch.setattr(get_settings(), "NTFY_TOPIC", "test-topic-xyz")
    r = client.post("/api/v1/ai/push/test")
    data = r.json()["data"]
    assert data["delivered"] is True
    assert data["provider"] == "ntfy" or data["provider"] == "none"  # provider 名来自配置
    # 落库对账：通知列表里能找到这条测试
    r2 = client.get("/api/v1/ai/notifications", params={"limit": 20})
    assert any(n["type"] == "test" for n in r2.json()["data"])


def test_push_test_unconfigured(client: TestClient, monkeypatch: pytest.MonkeyPatch) -> None:
    """通道未配置：测试推送仍落库但 delivered=false，provider=none，topic 空。"""
    from app.config import get_settings

    monkeypatch.setattr(get_settings(), "PUSH_PROVIDER", "none")
    monkeypatch.setattr(get_settings(), "NTFY_TOPIC", "")
    r = client.post("/api/v1/ai/push/test")
    data = r.json()["data"]
    assert data["delivered"] is False
    assert data["provider"] == "none"
    assert data["topic"] == ""
