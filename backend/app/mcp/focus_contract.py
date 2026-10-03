"""Versioned MCP result and one fixed model-visible tool schema."""

import json
from typing import Literal

from pydantic import StrictBool, model_validator

from app.schemas.focus import FocusValue
from app.schemas.focus_summary import FocusSessionSummary
from app.schemas.focus_report import FocusReportScope, FocusTagReport

TOOL_NAME = "get_focus_session_summary"
REPORT_TOOL_NAME = "get_focus_tag_report"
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
REPORT_INPUT_SCHEMA = {
    "type": "object", "properties": {
        "primary_tag_ids": {"type": "array", "items": {"type": "integer", "minimum": 1,
            "maximum": 2**63 - 1}, "minItems": 1, "maxItems": 5, "uniqueItems": True},
        "date_from": {"type": "string", "description": "UTC inclusive, YYYY-MM-DDTHH:mm:ss.SSSZ"},
        "date_to": {"type": "string", "description": "UTC exclusive, at most 180 days after date_from"},
    }, "required": ["primary_tag_ids", "date_from", "date_to"], "additionalProperties": False,
}
REPORT_TOOL_SPEC = {"type": "function", "function": {
    "name": REPORT_TOOL_NAME,
    "description": "只读用户明确选定标签/日期的保存报告；样本不足为积累中，不推断因果或医学结论。",
    "parameters": REPORT_INPUT_SCHEMA,
}}


def report_scope(arguments):
    if not isinstance(arguments, dict) or set(arguments) != set(REPORT_INPUT_SCHEMA["required"]):
        raise ValueError("invalid report arguments")
    return FocusReportScope.model_validate({"primaryTagIds": arguments["primary_tag_ids"],
        "dateFrom": arguments["date_from"], "dateTo": arguments["date_to"]})


def same_scope(left: FocusReportScope, right: FocusReportScope):
    return (set(left.primary_tag_ids) == set(right.primary_tag_ids)
            and left.date_from == right.date_from and left.date_to == right.date_to)


class FocusReportToolResult(FocusValue):
    result_version: Literal["focus-report-mcp-result.v1"]
    ok: StrictBool
    report: FocusTagReport | None
    error_code: Literal["INVALID_FIELD", "TOOL_NOT_ALLOWED", "AUTH_REQUIRED", "FEATURE_DISABLED",
        "RANGE_TOO_BROAD", "UNSUPPORTED_VERSION", "SERVER_UNAVAILABLE", "MCP_UNAVAILABLE", "MCP_TIMEOUT",
        "INVALID_RESPONSE", "OUTPUT_TOO_LARGE"] | None
    retryable: StrictBool

    @model_validator(mode="after")
    def consistent(self):
        if self.ok:
            if self.report is None or self.error_code is not None or self.retryable:
                raise ValueError("inconsistent success")
        elif self.report is not None or self.error_code is None:
            raise ValueError("inconsistent failure")
        return self


def report_failure(code, *, retryable=False):
    return FocusReportToolResult(resultVersion="focus-report-mcp-result.v1", ok=False, report=None,
                                 errorCode=code, retryable=retryable)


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
