package com.scheduleplan.data.remote

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okio.BufferedSource
import okio.Pipe
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.google.gson.JsonParser
import com.scheduleplan.data.focus.FocusReviewContext
import okio.Buffer
import okhttp3.ResponseBody.Companion.toResponseBody

class AiChatClientTest {

    @Test
    fun `review sends only sync identity and preserves degradation before done`() = runBlocking {
        var requestJson = ""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requestJson = Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(("event: tool_result\n" +
                    "data: {\"name\":\"get_focus_session_summary\",\"ok\":false,\"summary\":\"专注数据暂不可用（MCP_TIMEOUT）\"}\n\n" +
                    "event: delta\ndata: {\"text\":\"可以继续普通对话\"}\n\n" +
                    "event: done\ndata: {\"message_id\":43}\n\n")
                    .toResponseBody("text/event-stream".toMediaType())).build()
        }.build()
        val context = FocusReviewContext(901, "00000000-0000-4000-8000-000000000001",
            "2026-10-02T00:00:00.000Z")
        val events = withTimeout(2_000) {
            AiChatClient(client).streamChat("home", "复盘", focusContext = context).toList()
        }
        val body = JsonParser.parseString(requestJson).asJsonObject
        assertEquals(setOf("session_id", "message", "focus_context"), body.keySet())
        val selected = body["focus_context"].asJsonObject
        assertEquals(setOf("server_session_id", "client_session_id", "client_updated_at"), selected.keySet())
        assertEquals(901L, selected["server_session_id"].asLong)
        assertEquals(context.clientSessionId, selected["client_session_id"].asString)
        assertEquals(context.clientUpdatedAt, selected["client_updated_at"].asString)
        assertEquals(AiEvent.ToolResult("get_focus_session_summary", false,
            "专注数据暂不可用（MCP_TIMEOUT）"), events[0])
        assertEquals(AiEvent.Delta("可以继续普通对话"), events[1])
        assertEquals(AiEvent.Done(43), events[2])
    }

    @Test
    fun `done terminates stream before later server events`() = runBlocking {
        val sseBody = """
            event: delta
            data: {"text":"完整回复"}

            event: done
            data: {"message_id":42}
        """.trimIndent() + "\n\n"
        val pipe = Pipe(8_192)
        val writer = pipe.sink.buffer()
        writer.writeUtf8(sseBody)
        writer.flush()
        val responseBody = object : ResponseBody() {
            override fun contentType() = "text/event-stream".toMediaType()

            override fun contentLength(): Long = -1

            override fun source(): BufferedSource = pipe.source.buffer()
        }
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(responseBody)
                    .build()
            }
            .build()

        try {
            val events = withTimeout(1_000) {
                AiChatClient(client).streamChat(sessionId = "home", message = "test").toList()
            }

            assertEquals(2, events.size)
            assertTrue(events[0] is AiEvent.Delta)
            assertEquals(AiEvent.Done(42), events[1])
        } finally {
            writer.close()
        }
    }
}
