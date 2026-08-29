package com.scheduleplan.data.remote

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.scheduleplan.data.prefs.AiDirectSettings
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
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

/** 一条历史消息（直连请求的 messages 数组元素）。 */
data class ChatTurn(val role: String, val content: String)

/**
 * 离线直连：App 直接调 DeepSeek（OpenAI 兼容 /chat/completions，SSE）。
 * 产出与 AiChatClient 相同的 AiEvent 流，ViewModel 无感切换。
 */
@Singleton
class DirectChatClient @Inject constructor(
    okHttpClient: OkHttpClient
) {

    private val gson = Gson()
    private val client = okHttpClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    fun streamChat(
        settings: AiDirectSettings,
        systemPrompt: String,
        history: List<ChatTurn>,
        message: String
    ): Flow<AiEvent> = callbackFlow {
        val messages = buildList {
            add(mapOf("role" to "system", "content" to systemPrompt))
            history.forEach { add(mapOf("role" to it.role, "content" to it.content)) }
            add(mapOf("role" to "user", "content" to message))
        }
        val body = gson.toJson(
            mapOf(
                "model" to settings.model,
                "messages" to messages,
                "stream" to true
            )
        ).toRequestBody("application/json".toMediaType())

        val request = Request.Builder()
            .url("https://api.deepseek.com/chat/completions")
            .header("Authorization", "Bearer ${settings.apiKey}")
            .post(body)
            .build()

        val listener = object : EventSourceListener() {
            override fun onEvent(
                eventSource: EventSource,
                id: String?,
                type: String?,
                data: String
            ) {
                if (data == "[DONE]") {
                    trySend(AiEvent.Done(0L))
                    close()
                    return
                }
                parseDelta(data)?.let { trySend(it) }
            }

            override fun onClosed(eventSource: EventSource) {
                close()
            }

            override fun onFailure(
                eventSource: EventSource,
                t: Throwable?,
                response: Response?
            ) {
                val msg = when {
                    response?.code == 401 -> "直连失败（HTTP 401）：API Key 不对，去设置页检查"
                    response?.code == 402 -> "直连失败（HTTP 402）：DeepSeek 账户余额不足"
                    response != null -> "直连失败（HTTP ${response.code}）"
                    t != null -> "直连失败：${t.message}"
                    else -> "直连失败：无法连接 DeepSeek"
                }
                trySend(AiEvent.Error(msg))
                close()
            }
        }

        val source = EventSources.createFactory(client)
            .newEventSource(request, listener)
        awaitClose { source.cancel() }
    }

    /** 解析 OpenAI 流式 chunk：reasoning_content → Thinking，content → Delta。 */
    private fun parseDelta(data: String): AiEvent? {
        val obj = try {
            JsonParser.parseString(data).asJsonObject
        } catch (e: Exception) {
            return null
        }
        val choices = obj.getAsJsonArray("choices") ?: return null
        if (choices.size() == 0) return null
        val delta = choices[0].asJsonObject.getAsJsonObject("delta") ?: return null
        delta.get("reasoning_content")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotEmpty() }
            ?.let { return AiEvent.Thinking(it) }
        delta.get("content")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotEmpty() }
            ?.let { return AiEvent.Delta(it) }
        return null
    }
}
