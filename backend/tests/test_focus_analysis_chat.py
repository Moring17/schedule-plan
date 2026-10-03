"""Selected tag scope through authenticated HTTP, real stdio MCP and MySQL."""
import json
import uuid

import httpx
import pytest

from app.config import get_settings
from app.routers.ai import router as ai_router
from app.routers.plans import router as plans_router
from app.routers.focus import get_focus_owner
from app.services.focus_ingestion import OwnerContext
from tests.focus_support import focus_mysql
from tests.test_focus_plan_outcome import outcome_client
from tests.test_focus_tag_report import sample, ingest, QUERY
from tests.test_focus_api import HEADERS

SCOPE = {"primary_tag_ids": [3], "date_from": QUERY["date_from"], "date_to": QUERY["date_to"]}
REPORT_TOOL = "get_focus_tag_report"


def tool_call(name=REPORT_TOOL, args=None):
    return {"tool_calls": [{"index": 0, "id": "f4-call", "function": {
        "name": name, "arguments": json.dumps(SCOPE if args is None else args)}}]}


@pytest.fixture
async def analysis_chat(outcome_client, monkeypatch):
    client, app, _ = outcome_client
    app.include_router(ai_router)
    app.include_router(plans_router)
    settings = get_settings()
    for name, value in {"FOCUS_MCP_ENABLED": True, "FOCUS_LONGITUDINAL_ENABLED": True,
                        "AI_DEEPSEEK_API_KEY": "synthetic-llm-key", "AI_PROVIDER": "deepseek",
                        "AI_DEEPSEEK_BASE_URL": "https://synthetic-llm.invalid"}.items():
        monkeypatch.setattr(settings, name, value)
    requests, replies = [], []
    original = httpx.AsyncClient

    def llm_reply(request):
        data = json.loads(request.content)
        requests.append(data)
        reply = replies[len(requests) - 1]
        delta = reply(data) if callable(reply) else reply
        finish = "tool_calls" if "tool_calls" in delta else "stop"
        return httpx.Response(200, text="data: " + json.dumps({"choices": [{
            "delta": delta, "finish_reason": finish}]}) + "\n\ndata: [DONE]\n\n")

    monkeypatch.setattr(httpx, "AsyncClient", lambda *a, **kw:
                        original(*a, **kw, transport=httpx.MockTransport(llm_reply)))
    # Each case is an independent synthetic caller, preserving the real rate limiter.
    async with original(transport=httpx.ASGITransport(app=app,
                        client=("f4-" + uuid.uuid4().hex, 12345)), base_url="http://synthetic") as scoped_client:
        yield scoped_client, app, requests, replies


@pytest.mark.asyncio
async def test_selected_tag_chat_reads_the_same_report_and_persists_reply(analysis_chat):
    client, app, requests, replies = analysis_chat
    for day, score in enumerate([20, 40, 60, 80, 100]):
        await ingest(client, sample(day, score))
    # Neither another owner nor an unselected tag/date can enter the MCP report.
    app.dependency_overrides[get_focus_owner] = lambda: OwnerContext(2)
    await ingest(client, sample(0, 1))
    app.dependency_overrides.pop(get_focus_owner)
    await ingest(client, sample(0, 1, tag=4))
    await ingest(client, sample(6, 1))
    rest = (await client.get("/api/v1/focus/tag-report", headers=HEADERS, params=QUERY)).json()["data"]
    replies.append(tool_call())

    def explain(request):
        result = json.loads(request["messages"][-1]["content"])
        assert result["ok"] is True
        report = result["report"]
        assert report["cohortDigest"] == rest["cohortDigest"]
        assert report["tags"] == rest["tags"]
        assert report["scope"] == rest["scope"]
        assert report["tags"][0]["behavior"]["metrics"]["totalScore"]["median"] == 60.0
        return {"content": "五场行为中位数60；观察差异不等于因果，生理数据不可用。"}

    replies.append(explain)
    session = "f4-" + uuid.uuid4().hex
    response = await client.post("/api/v1/ai/chat", headers=HEADERS, json={
        "message": "?", "session_id": session, "focus_analysis_context": SCOPE})
    assert "event: done" in response.text
    assert "event: error" not in response.text
    assert '"ok": true' in response.text
    assert [t["function"]["name"] for t in requests[0]["tools"]] == [REPORT_TOOL]
    history = (await client.get("/api/v1/ai/history", headers=HEADERS,
                                params={"session_id": session})).json()["data"]
    assert history[-1]["content"] == "五场行为中位数60；观察差异不等于因果，生理数据不可用。"


@pytest.mark.asyncio
@pytest.mark.parametrize("args", [
    SCOPE | {"primary_tag_ids": [3, 4]},
    SCOPE | {"primary_tag_ids": [4]},
    SCOPE | {"date_from": "2026-09-29T00:00:00.000Z"},
    SCOPE | {"date_to": "2026-10-07T00:00:00.000Z"},
    SCOPE | {"owner_id": 2}, SCOPE | {"primary_tag_ids": [True]},
])
async def test_model_cannot_change_selected_scope_or_assert_owner(analysis_chat, args):
    client, _, _, replies = analysis_chat
    replies.append(tool_call(args=args))

    def explain(request):
        result = json.loads(request["messages"][-1]["content"])
        assert result["errorCode"] == "INVALID_FIELD"
        assert result["report"] is None
        return {"content": "选定范围不可更改，统计事实未验证。"}

    replies.append(explain)
    response = await client.post("/api/v1/ai/chat", headers=HEADERS, json={
        "message": "?", "session_id": "f4-" + uuid.uuid4().hex, "focus_analysis_context": SCOPE})
    assert "INVALID_FIELD" in response.text
    assert "event: done" in response.text
    assert "event: error" not in response.text


@pytest.mark.asyncio
@pytest.mark.parametrize("tool,args", [
    ("create_plan", {"title": "f4-forbidden-write"}),
    ("create_tag", {"name": "f4-forbidden-write"}),
    ("remember", {"content": "f4-forbidden-write"}),
    ("get_focus_session_summary", {"session_id": 1}),
])
async def test_analysis_hard_rejects_writes_and_other_read_tools(analysis_chat, tool, args):
    client, _, _, replies = analysis_chat
    replies.append(tool_call(tool, args))

    def explain(request):
        result = json.loads(request["messages"][-1]["content"])
        assert result["errorCode"] == "TOOL_NOT_ALLOWED"
        assert result["report"] is None
        return {"content": "只读分析，不执行写入。"}

    replies.append(explain)
    response = await client.post("/api/v1/ai/chat", headers=HEADERS, json={
        "message": "?", "session_id": "f4-" + uuid.uuid4().hex, "focus_analysis_context": SCOPE})
    assert "event: done" in response.text
    assert "未读取" in response.text
    assert "不能修改计划" in response.text
    assert (await client.get("/api/v1/plans", headers=HEADERS,
                             params={"keyword": "f4-forbidden-write"})).json()["data"] == []
    assert (await client.get("/api/v1/ai/memories", headers=HEADERS,
                             params={"query": "f4-forbidden-write"})).json()["data"] == []


@pytest.mark.asyncio
@pytest.mark.parametrize("mode,expected", [
    ("skipped", "未读取"), ("mcp_disabled", "TOOL_NOT_ALLOWED"),
    ("report_disabled", "FEATURE_DISABLED"), ("noauth", "AUTH_REQUIRED"),
    ("timeout", "MCP_TIMEOUT"), ("unavailable", "SERVER_UNAVAILABLE"),
])
async def test_unread_disabled_and_failed_reports_remain_visible(analysis_chat, monkeypatch, mode, expected):
    client, _, requests, replies = analysis_chat
    settings = get_settings()
    if mode == "mcp_disabled":
        monkeypatch.setattr(settings, "FOCUS_MCP_ENABLED", False)
    elif mode == "report_disabled":
        monkeypatch.setattr(settings, "FOCUS_LONGITUDINAL_ENABLED", False)
    elif mode == "noauth":
        monkeypatch.setattr(settings, "API_SHARED_KEY", "")
    elif mode == "timeout":
        monkeypatch.setattr(settings, "FOCUS_MCP_TIMEOUT_SECONDS", 0.1)
    elif mode == "unavailable":
        monkeypatch.setattr(settings, "MYSQL_DATABASE", "f4_unconnected_" + uuid.uuid4().hex)
    if mode in {"timeout", "unavailable"}:
        replies.append(tool_call())

        def explain(request):
            result = json.loads(request["messages"][-1]["content"])
            assert result["errorCode"] == expected
            assert result["report"] is None
            return {"content": "报告暂不可用，仍可继续普通对话。"}

        replies.append(explain)
    else:
        replies.append({"content": "没有读取报告，不推断统计。"})
    session = "f4-" + uuid.uuid4().hex
    response = await client.post("/api/v1/ai/chat", headers=HEADERS, json={
        "message": "?", "session_id": session, "focus_analysis_context": SCOPE})
    assert expected in response.text
    assert "event: done" in response.text
    assert "event: error" not in response.text
    assert "f4_unconnected_" not in response.text
    assert [t["function"]["name"] for t in requests[0].get("tools", [])] == (
        [REPORT_TOOL] if mode in {"skipped", "timeout", "unavailable"} else [])
    history = (await client.get("/api/v1/ai/history", headers=HEADERS,
                                params={"session_id": session})).json()["data"]
    assert history[-1]["role"] == "assistant"


@pytest.mark.asyncio
async def test_accumulating_report_is_success_not_a_retryable_failure(analysis_chat):
    client, _, _, replies = analysis_chat
    scope = SCOPE | {"primary_tag_ids": [41]}
    for day in range(4):
        await ingest(client, sample(day, tag=41))
    replies.append(tool_call(args=scope))

    def explain(request):
        result = json.loads(request["messages"][-1]["content"])
        assert result["ok"] is True and result["retryable"] is False
        assert result["report"]["tags"][0]["availability"]["behavior"] == "ACCUMULATING"
        assert result["report"]["tags"][0]["behavior"]["metrics"] is None
        return {"content": "四场：数据积累中，暂不推断趋势。"}

    replies.append(explain)
    response = await client.post("/api/v1/ai/chat", headers=HEADERS, json={
        "message": "?", "session_id": "f4-" + uuid.uuid4().hex, "focus_analysis_context": scope})
    assert "数据积累中" in response.text
    assert "event: done" in response.text


@pytest.mark.asyncio
@pytest.mark.parametrize("scope", [
    SCOPE | {"primary_tag_ids": ["3"]}, SCOPE | {"primary_tag_ids": [True]},
    SCOPE | {"primary_tag_ids": [0]}, SCOPE | {"primary_tag_ids": [3, 3]},
    SCOPE | {"primary_tag_ids": [1, 2, 3, 4, 5, 6]}, SCOPE | {"owner_id": 1},
    SCOPE | {"behavior_score": 100}, SCOPE | {"date_from": "2026-09-30"},
    SCOPE | {"date_to": SCOPE["date_from"]},
    SCOPE | {"date_to": "2027-10-01T00:00:00.000Z"},
])
async def test_http_rejects_forged_or_unbounded_scope_before_chat(analysis_chat, scope):
    client, _, requests, _ = analysis_chat
    response = await client.post("/api/v1/ai/chat", headers=HEADERS, json={
        "message": "?", "focus_analysis_context": scope})
    assert response.status_code == 422
    assert requests == []


@pytest.mark.asyncio
async def test_http_rejects_two_focus_modes_together(analysis_chat):
    client, _, requests, _ = analysis_chat
    response = await client.post("/api/v1/ai/chat", headers=HEADERS, json={
        "message": "?", "focus_analysis_context": SCOPE, "focus_context": {
            "server_session_id": 1, "client_session_id": str(uuid.uuid4()),
            "client_updated_at": "2026-10-03T00:00:00.000Z"}})
    assert response.status_code == 422
    assert requests == []
