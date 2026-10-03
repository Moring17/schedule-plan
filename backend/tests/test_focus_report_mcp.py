"""Public MCP protocol and transport contracts; synthetic external peers only."""
import copy
import json

import pytest
from mcp import Client
from mcp.server import Server
from mcp.client._memory import InMemoryTransport
from mcp.types import CallToolResult, TextContent, ListToolsResult, Tool

from app.config import get_settings
from app.mcp.focus_server import create_focus_server
from app.mcp.focus_client import FocusAnalysisClient
from app.services.focus_ingestion import OwnerContext
from tests.focus_support import focus_mysql
from tests.test_focus_plan_outcome import outcome_client
from tests.test_focus_tag_report import sample, ingest, QUERY
from tests.test_focus_api import HEADERS

SCOPE = {"primary_tag_ids": [71], "date_from": QUERY["date_from"], "date_to": QUERY["date_to"]}


@pytest.mark.asyncio
async def test_protocol_advertises_only_two_readonly_tools_when_report_enabled(monkeypatch):
    monkeypatch.setattr(get_settings(), "FOCUS_LONGITUDINAL_ENABLED", True)
    async with Client(create_focus_server(OwnerContext(1))) as client:
        tools = (await client.list_tools()).tools
        assert [t.name for t in tools] == ["get_focus_session_summary", "get_focus_tag_report"]
        report = tools[1]
        assert set(report.input_schema["properties"]) == {"primary_tag_ids", "date_from", "date_to"}
        assert report.input_schema["additionalProperties"] is False
        assert report.input_schema["properties"]["primary_tag_ids"]["maxItems"] == 5
        assert report.annotations.read_only_hint is True
        assert report.annotations.destructive_hint is False
        assert report.output_schema["properties"]["resultVersion"]["const"] == "focus-report-mcp-result.v1"
        denied = await client.call_tool("remember", {"content": "forbidden"})
        assert denied.structured_content["errorCode"] == "TOOL_NOT_ALLOWED"


@pytest.mark.asyncio
async def test_disabled_report_is_not_advertised_and_cannot_be_called(monkeypatch):
    monkeypatch.setattr(get_settings(), "FOCUS_LONGITUDINAL_ENABLED", False)
    async with Client(create_focus_server(OwnerContext(1))) as client:
        assert [t.name for t in (await client.list_tools()).tools] == ["get_focus_session_summary"]
        denied = await client.call_tool("get_focus_tag_report", SCOPE)
        assert denied.structured_content["errorCode"] == "FEATURE_DISABLED"
        assert denied.structured_content["report"] is None


@pytest.mark.asyncio
@pytest.mark.parametrize("args", [SCOPE | {"ownerId": 2}, SCOPE | {"primary_tag_ids": [True]},
    SCOPE | {"primary_tag_ids": [71, 71]}, SCOPE | {"date_to": "2027-10-01T00:00:00.000Z"}])
async def test_protocol_rejects_owner_and_unbounded_scope_without_database(monkeypatch, args):
    monkeypatch.setattr(get_settings(), "FOCUS_LONGITUDINAL_ENABLED", True)
    async with Client(create_focus_server(OwnerContext(1))) as client:
        denied = await client.call_tool("get_focus_tag_report", args)
        assert denied.structured_content["errorCode"] == "INVALID_FIELD"
        assert denied.structured_content["report"] is None


@pytest.mark.asyncio
async def test_real_stdio_binds_owner_and_respects_explicit_tags(outcome_client, monkeypatch):
    monkeypatch.setattr(get_settings(), "FOCUS_LONGITUDINAL_ENABLED", True)
    client, _, _ = outcome_client
    for day, score in enumerate([20, 40, 60, 80, 100]):
        await ingest(client, sample(day, score, tag=71))
    mcp = FocusAnalysisClient()
    own = await mcp.get_focus_tag_report(OwnerContext(1), SCOPE)
    assert own.ok is True
    assert own.report.cohort_count == 5
    assert own.report.tags[0].behavior.metrics["totalScore"].median == 60.0
    other = await mcp.get_focus_tag_report(OwnerContext(2), SCOPE)
    assert other.ok is True
    assert other.report.cohort_count == 0
    assert other.report.evidence == []
    assert other.report.tags[0].availability.behavior == "ACCUMULATING"


@pytest.mark.asyncio
@pytest.mark.parametrize("mode,expected", [
    ("malformed", "INVALID_RESPONSE"), ("oversized", "OUTPUT_TOO_LARGE"),
    ("nonfinite", "INVALID_RESPONSE"), ("mirror", "INVALID_RESPONSE"),
    ("missing_version", "INVALID_RESPONSE"), ("scope", "INVALID_RESPONSE"),
    ("tag", "INVALID_RESPONSE"), ("evidence", "INVALID_RESPONSE"),
    ("candidate_scope", "INVALID_RESPONSE"), ("candidate_digest", "INVALID_RESPONSE"),
])
async def test_untrusted_report_peer_cannot_substitute_scope_or_unbounded_output(outcome_client, monkeypatch, mode, expected):
    monkeypatch.setattr(get_settings(), "FOCUS_LONGITUDINAL_ENABLED", True)
    client, _, _ = outcome_client
    await ingest(client, sample(0, tag=72))
    if mode in {"candidate_scope", "candidate_digest"}:
        for day in range(1, 5):
            await ingest(client, sample(day, tag=72))
    scope = SCOPE | {"primary_tag_ids": [72]}
    report = (await client.get("/api/v1/focus/tag-report", headers=HEADERS,
        params=QUERY | {"primary_tag_ids": "72"})).json()["data"]
    data = {"resultVersion": "focus-report-mcp-result.v1", "ok": True,
            "report": copy.deepcopy(report), "errorCode": None, "retryable": False}
    if mode == "malformed":
        data["secretSql"] = "synthetic-secret-do-not-reflect"
    elif mode == "oversized":
        data["padding"] = "x" * 70000
    elif mode == "nonfinite":
        data["padding"] = float("nan")
    elif mode == "missing_version":
        del data["resultVersion"]
    elif mode == "scope":
        data["report"]["scope"]["dateFrom"] = "2026-09-29T00:00:00.000Z"
    elif mode == "tag":
        data["report"]["tags"][0]["primaryTagId"] = 73
    elif mode == "evidence":
        data["report"]["evidence"][0]["endedAt"] = scope["date_to"]
    elif mode == "candidate_scope":
        data["report"]["candidates"][0]["evidenceRef"]["primaryTagId"] = 73
    elif mode == "candidate_digest":
        data["report"]["candidates"][0]["evidenceRef"]["cohortDigest"] = "0" * 64

    async def reply(ctx, params):
        return CallToolResult(content=[TextContent(type="text", text="{}" if mode == "mirror" else json.dumps(data))],
                              structured_content=data, is_error=False)

    async def list_tools(ctx, params):
        return ListToolsResult(tools=[Tool(name="get_focus_tag_report", input_schema={"type": "object"})])

    peer = Server("synthetic-untrusted-peer", on_call_tool=reply, on_list_tools=list_tools)
    # External transport boundary only; the repository's report module stays real.
    monkeypatch.setattr("app.mcp.focus_client.stdio_client", lambda *a, **kw: InMemoryTransport(peer))
    result = await FocusAnalysisClient().get_focus_tag_report(OwnerContext(1), scope)
    assert result.error_code == expected
    assert result.report is None
    assert "synthetic-secret" not in result.model_dump_json()
