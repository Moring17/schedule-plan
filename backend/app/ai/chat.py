"""AI 伴侣对话编排：上下文组装 → LLM 流式 → 工具循环 → 持久化。"""

import datetime
import json
import logging
import threading
from collections.abc import AsyncIterator
from pathlib import Path
from typing import Any

from sqlalchemy.ext.asyncio import AsyncSession

from app.config import get_settings
from app.models.ai import AiMessage
from app.ai.context import _history_messages, build_system_prompt
from app.ai.llm import LLMClient, LLMError
from app.ai.providers import get_active_provider
from app.ai.session_lock import session_guard
from app.ai.summary import maybe_summarize
from app.ai.tools import TOOL_SPECS, execute_tool
from app.mcp.focus_contract import FOCUS_TOOL_SPEC, TOOL_NAME
from app.mcp.focus_contract import REPORT_TOOL_SPEC, REPORT_TOOL_NAME
from app.services.focus_ingestion import OwnerContext
from app.schemas.ai import FocusReviewContext, FocusAnalysisContext

SESSION_ID = "home"
MAX_HISTORY = 15
_USAGE_LOG = Path(__file__).resolve().parents[2] / "logs" / "usage.log"
_USAGE_LOG_MAX_BYTES = 5 * 1024 * 1024
_USAGE_LOG_BACKUP_COUNT = 3
_USAGE_LOG_LOCK = threading.Lock()
_LOGGER = logging.getLogger(__name__)


def _append_usage_line(
    path: Path,
    line: str,
    *,
    max_bytes: int = _USAGE_LOG_MAX_BYTES,
    backup_count: int = _USAGE_LOG_BACKUP_COUNT,
) -> None:
    """追加单行用量数据，并在超过上限前轮转已有日志。"""
    encoded_size = len(line.encode("utf-8"))
    with _USAGE_LOG_LOCK:
        path.parent.mkdir(parents=True, exist_ok=True)
        if max_bytes > 0 and path.exists() and path.stat().st_size + encoded_size > max_bytes:
            if backup_count <= 0:
                path.unlink()
            else:
                oldest = path.with_name(f"{path.name}.{backup_count}")
                oldest.unlink(missing_ok=True)
                for index in range(backup_count - 1, 0, -1):
                    source = path.with_name(f"{path.name}.{index}")
                    if source.exists():
                        source.replace(path.with_name(f"{path.name}.{index + 1}"))
                path.replace(path.with_name(f"{path.name}.1"))
        with path.open("a", encoding="utf-8") as stream:
            stream.write(line)




def _log_usage(session_id: str, usage: dict[str, Any]) -> None:
    """把每次调用的真实 token 用量追加到 logs/usage.log（成本观测用）。"""
    try:
        detail = usage.get("prompt_tokens_details") or {}
        comp_detail = usage.get("completion_tokens_details") or {}
        line = (
            f"{datetime.datetime.now().isoformat(timespec='seconds')} "
            f"session={session_id} "
            f"prompt={usage.get('prompt_tokens')}"
            f" cached={detail.get('cached_tokens')}"
            f" completion={usage.get('completion_tokens')}"
            f" reasoning={comp_detail.get('reasoning_tokens')}\n"
        )
        _append_usage_line(_USAGE_LOG, line)
    except OSError:
        _LOGGER.warning("AI usage log write failed", exc_info=True)


def _sse_event(kind: str, data: dict[str, Any]) -> dict[str, Any]:
    return {"kind": kind, **data}


async def run_chat(
    db: AsyncSession,
    user_text: str,
    session_id: str = SESSION_ID,
    health_summary: str | None = None,
    *,
    focus_owner: OwnerContext | None = None,
    focus_context: FocusReviewContext | None = None,
    focus_analysis_context: FocusAnalysisContext | None = None,
) -> AsyncIterator[dict[str, Any]]:
    """串行执行同一会话的一轮在线对话。"""
    async with session_guard(session_id):
        async for event in _run_chat_locked(db, user_text, session_id, health_summary,
                                            focus_owner=focus_owner, focus_context=focus_context,
                                            focus_analysis_context=focus_analysis_context):
            yield event


async def _run_chat_locked(
    db: AsyncSession,
    user_text: str,
    session_id: str = SESSION_ID,
    health_summary: str | None = None,
    *,
    focus_owner: OwnerContext | None = None,
    focus_context: FocusReviewContext | None = None,
    focus_analysis_context: FocusAnalysisContext | None = None,
) -> AsyncIterator[dict[str, Any]]:
    """执行一轮对话，产出 SSE 事件流。

    事件：thinking / delta / tool / tool_result / done / error
    """
    user_text = (user_text or "").strip()
    if not user_text:
        yield _sse_event("error", {"message": "消息不能为空"})
        return

    try:
        system_prompt = await build_system_prompt(
            db, session_id, query=user_text, health_summary=health_summary
        )
        if focus_context is not None:
            system_prompt += (
                f"\n\n【本次专注复盘】server_session_id={focus_context.server_session_id}。"
                "只复盘这一会话，必须先调用 get_focus_session_summary 读取事实；不得修改计划、标签或其他数据。"
                "只引用工具实际返回的数值、质量、原因和来源，未知/null 不等于零。"
                "没有设备 RR 或质量不足时不得生成 HRV、压力或医疗结论；计划结果未知时不得推断完成。"
                "工具不可用或身份不匹配时明确说明，继续普通对话但不得猜测专注事实。"
            )
        if focus_analysis_context is not None:
            system_prompt += (
                "\n\n【本次标签分析】用户明确选定范围："
                + json.dumps(focus_analysis_context.model_dump(mode="json"), ensure_ascii=False)
                + "。必须先调用 get_focus_tag_report，只读此范围；不得扩大日期/标签或读取单会话工具。"
                "不得修改计划、标签、记忆或自动采纳建议。仅引用报告实际事实、样本量、版本和限制。"
                "各行为/计划/生理分支独立，ACCUMULATING 为数据积累中，未知/null 不等于零。"
                "前后段及计划配对差异不证明因果；历史参考不是静息值，不生成压力诊断或医学结论。"
                "报告不可用或未读取时明确说明，不猜测统计，不切换其他数据源补算。"
            )
        # 先查历史、再落库、再 append：user 消息先落库的话，_history_messages(limit=15)
        # 会把刚落的当前消息查进来，再 append 一次 → 当前消息在上下文出现两次，
        # AI 每轮都以为"你发了两遍"（DB 清理重复后仍复现，4.42 隐性根因）。
        history = await _history_messages(db, session_id, limit=MAX_HISTORY)
        db.add(AiMessage(session_id=session_id, role="user", content=user_text[:4000]))
        await db.commit()
        history.append({"role": "user", "content": user_text})
        messages: list[dict[str, Any]] = [{"role": "system", "content": system_prompt}]
        messages.extend(history)

        client = LLMClient(await get_active_provider(db))
        tools = TOOL_SPECS + ([FOCUS_TOOL_SPEC] if get_settings().FOCUS_MCP_ENABLED and focus_owner else [])
        if focus_context is not None:
            tools = [FOCUS_TOOL_SPEC] if get_settings().FOCUS_MCP_ENABLED and focus_owner else []
            if not tools:
                code = "TOOL_NOT_ALLOWED" if not get_settings().FOCUS_MCP_ENABLED else "AUTH_REQUIRED"
                notice = f"专注数据暂不可用（{code}），可继续普通对话；请勿推断缺失数据。"
                yield _sse_event("tool_result", {"name": TOOL_NAME, "ok": False, "summary": notice})
                messages[0]["content"] += "\n" + notice
        focus_result_seen = focus_context is None or not tools
        if focus_analysis_context is not None:
            settings = get_settings()
            tools = [REPORT_TOOL_SPEC] if settings.FOCUS_MCP_ENABLED and settings.FOCUS_LONGITUDINAL_ENABLED and focus_owner else []
            if not tools:
                code = ("AUTH_REQUIRED" if focus_owner is None else "TOOL_NOT_ALLOWED"
                        if not settings.FOCUS_MCP_ENABLED else "FEATURE_DISABLED")
                notice = f"标签报告暂不可用（{code}），可继续普通对话；请勿推断未验证的统计事实。"
                yield _sse_event("tool_result", {"name": REPORT_TOOL_NAME, "ok": False, "summary": notice})
                messages[0]["content"] += "\n" + notice
            focus_result_seen = not tools
        max_rounds = get_settings().AI_MAX_TOOL_ROUNDS
        final_content = ""
        final_thinking = ""
        last_usage: dict[str, Any] | None = None

        for _round in range(max_rounds):
            content_parts: list[str] = []
            thinking_parts: list[str] = []
            tool_calls: dict[int, dict[str, Any]] = {}
            finish_reason: str | None = None

            async for event in client.stream_chat(messages, tools=tools):
                kind = event["kind"]
                if kind == "thinking":
                    thinking_parts.append(event["text"])
                    yield _sse_event("thinking", {"text": event["text"]})
                elif kind == "delta":
                    content_parts.append(event["text"])
                    yield _sse_event("delta", {"text": event["text"]})
                elif kind == "tool_call":
                    idx = event["index"]
                    slot = tool_calls.setdefault(idx, {"id": "", "name": "", "arguments": ""})
                    if event["id"]:
                        slot["id"] = event["id"]
                    if event["name"]:
                        slot["name"] += event["name"]
                    slot["arguments"] += event["arguments"]
                elif kind == "usage":
                    last_usage = event["usage"]
                elif kind == "finish":
                    finish_reason = event["finish_reason"]

            content = "".join(content_parts)
            thinking = "".join(thinking_parts)
            final_content = content or final_content
            final_thinking = thinking or final_thinking

            calls = [tool_calls[k] for k in sorted(tool_calls)]
            if not calls or finish_reason != "tool_calls":
                break

            # 组装 assistant 消息（含工具调用）与 tool 结果
            # 思考模式下带工具续轮应回传 reasoning_content（DeepSeek API 文档要求）
            assistant_msg: dict[str, Any] = {
                "role": "assistant",
                "content": content or None,
                "tool_calls": [
                    {
                        "id": c["id"],
                        "type": "function",
                        "function": {"name": c["name"], "arguments": c["arguments"] or "{}"},
                    }
                    for c in calls
                ],
            }
            if thinking:
                assistant_msg["reasoning_content"] = thinking
            messages.append(assistant_msg)
            for c in calls:
                try:
                    args = json.loads(c["arguments"] or "{}")
                except json.JSONDecodeError:
                    args = {}
                yield _sse_event("tool", {"name": c["name"], "input": args})
                result = await execute_tool(db, c["name"], args, focus_owner=focus_owner,
                                            focus_context=focus_context,
                                            focus_analysis_context=focus_analysis_context)
                if c["name"] == (REPORT_TOOL_NAME if focus_analysis_context is not None else TOOL_NAME):
                    focus_result_seen = True
                ok = bool(result.get("ok"))
                summary = result.get("message") or ("" if ok else result.get("error", "失败"))
                yield _sse_event(
                    "tool_result",
                    {"name": c["name"], "ok": ok, "summary": summary},
                )
                messages.append(
                    {
                        "role": "tool",
                        "tool_call_id": c["id"],
                        "content": json.dumps(result, ensure_ascii=False),
                    }
                )
            # 下一轮继续生成
            continue

        if not focus_result_seen:
            yield _sse_event("tool_result", {
                "name": REPORT_TOOL_NAME if focus_analysis_context is not None else TOOL_NAME, "ok": False,
                "summary": ("模型未读取本次标签报告；以下回复未验证统计事实，请勿据此推断趋势或关联。"
                    if focus_analysis_context is not None else
                    "模型未读取本次专注摘要；以下回复未验证专注事实，请勿据此推断分数或生理状态。")})

        if not final_content and not final_thinking:
            yield _sse_event("error", {"message": "AI 没有返回内容"})
            return

        assistant = AiMessage(
            session_id=session_id,
            role="assistant",
            content=final_content[:8000] or "（本轮仅执行了工具操作）",
            thinking=(final_thinking or None)[:8000] if final_thinking else None,
        )
        db.add(assistant)
        await db.commit()
        await db.refresh(assistant)
        if last_usage:
            _log_usage(session_id, last_usage)
            yield _sse_event("done", {"message_id": assistant.id, "usage": last_usage})
        else:
            yield _sse_event("done", {"message_id": assistant.id})

        # 滚动摘要（§12.2-2）：App 已收到 done，后台压缩不占交互时间；失败不影响主链路
        try:
            await maybe_summarize(db, session_id)
        except Exception:  # noqa: BLE001
            logging.getLogger(__name__).exception("滚动摘要任务异常")
    except LLMError as exc:
        yield _sse_event("error", {"message": str(exc)})
    except Exception as exc:  # 兜底：不让对话把服务带崩
        yield _sse_event("error", {"message": f"对话失败: {exc}"})
