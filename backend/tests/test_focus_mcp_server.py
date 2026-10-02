"""Protocol tests through the official SDK, never private tool handlers."""

from datetime import datetime, timedelta, timezone

import pytest
from mcp import Client

from app.mcp.focus_server import create_focus_server
from app.services.focus_ingestion import OwnerContext
from app.services.focus_ingestion import FocusIngestionModule
from tests.focus_support import focus_mysql, mysql_sessions, manifest, chunk
from app.schemas.focus import timestamp_text


@pytest.mark.asyncio
async def test_only_readonly_summary_tool_is_advertised_with_frozen_schema():
    async with Client(create_focus_server(OwnerContext(1))) as client:
        tools = (await client.list_tools()).tools
        assert [tool.name for tool in tools] == ["get_focus_session_summary"]
        assert tools[0].input_schema == {
            "type": "object", "properties": {"session_id": {"type": "integer", "minimum": 1, "maximum": 2**63 - 1}},
            "required": ["session_id"], "additionalProperties": False,
        }
        assert tools[0].annotations.read_only_hint is True
        assert tools[0].annotations.destructive_hint is False
        assert client.server_info.name == "focus-analysis"
        assert set(tools[0].output_schema["required"]) == {"resultVersion", "ok", "summary", "errorCode", "retryable"}
        assert tools[0].output_schema["properties"]["resultVersion"]["const"] == "focus-mcp-result.v1"


@pytest.mark.asyncio
async def test_tool_returns_saved_summary_and_hides_other_owners(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    try:
        async with sessions() as db:
            status = await FocusIngestionModule(db).put_manifest(OwnerContext(1), manifest(events=0))
        sid = status["serverSessionId"]
        async with Client(create_focus_server(OwnerContext(1), sessions=sessions)) as client:
            result = await client.call_tool("get_focus_session_summary", {"session_id": sid})
            assert result.is_error is False
            assert result.structured_content["summary"]["serverSessionId"] == sid
            assert result.structured_content["summary"]["behavior"]["totalScore"] == 100.0
            assert "rrRaw1024" not in result.content[0].text
        async with Client(create_focus_server(OwnerContext(2), sessions=sessions)) as client:
            result = await client.call_tool("get_focus_session_summary", {"session_id": sid})
            assert result.is_error is True
            assert result.structured_content["errorCode"] == "SESSION_NOT_FOUND"
            assert result.structured_content["summary"] is None
    finally:
        await engine.dispose()


@pytest.mark.asyncio
@pytest.mark.parametrize("name,args,expected", [
    ("execute_sql", {"sql": "select *"}, "TOOL_NOT_ALLOWED"),
    ("get_focus_session_summary", {"session_id": True}, "INVALID_FIELD"),
    ("get_focus_session_summary", {"session_id": "1"}, "INVALID_FIELD"),
    ("get_focus_session_summary", {"session_id": 1, "ownerId": 2}, "INVALID_FIELD"),
    ("get_focus_session_summary", {}, "INVALID_FIELD"),
])
async def test_protocol_rejects_nonwhitelist_tools_and_model_identity(name, args, expected):
    async with Client(create_focus_server(OwnerContext(1))) as client:
        result = await client.call_tool(name, args)
        assert result.is_error is True
        assert result.structured_content["errorCode"] == expected
        assert result.structured_content["summary"] is None


@pytest.mark.asyncio
async def test_incomplete_session_returns_retryable_facts_unavailable(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    try:
        async with sessions() as db:
            status = await FocusIngestionModule(db).put_manifest(OwnerContext(1), manifest(events=1))
        async with Client(create_focus_server(OwnerContext(1), sessions=sessions)) as client:
            result = await client.call_tool("get_focus_session_summary", {"session_id": status["serverSessionId"]})
            assert result.structured_content["errorCode"] == "SESSION_NOT_COMPLETE"
            assert result.structured_content["retryable"] is True
            assert result.structured_content["summary"] is None
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_large_saved_summary_is_rejected_not_truncated(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    try:
        value = manifest(events=0, localSuggestions=400)
        start = datetime(2026, 9, 30, 2, tzinfo=timezone.utc)
        records = []
        for index in range(400):
            stamp = timestamp_text(start + timedelta(seconds=index + 1))
            records.append({"windowEndedAt": stamp, "durationMinutes": 5, "generatedAt": stamp,
                            "status": "PENDING", "respondedAt": None, "source": "LOCAL_ALGORITHM"})
        async with sessions() as db:
            ingestion = FocusIngestionModule(db)
            await ingestion.put_manifest(OwnerContext(1), value)
            await ingestion.put_chunk(OwnerContext(1), chunk(value, "LOCAL_SUGGESTIONS", records[:250], 0, 2))
            status = await ingestion.put_chunk(OwnerContext(1), chunk(value, "LOCAL_SUGGESTIONS", records[250:], 1, 2))
        async with Client(create_focus_server(OwnerContext(1), sessions=sessions)) as client:
            result = await client.call_tool("get_focus_session_summary", {"session_id": status["serverSessionId"]})
            assert result.is_error is True
            assert result.structured_content["errorCode"] == "OUTPUT_TOO_LARGE"
            assert result.structured_content["summary"] is None
            assert len(result.content[0].text.encode("utf-8")) < 1000
    finally:
        await engine.dispose()
