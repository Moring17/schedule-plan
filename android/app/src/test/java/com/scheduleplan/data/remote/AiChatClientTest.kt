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

class AiChatClientTest {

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
