"""OpenAI 兼容 LLM 客户端：流式 + 工具调用（DeepSeek / GPT 可切换）。"""

import json
from collections.abc import AsyncIterator
from typing import Any

import httpx

from app.config import get_settings


class LLMError(RuntimeError):
    """LLM 调用失败。"""


class LLMClient:
    """基于配置的 OpenAI 兼容客户端。"""

    def __init__(self, provider: str | None = None) -> None:
        s = get_settings()
        config = s.ai_provider_config(provider)
        self.provider = config.provider
        self.base_url = config.base_url
        self.api_key = config.api_key
        self.model = config.model
        self.temperature = s.AI_TEMPERATURE

    def _headers(self) -> dict[str, str]:
        return {
            "Authorization": f"Bearer {self.api_key}",
            "Content-Type": "application/json",
        }

    async def complete(
        self,
        messages: list[dict[str, Any]],
        tools: list[dict[str, Any]] | None = None,
    ) -> dict[str, Any]:
        """非流式单轮调用：收集流式事件，返回完整响应。

        返回：{"content", "thinking", "tool_calls": [{id,name,arguments}], "finish_reason"}
        供后台任务（心跳等）复用，不面向 SSE 输出。
        """
        content_parts: list[str] = []
        thinking_parts: list[str] = []
        tool_calls: dict[int, dict[str, Any]] = {}
        finish_reason: str | None = None

        async for event in self.stream_chat(messages, tools=tools):
            kind = event["kind"]
            if kind == "thinking":
                thinking_parts.append(event["text"])
            elif kind == "delta":
                content_parts.append(event["text"])
            elif kind == "tool_call":
                idx = event["index"]
                slot = tool_calls.setdefault(
                    idx, {"id": "", "name": "", "arguments": ""}
                )
                if event["id"]:
                    slot["id"] = event["id"]
                if event["name"]:
                    slot["name"] += event["name"]
                slot["arguments"] += event["arguments"]
            elif kind == "finish":
                finish_reason = event["finish_reason"]

        return {
            "content": "".join(content_parts),
            "thinking": "".join(thinking_parts),
            "tool_calls": [tool_calls[k] for k in sorted(tool_calls)],
            "finish_reason": finish_reason,
        }

    async def stream_chat(
        self,
        messages: list[dict[str, Any]],
        tools: list[dict[str, Any]] | None = None,
    ) -> AsyncIterator[dict[str, Any]]:
        """流式调用 chat completions，逐个 yield 解析后的事件。

        事件：
        {"kind": "delta", "text": ...}               回复内容增量
        {"kind": "thinking", "text": ...}            思维链增量（思考模式）
        {"kind": "tool_call", "index", "id", "name", "arguments"}  工具调用增量
        {"kind": "finish", "finish_reason": ...}     本轮回合结束
        """
        if not self.api_key:
            raise LLMError(f"{self.provider.upper()} API Key 未配置，请检查 backend/.env")

        body: dict[str, Any] = {
            "model": self.model,
            "messages": messages,
            "stream": True,
            "temperature": self.temperature,
        }
        if tools:
            body["tools"] = tools
        # 思考档位（DeepSeek v4：默认 enabled+high，思维链按输出计价，是成本大头）
        effort = (get_settings().AI_REASONING_EFFORT or "").strip().lower()
        if self.provider == "deepseek":
            if effort == "disabled":
                body["thinking"] = {"type": "disabled"}
            elif effort in {"low", "medium", "high", "xhigh", "max"}:
                body["reasoning_effort"] = effort
        elif self.provider == "glm" and effort == "disabled":
            body["thinking"] = {"type": "disabled"}
        # DeepSeek/OpenAI 支持末块 usage；GLM 兼容接口不依赖该扩展字段。
        if self.provider != "glm":
            body["stream_options"] = {"include_usage": True}

        url = f"{self.base_url}/chat/completions"
        timeout = httpx.Timeout(120.0, connect=10.0)
        async with httpx.AsyncClient(timeout=timeout) as client:
            async with client.stream("POST", url, headers=self._headers(), json=body) as resp:
                if resp.status_code != 200:
                    text = (await resp.aread()).decode("utf-8", "replace")[:500]
                    raise LLMError(f"LLM HTTP {resp.status_code}: {text}")
                async for line in resp.aiter_lines():
                    if not line.startswith("data:"):
                        continue
                    payload = line[len("data:") :].strip()
                    if not payload or payload == "[DONE]":
                        continue
                    try:
                        chunk = json.loads(payload)
                    except json.JSONDecodeError:
                        continue
                    if chunk.get("usage"):
                        yield {"kind": "usage", "usage": chunk["usage"]}
                    choices = chunk.get("choices") or []
                    if not choices:
                        continue
                    choice = choices[0]
                    delta = choice.get("delta") or {}
                    if delta.get("reasoning_content"):
                        yield {"kind": "thinking", "text": delta["reasoning_content"]}
                    if delta.get("content"):
                        yield {"kind": "delta", "text": delta["content"]}
                    for tc in delta.get("tool_calls") or []:
                        fn = tc.get("function") or {}
                        yield {
                            "kind": "tool_call",
                            "index": tc.get("index", 0),
                            "id": tc.get("id") or "",
                            "name": fn.get("name") or "",
                            "arguments": fn.get("arguments") or "",
                        }
                    if choice.get("finish_reason"):
                        yield {"kind": "finish", "finish_reason": choice["finish_reason"]}
