"""Real stdio subprocess integration with a disposable database."""

import asyncio
import json
import uuid

import pytest
from mcp.server import Server
from mcp.client._memory import InMemoryTransport
from mcp.types import CallToolResult, ListToolsResult, TextContent, Tool

from app.config import get_settings

from app.mcp.focus_client import FocusAnalysisClient
from app.services.focus_ingestion import FocusIngestionModule, OwnerContext
from tests.focus_support import focus_mysql, mysql_sessions, manifest


@pytest.mark.asyncio
@pytest.mark.parametrize("invalid", [True, "1", 1.5, 0, -1, 2**63])
async def test_invalid_ids_fail_without_starting_a_process(monkeypatch, invalid):
    def forbidden_transport(*args, **kwargs):
        pytest.fail("invalid input started a subprocess")
    monkeypatch.setattr("app.mcp.focus_client.stdio_client", forbidden_transport)
    result = await FocusAnalysisClient().get_focus_session_summary(OwnerContext(1), invalid)
    assert result.error_code == "INVALID_FIELD"


@pytest.mark.asyncio
@pytest.mark.parametrize("mode,expected", [("malformed", "INVALID_RESPONSE"),
                                          ("oversized", "OUTPUT_TOO_LARGE"), ("timeout", "MCP_TIMEOUT"),
                                          ("nonfinite", "INVALID_RESPONSE"), ("mirror", "INVALID_RESPONSE"),
                                          ("missing_version", "INVALID_RESPONSE")])
async def test_untrusted_peer_failures_are_bounded_and_sanitized(monkeypatch, mode, expected):
    async def reply(ctx, params):
        if mode == "timeout":
            await asyncio.sleep(2)
        data = {"resultVersion": "focus-mcp-result.v1", "ok": False, "summary": None,
                "errorCode": "SESSION_NOT_FOUND", "retryable": False}
        if mode == "malformed":
            data["secretSql"] = "synthetic-secret-do-not-reflect"
        if mode == "oversized":
            data["padding"] = "x" * 70000
        if mode == "nonfinite":
            data["padding"] = float("nan")
        if mode == "missing_version":
            del data["resultVersion"]
        return CallToolResult(content=[TextContent(type="text", text="{}" if mode == "mirror" else json.dumps(data))],
                              structured_content=data, is_error=True)
    peer = Server("synthetic-untrusted-peer", on_call_tool=reply)
    monkeypatch.setattr("app.mcp.focus_client.stdio_client", lambda *a, **kw: InMemoryTransport(peer))
    monkeypatch.setattr(get_settings(), "FOCUS_MCP_TIMEOUT_SECONDS", 0.1, raising=False)
    result = await FocusAnalysisClient().get_focus_session_summary(OwnerContext(1), 1)
    assert result.error_code == expected
    assert result.summary is None
    assert "synthetic-secret" not in result.model_dump_json()


@pytest.mark.asyncio
async def test_stdio_client_transmits_trusted_owner_not_model_identity(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    try:
        async with sessions() as db:
            status = await FocusIngestionModule(db).put_manifest(OwnerContext(1), manifest(events=0))
        sid = status["serverSessionId"]
        client = FocusAnalysisClient()
        own = await client.get_focus_session_summary(OwnerContext(1), sid)
        assert own.ok is True
        assert own.summary.server_session_id == sid
        other = await client.get_focus_session_summary(OwnerContext(2), sid)
        assert other.error_code == "SESSION_NOT_FOUND"
        assert other.summary is None
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_real_stdio_database_failure_is_safe(monkeypatch):
    monkeypatch.setattr(get_settings(), "MYSQL_DATABASE", "e5_unconnected_" + uuid.uuid4().hex)
    result = await FocusAnalysisClient().get_focus_session_summary(OwnerContext(1), 1)
    assert result.error_code == "SERVER_UNAVAILABLE"
    assert result.retryable is True
    assert result.summary is None
    assert "e5_unconnected_" not in result.model_dump_json()


@pytest.mark.asyncio
@pytest.mark.parametrize("mutation", ["session", "sync_identity", "partial"])
async def test_peer_cannot_substitute_session_or_unfinished_summary(focus_mysql, monkeypatch, mutation):
    engine, sessions = mysql_sessions(focus_mysql)
    try:
        async with sessions() as db:
            status = await FocusIngestionModule(db).put_manifest(OwnerContext(1), manifest(events=0))
        sid = status["serverSessionId"]
        original = await FocusAnalysisClient().get_focus_session_summary(OwnerContext(1), sid)
        assert original.ok is True
        data = original.model_dump(mode="json", by_alias=True)
        if mutation == "session":
            data["summary"]["serverSessionId"] = sid + 1
        elif mutation == "sync_identity":
            data["summary"]["sync"]["serverSessionId"] = sid + 1
        else:
            data["summary"]["sync"]["state"] = "PARTIAL"

        async def reply(ctx, params):
            return CallToolResult(content=[TextContent(type="text", text=json.dumps(data))],
                                  structured_content=data, is_error=False)
        async def list_tools(ctx, params):
            return ListToolsResult(tools=[Tool(name="get_focus_session_summary", input_schema={"type": "object"})])
        peer = Server("synthetic-untrusted-peer", on_call_tool=reply, on_list_tools=list_tools)
        monkeypatch.setattr("app.mcp.focus_client.stdio_client", lambda *a, **kw: InMemoryTransport(peer))
        result = await FocusAnalysisClient().get_focus_session_summary(OwnerContext(1), sid)
        assert result.error_code == "INVALID_RESPONSE"
        assert result.summary is None
    finally:
        await engine.dispose()
