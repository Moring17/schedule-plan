"""Fixed private transport: callers cannot select commands, URLs or tools."""

import os
import sys
import json
from pathlib import Path

import anyio
from mcp import Client, StdioServerParameters
from mcp.client.stdio import stdio_client
from pydantic import ValidationError

from app.config import get_settings
from app.mcp.focus_contract import TOOL_NAME, MAX_OUTPUT_BYTES, FocusToolResult, failure, valid_session_id
from app.services.focus_ingestion import OwnerContext


class FocusAnalysisClient:
    async def get_focus_session_summary(self, owner: OwnerContext, session_id: int) -> FocusToolResult:
        if not valid_session_id(session_id):
            return failure("INVALID_FIELD")
        settings = get_settings()
        env = {name: str(getattr(settings, name)) for name in
               ("MYSQL_HOST", "MYSQL_PORT", "MYSQL_USER", "MYSQL_PASSWORD", "MYSQL_DATABASE")}
        env.update(FOCUS_MCP_OWNER_ID=str(owner.owner_id), DEBUG="false", HEARTBEAT_SCHEDULER="false",
                   FOCUS_RAW_RETENTION_SCHEDULER="false", PUSH_PROVIDER="none")
        params = StdioServerParameters(command=sys.executable, args=["-m", "app.mcp.focus_server"],
                                       cwd=str(Path(__file__).resolve().parents[2]), env=env)
        try:
            with open(os.devnull, "w") as errlog:
                with anyio.fail_after(settings.FOCUS_MCP_TIMEOUT_SECONDS):
                    async with Client(stdio_client(params, errlog=errlog),
                                      read_timeout_seconds=settings.FOCUS_MCP_TIMEOUT_SECONDS) as client:
                        result = await client.call_tool(TOOL_NAME, {"session_id": session_id})
                        data = result.structured_content
                        texts = [block.text for block in result.content if block.type == "text"]
                        try:
                            encoded = json.dumps(data, ensure_ascii=False, allow_nan=False)
                        except (ValueError, TypeError):
                            return failure("INVALID_RESPONSE")
                        if (len(encoded.encode("utf-8")) > MAX_OUTPUT_BYTES
                            or sum(len(text.encode("utf-8")) for text in texts) > MAX_OUTPUT_BYTES):
                            return failure("OUTPUT_TOO_LARGE")
                        try:
                            validated = FocusToolResult.model_validate(data)
                            if (not isinstance(data, dict) or "resultVersion" not in data
                                or len(result.content) != 1 or len(texts) != 1
                                or json.loads(texts[0]) != data or result.is_error != (not validated.ok)
                                or (validated.ok and (
                                    validated.summary.server_session_id != session_id
                                    or validated.summary.sync.server_session_id != session_id
                                    or validated.summary.sync.client_session_id != validated.summary.client_session_id
                                    or validated.summary.sync.client_updated_at != validated.summary.client_updated_at
                                    or validated.summary.sync.state != "COMPLETE"))):
                                return failure("INVALID_RESPONSE")
                            return validated
                        except (ValidationError, ValueError, TypeError):
                            return failure("INVALID_RESPONSE")
        except TimeoutError:
            return failure("MCP_TIMEOUT", retryable=True)
        except Exception:
            return failure("MCP_UNAVAILABLE", retryable=True)
