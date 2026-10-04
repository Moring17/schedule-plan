package com.scheduleplan.data.remote

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.scheduleplan.BuildConfig
import com.scheduleplan.data.focus.FocusReviewContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** AI 对话 SSE 事件（与后端 /api/v1/ai/chat 协议对应）。 */
sealed class AiEvent {
    data class Thinking(val text: String) : AiEvent()
    data class Delta(val text: String) : AiEvent()
    data class Tool(val name: String, val input: String) : AiEvent()
    data class ToolResult(val name: String, val ok: Boolean, val summary: String) : AiEvent()
    data class Done(val messageId: Long) : AiEvent()
    data class Error(val message: String) : AiEvent()
}

@Singleton
class AiChatClient @Inject constructor(
    private val okHttpClient: OkHttpClient
) {

    private val gson = Gson()
    // 普通 API 继续使用共享的 30s 读超时；仅 AI 流放宽，兼容 GLM 的长首字/长思考间隔。
    private val streamingClient = okHttpClient.newBuilder()
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    fun streamChat(sessionId: String, message: String, healthSummary: String? = null,
        focusContext: FocusReviewContext? = null,
        analysisContext: com.scheduleplan.data.focus.FocusAnalysisContext? = null): Flow<AiEvent> = callbackFlow {
        require(focusContext == null || analysisContext == null)
        analysisContext?.validated()
        val body = gson
            .toJson(
                buildMap {
                    put("session_id", sessionId)
                    put("message", message)
                    healthSummary?.takeIf { it.isNotBlank() }?.let { put("health_summary", it) }
                    focusContext?.let { put("focus_context", it) }
                    analysisContext?.let { put("focus_analysis_context", it) }
                }
            )
            .toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url(BuildConfig.API_BASE_URL + "ai/chat")
            .post(body)
            .build()

        val listener = object : EventSourceListener() {
            override fun onEvent(
                eventSource: EventSource,
                id: String?,
                type: String?,
                data: String
            ) {
                parseEvent(type, data)?.let { event ->
                    trySendBlocking(event)
                    if (event is AiEvent.Done) {
                        close()
                    }
                }
            }

            override fun onClosed(eventSource: EventSource) {
                close()
            }

            override fun onFailure(
                eventSource: EventSource,
                t: Throwable?,
                response: Response?
            ) {
                val msg = t?.message
                    ?: "连接失败（HTTP ${response?.code ?: "?"}）"
                trySendBlocking(AiEvent.Error(msg))
                close()
            }
        }

        val source = EventSources.createFactory(streamingClient)
            .newEventSource(request, listener)
        awaitClose { source.cancel() }
        // 无限缓冲：SSE 事件绝不允许因收集端繁忙被 trySend 静默丢弃
        // （默认 64 缓冲一旦打满，delta 甚至 done 事件会被丢，表现为回复内容无声消失）
    }.buffer(capacity = kotlinx.coroutines.channels.Channel.UNLIMITED)

    private fun parseEvent(type: String?, data: String): AiEvent? {
        val obj: JsonObject = try {
            JsonParser.parseString(data).asJsonObject
        } catch (e: Exception) {
            return null
        }
        return when (type) {
            "thinking" -> AiEvent.Thinking(textOf(obj))
            "delta" -> AiEvent.Delta(textOf(obj))
            "tool" -> AiEvent.Tool(
                nameOf(obj),
                obj.get("input")?.toString() ?: ""
            )
            "tool_result" -> AiEvent.ToolResult(
                nameOf(obj),
                obj.get("ok")?.asBoolean ?: false,
                strOrEmpty(obj, "summary")
            )
            "done" -> AiEvent.Done(obj.get("message_id")?.asLong ?: 0L)
            "error" -> AiEvent.Error(strOrEmpty(obj, "message"))
            else -> null
        }
    }

    private fun textOf(o: JsonObject): String = o.get("text")?.asString ?: ""

    private fun nameOf(o: JsonObject): String = o.get("name")?.asString ?: ""

    private fun strOrEmpty(o: JsonObject, key: String): String =
        o.get(key)?.asString ?: ""
}
