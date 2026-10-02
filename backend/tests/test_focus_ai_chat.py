"""Real chat/router/database; only external LLM HTTP is synthetic."""

import json
import uuid

import httpx
import pytest
from fastapi import FastAPI

from app.config import get_settings
from app.database import get_db
from app.routers.ai import router
from app.services.focus_ingestion import FocusIngestionModule, OwnerContext
from tests.focus_support import focus_mysql, mysql_sessions, manifest


@pytest.mark.asyncio
@pytest.mark.parametrize("mode,expected", [("success", None), ("unavailable", "MCP_UNAVAILABLE"),
                                          ("unauthenticated", "AUTH_REQUIRED"), ("disabled", "TOOL_NOT_ALLOWED"),
                                          ("owner_spoof", "INVALID_FIELD")])
async def test_chat_whitelist_and_degradation_preserve_plain_reply(focus_mysql, monkeypatch, mode, expected):
    settings = get_settings()
    monkeypatch.setattr(settings, "FOCUS_MCP_ENABLED", mode != "disabled")
    monkeypatch.setattr(settings, "API_SHARED_KEY", "" if mode == "unauthenticated" else "synthetic-focus-key")
    monkeypatch.setattr(settings, "AI_DEEPSEEK_API_KEY", "synthetic-llm-key")
    monkeypatch.setattr(settings, "AI_DEEPSEEK_BASE_URL", "https://synthetic-llm.invalid")
    monkeypatch.setattr(settings, "AI_PROVIDER", "deepseek")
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
        async with sessions() as db:
            status = await FocusIngestionModule(db).put_manifest(OwnerContext(1), manifest(events=0))
        sid = status["serverSessionId"]
        if mode in {"unavailable", "unauthenticated", "disabled", "owner_spoof"}:
            def unavailable_transport(*args, **kwargs):
                if mode != "unavailable":
                    pytest.fail("rejected model input reached subprocess boundary")
                raise OSError("synthetic-private-command-secret")
            monkeypatch.setattr("app.mcp.focus_client.stdio_client", unavailable_transport)

        def llm_reply(request):
            data = json.loads(request.content)
            requests.append(data)
            if len(requests) == 1:
                arguments = {"session_id": sid}
                if mode == "owner_spoof":
                    arguments["ownerId"] = 2
                delta = {"content": "普通回复仍然可见。", "tool_calls": [{"index": 0, "id": "focus-call",
                    "function": {"name": "get_focus_session_summary", "arguments": json.dumps(arguments)}}]}
                finish = "tool_calls"
            else:
                delta, finish = {}, "stop"
            chunk = {"choices": [{"delta": delta, "finish_reason": finish}]}
            return httpx.Response(200, text="data: " + json.dumps(chunk) + "\n\ndata: [DONE]\n\n")

        def external_client(*args, **kwargs):
            return original_client(*args, **kwargs, transport=httpx.MockTransport(llm_reply))
        monkeypatch.setattr(httpx, "AsyncClient", external_client)
        session_id = "e5-" + uuid.uuid4().hex
        # A one-character input has no retrieval grams, so no embedding download.
        async with original_client(transport=httpx.ASGITransport(app=app), base_url="http://synthetic") as client:
            response = await client.post("/api/v1/ai/chat", headers={"X-API-Key": "synthetic-focus-key"},
                                         json={"message": "?", "session_id": session_id})
            assert response.status_code == 200
            assert ('"ok": true' if expected is None else '"ok": false') in response.text
            if expected is not None:
                assert expected in response.text
                assert "专注数据暂不可用" in response.text
            assert "synthetic-private-command-secret" not in response.text
            assert "event: done" in response.text
            assert "event: error" not in response.text
            history = (await client.get("/api/v1/ai/history", params={"session_id": session_id})).json()["data"]
            assert history[-1]["content"] == "普通回复仍然可见。"
        names = [tool["function"]["name"] for tool in requests[0]["tools"]]
        assert ("get_focus_session_summary" in names) == (mode not in {"disabled", "unauthenticated"})
        assert "list_plans" in names
        assert "execute_sql" not in names
        result = json.loads(requests[1]["messages"][-1]["content"])
        if expected is None:
            assert result["summary"]["serverSessionId"] == sid
            assert result["summary"]["behavior"]["totalScore"] == 100.0
        else:
            assert result["errorCode"] == expected
            assert result["summary"] is None
    finally:
        await engine.dispose()
