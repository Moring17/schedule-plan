package com.scheduleplan.data.remote

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.scheduleplan.data.ai.DirectTools
import com.scheduleplan.data.prefs.AiDirectSettings
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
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

/** 单轮流式事件的内部表示（工具调用按 index 聚合后的完整形态）。 */
internal sealed class RoundEvent {
    data class Thinking(val text: String) : RoundEvent()
    data class Delta(val text: String) : RoundEvent()
    data class ToolCall(val index: Int, val id: String, val name: String, val arguments: String) : RoundEvent()
    data class Finish(val reason: String) : RoundEvent()
    data class Error(val message: String) : RoundEvent()
}

internal data class ToolCallAcc(
    var id: String = "",
    var name: String = "",
    val arguments: StringBuilder = StringBuilder()
)

/**
 * 手机直连：App 调用所选 OpenAI 兼容供应商（/chat/completions，SSE）。
 * 产出与 AiChatClient 相同的 AiEvent 流，ViewModel 无感切换。
 * 带本地计划工具循环：finish_reason=tool_calls 时本地执行后回填继续，上限 4 轮。
 */
@Singleton
class DirectChatClient @Inject constructor(
    okHttpClient: OkHttpClient,
    private val directTools: DirectTools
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
    ): Flow<AiEvent> = flow {
        val messages: MutableList<Map<String, Any?>> = mutableListOf(
            mapOf("role" to "system", "content" to systemPrompt)
        )
        history.forEach { messages.add(mapOf("role" to it.role, "content" to it.content)) }
        messages.add(mapOf("role" to "user", "content" to message))

        var rounds = 0
        while (rounds < MAX_TOOL_ROUNDS) {
            rounds++
            var failed = false
            var finishReason: String? = null
            val toolCalls = LinkedHashMap<Int, ToolCallAcc>()

            streamRound(messages, settings).collect { ev ->
                when (ev) {
                    is RoundEvent.Thinking -> emit(AiEvent.Thinking(ev.text))
                    is RoundEvent.Delta -> emit(AiEvent.Delta(ev.text))
                    is RoundEvent.ToolCall -> {
                        val acc = toolCalls.getOrPut(ev.index) { ToolCallAcc() }
                        if (ev.id.isNotEmpty()) acc.id = ev.id
                        if (ev.name.isNotEmpty()) acc.name = ev.name
                        acc.arguments.append(ev.arguments)
                    }
                    is RoundEvent.Finish -> finishReason = ev.reason
                    is RoundEvent.Error -> {
                        emit(AiEvent.Error(ev.message))
                        failed = true
                    }
                }
            }
            if (failed) return@flow

            if (finishReason == "tool_calls" && toolCalls.isNotEmpty()) {
                messages.add(
                    mapOf(
                        "role" to "assistant",
                        "content" to "",
                        "tool_calls" to toolCalls.values.map { acc ->
                            mapOf(
                                "id" to acc.id,
                                "type" to "function",
                                "function" to mapOf("name" to acc.name, "arguments" to acc.arguments.toString())
                            )
                        }
                    )
                )
                for (acc in toolCalls.values) {
                    emit(AiEvent.Tool(acc.name, acc.arguments.toString()))
                    val (ok, summary) = directTools.execute(acc.name, acc.arguments.toString())
                    emit(AiEvent.ToolResult(acc.name, ok, summary))
                    messages.add(
                        mapOf("role" to "tool", "tool_call_id" to acc.id, "content" to summary)
                    )
                }
                continue
            }
            break
        }
        emit(AiEvent.Done(0L))
    }

    /** 单轮 SSE：发请求并解析 delta/tool_calls/finish。缓冲无限，事件绝不允许被静默丢弃。 */
    private fun streamRound(
        messages: List<Map<String, Any?>>,
        settings: AiDirectSettings
    ): Flow<RoundEvent> = callbackFlow {
        val payload = mutableMapOf<String, Any?>(
            "model" to settings.model,
            "messages" to messages,
            "stream" to true,
            "tools" to directTools.schemas
        )
        if (settings.provider.storedValue == "deepseek") {
            // DeepSeek 直连保持思维链输出；GLM/GPT 不发送供应商不通用的参数。
            payload["reasoning_effort"] = "medium"
        }
        val body = gson.toJson(payload).toRequestBody("application/json".toMediaType())

        val request = Request.Builder()
            .url(settings.chatCompletionsUrl)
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
                    close()
                    return
                }
                parseChunk(data).forEach { trySendBlocking(it) }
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
                    response?.code == 401 -> "${settings.provider.label} 直连失败（HTTP 401）：API Key 不正确"
                    response?.code == 402 -> "${settings.provider.label} 直连失败（HTTP 402）：账户余额不足"
                    response != null -> "${settings.provider.label} 直连失败（HTTP ${response.code}）"
                    t != null -> "${settings.provider.label} 直连失败：${t.message}"
                    else -> "${settings.provider.label} 直连失败：无法连接模型服务"
                }
                trySendBlocking(RoundEvent.Error(msg))
                close()
            }
        }

        val source = EventSources.createFactory(client)
            .newEventSource(request, listener)
        awaitClose { source.cancel() }
    }.buffer(capacity = kotlinx.coroutines.channels.Channel.UNLIMITED)

    private fun parseChunk(data: String): List<RoundEvent> {
        val obj = try {
            JsonParser.parseString(data).asJsonObject
        } catch (e: Exception) {
            return emptyList()
        }
        val choices = obj.getAsJsonArray("choices") ?: return emptyList()
        if (choices.size() == 0) return emptyList()
        val choice = choices[0].asJsonObject
        val events = mutableListOf<RoundEvent>()
        val delta = choice.getAsJsonObject("delta")
        if (delta != null) {
            delta.get("reasoning_content")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotEmpty() }
                ?.let { events.add(RoundEvent.Thinking(it)) }
            delta.get("content")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotEmpty() }
                ?.let { events.add(RoundEvent.Delta(it)) }
            val calls = delta.getAsJsonArray("tool_calls")
            if (calls != null) {
                for (element in calls) {
                    val tc = element.asJsonObject
                    val fn = tc.getAsJsonObject("function")
                    events.add(
                        RoundEvent.ToolCall(
                            index = tc.get("index")?.asInt ?: 0,
                            id = tc.get("id")?.takeIf { it.isJsonPrimitive }?.asString ?: "",
                            name = fn?.get("name")?.takeIf { it.isJsonPrimitive }?.asString ?: "",
                            arguments = fn?.get("arguments")?.takeIf { it.isJsonPrimitive }?.asString ?: ""
                        )
                    )
                }
            }
        }
        choice.get("finish_reason")?.takeIf { it.isJsonPrimitive && !it.asString.isNullOrBlank() }
            ?.let { events.add(RoundEvent.Finish(it.asString)) }
        return events
    }

    private companion object {
        const val MAX_TOOL_ROUNDS = 4
    }
}
