package com.scheduleplan.ui.screens.partner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.ai.OfflinePromptBuilder
import com.scheduleplan.data.prefs.AiDirectSettings
import com.scheduleplan.data.prefs.ThemePreferences
import com.scheduleplan.data.prefs.ThemeSettings
import com.scheduleplan.data.remote.AiEvent
import com.scheduleplan.data.repository.AiChatRepository
import com.scheduleplan.data.repository.AiFeaturesRepository
import com.scheduleplan.data.prefs.AiDirectPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import javax.inject.Inject

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val repository: AiChatRepository,
    private val aiFeaturesRepository: AiFeaturesRepository,
    private val aiDirectPreferences: AiDirectPreferences,
    themePreferences: ThemePreferences,
    private val offlinePromptBuilder: OfflinePromptBuilder
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    /** 个性化设置（气泡透明度/思维链样式/头像框），聊天页直接跟随。 */
    val themeSettings: StateFlow<ThemeSettings> = themePreferences.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemeSettings())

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
                android.util.Log.d("ChatFlow", "observeMessages emitted size=${rows.size}")
                _uiState.update { st ->
                    st.copy(
                        messages = rows.map {
                            ChatMessageUi(
                                id = it.id,
                                role = it.role,
                                content = it.content,
                                thinking = it.thinking,
                                createdAt = it.createdAt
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
        // 流式进行中绝不重拉历史：clearSession 会把刚发的消息一起清掉
        if (_uiState.value.connection == ChatConnection.STREAMING) return
        viewModelScope.launch {
            repository.loadRecent()
        }
    }

    /** 后端存活探测（心跳状态接口含 DB 查询）。15 秒内复用结果——发送前不重复等待，
     *  自愈循环的探测结果直接共享（后端关机时发送不再每次干等 3 秒）。 */
    private var lastProbeAt = 0L
    private var lastBackendUp = false

    private suspend fun probeBackend(): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastProbeAt < 15_000L) return lastBackendUp
        val up = runCatching {
            withTimeout(800) { aiFeaturesRepository.isBackendHealthy() }
        }.getOrDefault(false)
        lastProbeAt = now
        lastBackendUp = up
        return up
    }

    suspend fun backendHealthy(): Boolean = probeBackend()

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
            val tProbe0 = System.currentTimeMillis()
            val useDirect = shouldGoDirect()
            android.util.Log.d(
                "ChatFlow",
                "send useDirect=$useDirect probeMs=${System.currentTimeMillis() - tProbe0} text=$text"
            )
            _uiState.update { it.copy(direct = useDirect) }
            if (useDirect) {
                sendViaDirect(text)
            } else {
                sendViaBackend(text)
            }
            android.util.Log.d("ChatFlow", "send finished")
        }
    }

    /**
     * 是否走离线直连：开关打开 + 填了 Key + 后端 3 秒内探不通。
     * 探测失败（PC 关机/断网）不阻塞发送。
     */
    private suspend fun shouldGoDirect(): Boolean {
        if (!directSettings.usable) {
            android.util.Log.d("ChatFlow", "direct disabled, go backend")
            return false
        }
        // 探测走 probeBackend 缓存：后端离线时最多 800ms 判定，不再每次等 3 秒
        return !probeBackend()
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
                    android.util.Log.d("ChatFlow", "backend SSE error: ${event.message}")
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
        val t0 = System.currentTimeMillis()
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
        val t1 = System.currentTimeMillis()
        android.util.Log.d("ChatFlow", "direct prompt build ms=${t1 - t0}")
        val content = StringBuilder()
        val thinking = StringBuilder()
        // 先取历史快照再落本地，刚发的这条只经 message 参数发给模型一次
        val history = repository.recentTurns()
        val t2 = System.currentTimeMillis()
        android.util.Log.d("ChatFlow", "direct history ms=${t2 - t1} turns=${history.size}")
        repository.insertMessage(role = "user", content = text, uploaded = false)
        var firstEventAt = 0L
        repository.sendDirect(
            settings = directSettings,
            systemPrompt = systemPrompt,
            history = history,
            message = text
        ).collect { event ->
            if (firstEventAt == 0L && event is AiEvent.Thinking) {
                firstEventAt = System.currentTimeMillis()
                android.util.Log.d("ChatFlow", "direct first thinking ms=${firstEventAt - t2}")
            }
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
        // 错误分支已经设置了提示与状态：保留真实错误，只清理流式气泡
        if (_uiState.value.connection == ChatConnection.ERROR) {
            _uiState.update { it.copy(streaming = null, toolStatus = null) }
            return
        }
        val finalContent = content.toString()
        android.util.Log.d("ChatFlow", "finishStreaming len=${finalContent.length} uploaded=$uploaded")
        if (finalContent.isBlank()) {
            // 流结束但一个字都没收到：按失败处理，绝不无声吞掉
            _uiState.update {
                it.copy(
                    connection = ChatConnection.ERROR,
                    error = "回复中断了（没收到内容）——点这里重试或重新发送",
                    toolStatus = null,
                    input = lastSentText.orEmpty()
                )
            }
            return
        }
        repository.insertMessage(
            role = "assistant",
            content = finalContent,
            thinking = thinking.toString().ifBlank { null },
            uploaded = uploaded
        )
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
                    thinking = thinking.ifBlank { null },
                    createdAt = System.currentTimeMillis()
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
        "note_trivia" -> "正在记小本本…"
        "retrieve_memories" -> "正在回忆…"
        "check_heartbeat_quota" -> "正在看心跳…"
        else -> "正在处理…"
    }
}
