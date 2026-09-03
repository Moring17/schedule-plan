"""记忆检索感知 + 备份/读档测试（需本机 MySQL，不可用自动跳过）。"""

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
    not _db_available(), reason="MySQL 不可用，跳过记忆库测试"
)


@pytest.fixture()
def client():
    with TestClient(app) as c:
        yield c


# ---------- 纯函数：query 信号提取 ----------


def test_query_grams_chinese() -> None:
    from app.ai.memory import _query_grams

    grams = _query_grams("下周三记得陪我去复诊")
    assert "复诊" in grams
    assert "下周" in grams


def test_query_grams_latin_and_limit() -> None:
    from app.ai.memory import _query_grams

    grams = _query_grams("check the GPU driver", max_grams=5)
    assert any("gpu" in g for g in grams)
    assert len(grams) <= 5
    assert _query_grams("") == []


def test_query_relevance_scoring() -> None:
    from app.ai.memory import _query_grams, _relevance

    grams = _query_grams("复诊的事")
    assert _relevance("他下周三要去医院复诊", None, grams) > 0
    assert _relevance("完全无关的内容", None, grams) == 0


# ---------- 检索感知当前消息 ----------


def test_retrieve_memories_query_aware(client: TestClient) -> None:
    """检索感知当前消息：用独立 engine 直连（避免与 TestClient 循环冲突），自造自清理。"""
    import asyncio

    from sqlalchemy.ext.asyncio import AsyncSession, create_async_engine, async_sessionmaker

    from app.ai.memory import remember, retrieve_memories
    from app.config import get_settings

    s = get_settings()

    async def _scenario() -> None:
        engine = create_async_engine(s.database_url)
        factory = async_sessionmaker(engine, expire_on_commit=False)
        try:
            async with factory() as db:
                m1, _ = await remember(db, "用户对芒果过敏，点奶茶要避开", importance=5, tags="饮食,过敏", source="test")
                m2, _ = await remember(db, "考研复试定在三月，主攻操作系统", importance=4, tags="考研", source="test")
                try:
                    top = (await retrieve_memories(db, query="芒果奶茶能喝吗", limit=2))[0]
                    assert top.id == m1.id, "检索应感知当前消息（芒果 → 过敏记忆优先）"
                    top2 = (await retrieve_memories(db, query="复试准备得怎么样了", limit=2))[0]
                    assert top2.id == m2.id, "检索应感知当前消息（复试 → 考研记忆优先）"
                finally:
                    await db.delete(m1)
                    await db.delete(m2)
                    await db.commit()
        finally:
            await engine.dispose()

    asyncio.run(_scenario())


# ---------- 备份 / 读档 ----------


def test_backup_and_restore_roundtrip(client: TestClient) -> None:
    from app.config import get_settings

    if not get_settings().AI_BACKUP_DIR.strip():
        pytest.skip("AI_BACKUP_DIR 未配置，跳过备份测试")

    # 造一条测试记忆 → 备份 → 删掉 → 读档 → 应该回来
    r = client.post(
        "/api/v1/ai/memories",
        json={"content": "备份读档链路测试行", "importance": 3},
    )
    assert r.status_code == 200
    mid = r.json()["data"]["id"]

    rb = client.post("/api/v1/ai/backups/run")
    assert rb.status_code == 200
    assert rb.json()["data"]["ok"] is True
    backup_file = rb.json()["data"]["file"]

    rl = client.get("/api/v1/ai/backups")
    assert rl.status_code == 200
    assert any(b["file"] == backup_file for b in rl.json()["data"])

    assert client.delete(f"/api/v1/ai/memories/{mid}").status_code == 200

    rr = client.post(
        "/api/v1/ai/backups/restore", params={"filename": backup_file, "confirm": "REPLACE"}
    )
    assert rr.status_code == 200
    assert rr.json()["data"]["ok"] is True
    assert rr.json()["data"]["pre_restore"], "恢复前应留 pre_restore 快照"

    rm = client.get("/api/v1/ai/memories", params={"limit": 200})
    contents = [m["content"] for m in rm.json()["data"]]
    assert "备份读档链路测试行" in contents, "读档后测试记忆应恢复"

    # 清理：读档带回的测试行删掉；pre_restore 快照留作现场证据
    rows = [m for m in rm.json()["data"] if m["content"] == "备份读档链路测试行"]
    for m in rows:
        client.delete(f"/api/v1/ai/memories/{m['id']}")

    rr2 = client.post("/api/v1/ai/backups/restore", params={"filename": "不存在.json", "confirm": "REPLACE"})
    assert rr2.json()["data"]["ok"] is False
    rr3 = client.post("/api/v1/ai/backups/restore", params={"filename": backup_file, "confirm": "NO"})
    assert rr3.status_code == 400


# ---------- 记忆库第二批：摘要触发 / 向量工具 / 写入门控 ----------


def test_summary_pick_rows() -> None:
    from app.ai.summary import pick_rows_to_summarize

    # 25 条消息，窗口 15：窗口外 10 条全部待摘要
    ids = list(range(1, 26))
    assert pick_rows_to_summarize(ids, 0) == list(range(1, 11))
    # 已摘要到 5：只剩 6..10
    assert pick_rows_to_summarize(ids, 5) == list(range(6, 11))
    # 消息不足窗口：不摘要
    assert pick_rows_to_summarize(list(range(1, 16)), 0) == []


def test_embedding_cosine_and_pack() -> None:
    from app.ai.embedding import cosine, pack, unpack

    a = [1.0, 0.0, 0.0]
    assert abs(cosine(a, a) - 1.0) < 1e-9
    assert cosine(a, [0.0, 1.0, 0.0]) == 0.0
    assert cosine([], a) == 0.0
    v = pack(a)
    assert unpack(v) == [1.0, 0.0, 0.0]
    assert unpack(None) is None
    assert unpack("not json") is None


def test_remember_exact_dedup(client: TestClient) -> None:
    """同 content 重复写入 → 返回同一条（importance 取 max）。"""
    import asyncio

    from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine

    from app.ai.memory import remember
    from app.config import get_settings

    s = get_settings()

    async def _scenario() -> None:
        engine = create_async_engine(s.database_url)
        factory = async_sessionmaker(engine, expire_on_commit=False)
        try:
            async with factory() as db:
                content = "去重门控测试：用户对花生过敏"
                m1, c1 = await remember(db, content, importance=3, source="test")
                m2, c2 = await remember(db, content, importance=5, source="test")
                try:
                    assert c1 is True and c2 is False, "第二次写入应判定为已存在"
                    assert m2.id == m1.id
                    assert m2.importance == 5, "importance 应取 max"
                finally:
                    await db.delete(m1)
                    await db.commit()
        finally:
            await engine.dispose()

    asyncio.run(_scenario())


def test_memory_lifecycle_controls_recall(client: TestClient) -> None:
    """待审或关闭「参与召回」的记忆可见但绝不进入上下文检索。"""
    import asyncio

    from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine

    from app.ai.memory import retrieve_memories
    from app.config import get_settings

    content = "生命周期回归测试：这条记忆不应被召回"
    created = client.post(
        "/api/v1/ai/memories",
        json={
            "content": content,
            "layer": "L3",
            "status": "pending",
            "injection_enabled": True,
            "source_message_ids": [1, 2],
        },
    )
    assert created.status_code == 200
    memory_id = created.json()["data"]["id"]
    try:
        row = next(
            item for item in client.get("/api/v1/ai/memories", params={"limit": 200}).json()["data"]
            if item["id"] == memory_id
        )
        assert row["layer"] == "L3"
        assert row["status"] == "pending"
        assert row["source_message_ids"] == [1, 2]

        async def recalled_ids() -> list[int]:
            engine = create_async_engine(get_settings().database_url)
            factory = async_sessionmaker(engine, expire_on_commit=False)
            try:
                async with factory() as db:
                    return [m.id for m in await retrieve_memories(db, query="生命周期回归测试", limit=20)]
            finally:
                await engine.dispose()

        assert memory_id not in asyncio.run(recalled_ids())
        changed = client.put(
            f"/api/v1/ai/memories/{memory_id}",
            json={"status": "approved", "injection_enabled": False},
        )
        assert changed.status_code == 200
        assert memory_id not in asyncio.run(recalled_ids())
    finally:
        client.delete(f"/api/v1/ai/memories/{memory_id}")


def test_remember_semantic_dedup() -> None:
    """语义查重（需 embedding 模型可用，否则跳过）。"""
    import asyncio

    from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine

    from app.ai import embedding as emb
    from app.ai.memory import remember
    from app.config import get_settings

    if not emb.available():
        pytest.skip("embedding 模型不可用，跳过语义查重测试")

    s = get_settings()

    async def _scenario() -> None:
        engine = create_async_engine(s.database_url)
        factory = async_sessionmaker(engine, expire_on_commit=False)
        try:
            async with factory() as db:
                m1, _ = await remember(db, "用户养了一只叫小落的猫", importance=4, source="test")
                m2, created = await remember(db, "用户的猫叫小落", importance=4, source="test")
                try:
                    assert created is False, "语义高度相似应判定同一件事"
                    assert m2.id == m1.id
                finally:
                    await db.delete(m1)
                    await db.commit()
        finally:
            await engine.dispose()

    asyncio.run(_scenario())


def test_remember_semantic_dedup_numeric_guard() -> None:
    """日期数字不同的事实不得被语义去重合并（4.41 陷阱：cos 0.98 的改期事实）。"""
    import asyncio

    from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine

    from app.ai import embedding as emb
    from app.ai.memory import remember
    from app.config import get_settings

    if not emb.available():
        pytest.skip("embedding 模型不可用，跳过语义查重测试")

    s = get_settings()

    async def _scenario() -> None:
        engine = create_async_engine(s.database_url)
        factory = async_sessionmaker(engine, expire_on_commit=False)
        try:
            async with factory() as db:
                d1, _ = await remember(db, "用户 3 月 15 日要去医院复诊", importance=4, source="test")
                d2, created = await remember(db, "用户 4 月 15 日要去医院复诊", importance=4, source="test")
                try:
                    assert created is True, "日期数字不同的事实不得被合并"
                    assert d2.id != d1.id
                finally:
                    await db.delete(d1)
                    await db.delete(d2)
                    await db.commit()
        finally:
            await engine.dispose()

    asyncio.run(_scenario())
