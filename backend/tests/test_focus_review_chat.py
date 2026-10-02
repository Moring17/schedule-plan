"""Selected-session review through HTTP, real MCP and disposable MySQL."""

import json
import uuid

import httpx
import pytest
from fastapi import FastAPI

from app.config import get_settings
from app.database import get_db
from app.routers.ai import router
from app.routers.plans import router as plans_router
from app.services.focus_ingestion import FocusIngestionModule, OwnerContext
from tests.focus_support import focus_mysql, mysql_sessions, manifest


@pytest.mark.asyncio
async def test_review_context_limits_model_to_selected_readonly_session(focus_mysql, monkeypatch):
    settings = get_settings()
    for name, value in {"FOCUS_MCP_ENABLED": True, "API_SHARED_KEY": "synthetic-focus-key",
                        "AI_DEEPSEEK_API_KEY": "synthetic-llm-key", "AI_PROVIDER": "deepseek",
                        "AI_DEEPSEEK_BASE_URL": "https://synthetic-llm.invalid"}.items():
        monkeypatch.setattr(settings, name, value)
    engine, sessions = mysql_sessions(focus_mysql)
    app = FastAPI()
    app.include_router(router)

    async def database():
        async with sessions() as db:
            yield db
    app.dependency_overrides[get_db] = database
    requests = []
    original_client = httpx.AsyncClient
    try:
        value = manifest(events=0)
        async with sessions() as db:
            status = await FocusIngestionModule(db).put_manifest(OwnerContext(1), value)
        sid = status["serverSessionId"]

        def llm_reply(request):
            data = json.loads(request.content)
            requests.append(data)
            if len(requests) == 1:
                delta = {"tool_calls": [{"index": 0, "id": "review-call", "function": {
                    "name": "get_focus_session_summary", "arguments": json.dumps({"session_id": sid})}}]}
                finish = "tool_calls"
            else:
                result = json.loads(data["messages"][-1]["content"])
                assert result["summary"]["behavior"]["totalScore"] == 100.0
                assert result["summary"]["physiology"]["latestRmssdMillis"] is None
                delta = {"content": "行为总分100；本次无传感器数据，不生成HRV或压力结论。"}
                finish = "stop"
            return httpx.Response(200, text="data: " + json.dumps({"choices": [{
                "delta": delta, "finish_reason": finish}]}) + "\n\ndata: [DONE]\n\n")

        monkeypatch.setattr(httpx, "AsyncClient", lambda *a, **kw:
                            original_client(*a, **kw, transport=httpx.MockTransport(llm_reply)))
        session = "e6-" + uuid.uuid4().hex
        async with original_client(transport=httpx.ASGITransport(app=app), base_url="http://synthetic") as client:
            response = await client.post("/api/v1/ai/chat", headers={"X-API-Key": "synthetic-focus-key"},
                json={"message": "?", "session_id": session, "focus_context": {
                    "server_session_id": sid, "client_session_id": value.client_session_id,
                    "client_updated_at": status["clientUpdatedAt"]}})
            assert "event: done" in response.text
            assert "event: error" not in response.text
            history = (await client.get("/api/v1/ai/history", params={"session_id": session})).json()["data"]
            assert history[-1]["content"] == "行为总分100；本次无传感器数据，不生成HRV或压力结论。"
        assert [tool["function"]["name"] for tool in requests[0]["tools"]] == ["get_focus_session_summary"]
        assert f"server_session_id={sid}" in requests[0]["messages"][0]["content"]
    finally:
        await engine.dispose()


@pytest.mark.asyncio
@pytest.mark.parametrize("field, value", [
    ("server_session_id", "901"), ("server_session_id", True),
    ("server_session_id", 0), ("owner_id", 1),
    ("behavior_score", 100), ("client_session_id", "7"),
    ("client_updated_at", "2026-10-02"),
])
async def test_review_http_rejects_forged_facts_owner_and_invalid_identity(focus_mysql, field, value):
    engine, sessions = mysql_sessions(focus_mysql)
    app = FastAPI()
    app.include_router(router)
    async def database():
        async with sessions() as db:
            yield db
    app.dependency_overrides[get_db] = database
    context = {"server_session_id": 901, "client_session_id": "00000000-0000-4000-8000-000000000001",
               "client_updated_at": "2026-10-02T00:00:00.000Z", field: value}
    try:
        async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://synthetic") as client:
            response = await client.post("/api/v1/ai/chat", json={"message": "?", "focus_context": context})
            assert response.status_code == 422
    finally:
        await engine.dispose()


@pytest.mark.asyncio
@pytest.mark.parametrize("mode, expected", [
    ("disabled", "TOOL_NOT_ALLOWED"),
    ("skipped", "未读取"),
    ("noauth", "AUTH_REQUIRED"),
    ("write", "TOOL_NOT_ALLOWED"),
    ("wrong_session", "INVALID_FIELD"),
    ("wrong_revision", "INVALID_RESPONSE"),
    ("wrong_client", "INVALID_RESPONSE"),
    ("other_owner", "SESSION_NOT_FOUND"),
    ("incomplete", "SESSION_NOT_COMPLETE"),
])
async def test_review_unavailable_keeps_chat_and_reports_unverified_facts(focus_mysql, monkeypatch, mode, expected):
    settings = get_settings()
    for name, value in {"FOCUS_MCP_ENABLED": mode != "disabled", "API_SHARED_KEY": "synthetic-focus-key",
                        "AI_DEEPSEEK_API_KEY": "synthetic-llm-key", "AI_PROVIDER": "deepseek",
                        "AI_DEEPSEEK_BASE_URL": "https://synthetic-llm.invalid"}.items():
        monkeypatch.setattr(settings, name, value)
    engine, sessions = mysql_sessions(focus_mysql)
    app = FastAPI()
    app.include_router(router)
    app.include_router(plans_router)
    async def database():
        async with sessions() as db:
            yield db
    app.dependency_overrides[get_db] = database
    original_client = httpx.AsyncClient
    requests = []
    try:
        value = manifest(events=1 if mode == "incomplete" else 0)
        async with sessions() as db:
            status = await FocusIngestionModule(db).put_manifest(OwnerContext(2 if mode == "other_owner" else 1), value)
        context = {"server_session_id": status["serverSessionId"],
                   "client_session_id": value.client_session_id, "client_updated_at": status["clientUpdatedAt"]}
        if mode == "wrong_revision":
            context["client_updated_at"] = "2026-10-02T00:00:00.000Z"
        if mode == "wrong_client":
            context["client_session_id"] = str(uuid.uuid4())
        def llm_reply(request):
            data = json.loads(request.content)
            requests.append(data)
            delta = {"content": "摘要暂不可用，可以继续普通对话。"}
            finish = "stop"
            if mode not in {"disabled", "skipped", "noauth"}:
                if len(requests) == 1:
                    tool = "create_plan" if mode == "write" else "get_focus_session_summary"
                    args = {"title": "e6-forbidden-write"} if mode == "write" else {
                        "session_id": status["serverSessionId"] + (1 if mode == "wrong_session" else 0)}
                    delta = {"tool_calls": [{"index": 0, "id": "bad-review-call", "function": {
                        "name": tool, "arguments": json.dumps(args)}}]}
                    finish = "tool_calls"
                else:
                    result = json.loads(data["messages"][-1]["content"])
                    assert result["ok"] is False
                    assert result["summary"] is None
                    assert result["errorCode"] == expected
            return httpx.Response(200, text="data: " + json.dumps({"choices": [{
                "delta": delta, "finish_reason": finish}]}) + "\n\ndata: [DONE]\n\n")
        monkeypatch.setattr(httpx, "AsyncClient", lambda *a, **kw:
                            original_client(*a, **kw, transport=httpx.MockTransport(llm_reply)))
        async with original_client(transport=httpx.ASGITransport(app=app), base_url="http://synthetic") as client:
            response = await client.post("/api/v1/ai/chat", headers={"X-API-Key": "wrong-key" if mode == "noauth" else "synthetic-focus-key"},
                json={"message": "?", "session_id": "e6-" + uuid.uuid4().hex, "focus_context": context})
            assert "event: done" in response.text
            assert "event: error" not in response.text
            assert "event: tool_result" in response.text
            assert expected in response.text or (mode == "write" and "不能修改计划" in response.text)
            assert "摘要暂不可用，可以继续普通对话。" in response.text
            assert (await client.get("/api/v1/plans", params={"keyword": "e6-forbidden-write"})).json()["data"] == []
    finally:
        await engine.dispose()
