package com.scheduleplan.ui.screens.partner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.ai.OfflinePromptBuilder
import com.scheduleplan.data.prefs.AiDirectSettings
import com.scheduleplan.data.remote.AiEvent
import com.scheduleplan.data.repository.AiChatRepository
import com.scheduleplan.data.repository.AiFeaturesRepository
import com.scheduleplan.data.prefs.AiDirectPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import javax.inject.Inject

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val repository: AiChatRepository,
    private val aiFeaturesRepository: AiFeaturesRepository,
    private val aiDirectPreferences: AiDirectPreferences,
    private val offlinePromptBuilder: OfflinePromptBuilder
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private var sendJob: Job? = null
    private var lastSentText: String? = null
    private var directSettings: AiDirectSettings = AiDirectSettings()

    init {
        loadHistory()
        viewModelScope.launch {
            aiDirectPreferences.settings.collect { directSettings = it }
        }
        viewModelScope.launch {
            repository.observeMessages().collect { rows ->
                _uiState.update { st ->
                    st.copy(
                        messages = rows.map {
                            ChatMessageUi(
                                id = it.id,
                                role = it.role,
                                content = it.content,
                                thinking = it.thinking
                            )
                        }
                    )
                }
            }
        }
    }

    fun onInputChange(text: String) {
        _uiState.update { it.copy(input = text) }
    }

    fun loadHistory() {
        viewModelScope.launch {
            repository.loadRecent()
        }
    }

    /** 后端存活探测（心跳状态接口含 DB 查询）。 */
    suspend fun backendHealthy(): Boolean = aiFeaturesRepository.isBackendHealthy()

    /** 后端恢复后：清错误、回到在线、重拉历史（流式中不打断）；顺手补录离线直连消息。 */
    fun recoverConnection() {
        val state = _uiState.value
        if (state.connection == ChatConnection.STREAMING) return
        if (state.connection == ChatConnection.IDLE && state.error == null && !state.direct) return
        _uiState.update { it.copy(connection = ChatConnection.IDLE, direct = false, error = null) }
        viewModelScope.launch { repository.flushChatHistory() }
        loadHistory()
    }

    fun send() {
        if (sendJob?.isActive == true) return
        val text = _uiState.value.input.trim()
        if (text.isEmpty()) return
        lastSentText = text
        _uiState.update {
            it.copy(
                input = "",
                streaming = null,
                toolStatus = null,
                error = null,
                connection = ChatConnection.STREAMING,
                scrollTick = it.scrollTick + 1
            )
        }
        sendJob = viewModelScope.launch {
            val useDirect = shouldGoDirect()
            _uiState.update { it.copy(direct = useDirect) }
            if (useDirect) {
                sendViaDirect(text)
            } else {
                sendViaBackend(text)
            }
        }
    }

    /**
     * 是否走离线直连：开关打开 + 填了 Key + 后端 3 秒内探不通。
     * 探测失败（PC 关机/断网）不阻塞发送。
     */
    private suspend fun shouldGoDirect(): Boolean {
        if (!directSettings.usable) return false
        return !runCatching {
            withTimeout(3000) { aiFeaturesRepository.isBackendHealthy() }
        }.getOrDefault(false)
    }

    private suspend fun sendViaBackend(text: String) {
        repository.insertMessage(role = "user", content = text)
        val content = StringBuilder()
        val thinking = StringBuilder()
        repository.sendMessage(message = text).collect { event ->
            when (event) {
                is AiEvent.Thinking -> {
                    thinking.append(event.text)
                    updateStreaming(content.toString(), thinking.toString())
                }
                is AiEvent.Delta -> {
                    content.append(event.text)
                    updateStreaming(content.toString(), thinking.toString())
                }
                is AiEvent.Tool -> {
                    _uiState.update { it.copy(toolStatus = toolLabel(event.name)) }
                }
                is AiEvent.ToolResult -> Unit
                is AiEvent.Done -> Unit
                is AiEvent.Error -> {
                    _uiState.update {
                        it.copy(
                            connection = ChatConnection.ERROR,
                            error = event.message,
                            toolStatus = null,
                            input = lastSentText.orEmpty()
                        )
                    }
                    return@collect
                }
            }
        }
        finishStreaming(content, thinking, uploaded = true)
    }

    private suspend fun sendViaDirect(text: String) {
        val systemPrompt = try {
            offlinePromptBuilder.build()
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    connection = ChatConnection.ERROR,
                    error = "离线上下文组装失败：${e.message}",
                    input = lastSentText.orEmpty()
                )
            }
            return
        }
        val content = StringBuilder()
        val thinking = StringBuilder()
        // 先取历史快照再落本地，刚发的这条只经 message 参数发给模型一次
        val history = repository.recentTurns()
        repository.insertMessage(role = "user", content = text, uploaded = false)
        repository.sendDirect(
            settings = directSettings,
            systemPrompt = systemPrompt,
            history = history,
            message = text
        ).collect { event ->
            when (event) {
                is AiEvent.Thinking -> {
                    thinking.append(event.text)
                    updateStreaming(content.toString(), thinking.toString())
                }
                is AiEvent.Delta -> {
                    content.append(event.text)
                    updateStreaming(content.toString(), thinking.toString())
                }
                is AiEvent.Error -> {
                    _uiState.update {
                        it.copy(
                            connection = ChatConnection.ERROR,
                            error = event.message,
                            toolStatus = null,
                            input = lastSentText.orEmpty()
                        )
                    }
                    return@collect
                }
                else -> Unit
            }
        }
        finishStreaming(content, thinking, uploaded = false)
    }

    private suspend fun finishStreaming(content: StringBuilder, thinking: StringBuilder, uploaded: Boolean) {
        val finalContent = content.toString()
        if (finalContent.isNotBlank()) {
            repository.insertMessage(
                role = "assistant",
                content = finalContent,
                thinking = thinking.toString().ifBlank { null },
                uploaded = uploaded
            )
        }
        _uiState.update {
            it.copy(
                streaming = null,
                toolStatus = null,
                connection = ChatConnection.IDLE
            )
        }
    }

    private fun updateStreaming(content: String, thinking: String) {
        _uiState.update {
            it.copy(
                streaming = ChatMessageUi(
                    id = 0,
                    role = "assistant",
                    content = content,
                    thinking = thinking.ifBlank { null }
                ),
                toolStatus = null
            )
        }
    }

    private fun toolLabel(name: String): String = when (name) {
        "list_plans" -> "正在查看计划…"
        "create_plan" -> "正在安排计划…"
        "complete_plan" -> "正在完成计划…"
        "add_cal_event" -> "正在记日历…"
        "set_mood" -> "正在记心情…"
        "write_story" -> "正在写日记…"
        "read_whispers" -> "正在看悄悄话…"
        "write_whisper" -> "正在写悄悄话…"
        "remember" -> "正在记住…"
        "retrieve_memories" -> "正在回忆…"
        "check_heartbeat_quota" -> "正在看心跳…"
        else -> "正在处理…"
    }
}
