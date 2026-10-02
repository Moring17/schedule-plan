"""The private focus-analysis server exposes saved facts, not database access."""

from mcp.server import Server
from mcp.types import CallToolResult, ListToolsResult, TextContent, Tool, ToolAnnotations

from app.services.focus_ingestion import FocusError, OwnerContext
from app.services.focus_statistics import FocusStatisticsService
from app.mcp.focus_contract import (
    TOOL_NAME, SESSION_INPUT_SCHEMA, FocusToolResult, MAX_OUTPUT_BYTES, encode_result, failure, valid_session_id,
)


def create_focus_server(owner: OwnerContext, *, sessions=None):
    if sessions is None:
        from app.database import AsyncSessionLocal
        sessions = AsyncSessionLocal
    async def list_tools(ctx, params):
        return ListToolsResult(tools=[Tool(
            name=TOOL_NAME, description="Read the authenticated owner's completed focus session facts.",
            input_schema=SESSION_INPUT_SCHEMA,
            output_schema=FocusToolResult.model_json_schema(by_alias=True),
            annotations=ToolAnnotations(read_only_hint=True, destructive_hint=False,
                                        idempotent_hint=True, open_world_hint=False),
        )])

    async def call_tool(ctx, params):
        args = params.arguments
        if params.name != TOOL_NAME:
            result = failure("TOOL_NOT_ALLOWED")
        elif (not isinstance(args, dict) or set(args) != {"session_id"}
              or not valid_session_id(args["session_id"])):
            result = failure("INVALID_FIELD")
        else:
            try:
                async with sessions() as db:
                    summary = await FocusStatisticsService(db).get_focus_session_summary(owner, args["session_id"])
                result = FocusToolResult(resultVersion="focus-mcp-result.v1", ok=True, summary=summary,
                                         errorCode=None, retryable=False)
            except FocusError as exc:
                result = failure(exc.code, retryable=exc.retryable)
            except Exception:
                result = failure("SERVER_UNAVAILABLE", retryable=True)
        encoded = encode_result(result)
        if len(encoded.encode("utf-8")) > MAX_OUTPUT_BYTES:
            result = failure("OUTPUT_TOO_LARGE")
            encoded = encode_result(result)
        return CallToolResult(content=[TextContent(type="text", text=encoded)],
                              structured_content=result.model_dump(mode="json", by_alias=True),
                              is_error=not result.ok)

    return Server("focus-analysis", version="1.0.0", on_list_tools=list_tools, on_call_tool=call_tool)


async def main():
    import os
    from mcp.server.stdio import stdio_server
    from app.database import engine

    # Identity is private launch context, never a model argument or metadata.
    owner = OwnerContext(int(os.environ["FOCUS_MCP_OWNER_ID"]))
    server = create_focus_server(owner)
    try:
        async with stdio_server() as (read, write):
            await server.run(read, write, server.create_initialization_options())
    finally:
        await engine.dispose()


if __name__ == "__main__":
    import asyncio
    asyncio.run(main())
