"""Versioned MCP result and one fixed model-visible tool schema."""

import json
from typing import Literal

from pydantic import StrictBool, model_validator

from app.schemas.focus import FocusValue
from app.schemas.focus_summary import FocusSessionSummary

TOOL_NAME = "get_focus_session_summary"
MAX_OUTPUT_BYTES = 64 * 1024
SESSION_INPUT_SCHEMA = {
    "type": "object", "properties": {"session_id": {"type": "integer", "minimum": 1, "maximum": 2**63 - 1}},
    "required": ["session_id"], "additionalProperties": False,
}
FOCUS_TOOL_SPEC = {"type": "function", "function": {
    "name": TOOL_NAME,
    "description": "读取已完成专注会话的保存事实；需要服务端 session_id。不推断缺失数据，不输出医疗结论。",
    "parameters": SESSION_INPUT_SCHEMA,
}}


class FocusToolResult(FocusValue):
    result_version: Literal["focus-mcp-result.v1"]
    ok: StrictBool
    summary: FocusSessionSummary | None
    error_code: Literal["INVALID_FIELD", "TOOL_NOT_ALLOWED", "AUTH_REQUIRED", "SESSION_NOT_FOUND",
                        "SESSION_NOT_COMPLETE", "SERVER_UNAVAILABLE", "MCP_UNAVAILABLE", "MCP_TIMEOUT",
                        "INVALID_RESPONSE", "OUTPUT_TOO_LARGE"] | None
    retryable: StrictBool

    @model_validator(mode="after")
    def consistent(self):
        if self.ok:
            if self.summary is None or self.error_code is not None or self.retryable:
                raise ValueError("inconsistent success")
        elif self.summary is not None or self.error_code is None:
            raise ValueError("inconsistent failure")
        return self


def failure(code, *, retryable=False):
    return FocusToolResult(resultVersion="focus-mcp-result.v1", ok=False, summary=None,
                           errorCode=code, retryable=retryable)


def encode_result(result):
    return json.dumps(result.model_dump(mode="json", by_alias=True), ensure_ascii=False,
                      allow_nan=False, separators=(",", ":"))


def valid_session_id(value):
    return type(value) is int and 0 < value < 2**63
