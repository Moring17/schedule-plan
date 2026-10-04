package com.scheduleplan.ui.screens.partner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.BuildConfig
import com.scheduleplan.data.focus.FocusReviewContext
import com.scheduleplan.data.focus.FocusReviewContextProvider
import com.scheduleplan.data.focus.FocusReviewState
import com.scheduleplan.data.focus.FocusAnalysisContext
import com.scheduleplan.data.ai.OfflinePromptBuilder
import com.scheduleplan.data.prefs.AiDirectSettings
import com.scheduleplan.data.prefs.AiRouteMode
import com.scheduleplan.data.prefs.ThemePreferences
import com.scheduleplan.data.prefs.ThemeSettings
import com.scheduleplan.data.remote.AiEvent
import com.scheduleplan.data.repository.AiChatRepository
import com.scheduleplan.data.repository.AiFeaturesRepository
import com.scheduleplan.data.prefs.AiDirectPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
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
    private val offlinePromptBuilder: OfflinePromptBuilder,
    private val focusReviewProvider: FocusReviewContextProvider
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    /** 个性化设置（气泡透明度/思维链样式/头像框），聊天页直接跟随。 */
    val themeSettings: StateFlow<ThemeSettings> = themePreferences.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemeSettings())

    private var sendJob: Job? = null
    private var lastSentText: String? = null
    private var directSettings: AiDirectSettings = AiDirectSettings()
    private var reviewSessionId: Long? = null
    private var reviewJob: Job? = null

    /** Scope selection only prepares a draft; the existing send button is the sole trigger. */
    fun selectFocusAnalysis(context: FocusAnalysisContext) {
        if (sendJob?.isActive == true || _uiState.value.focusAnalysis == context) return
        context.validated()
        reviewJob?.cancel()
        reviewSessionId = null
        _uiState.update { it.copy(focusReview = null, focusAnalysis = context, focusToolNotice = null,
            input = "请先读取所选标签与日期范围的专注报告，再解释行为、计划和生理的独立可用状态、样本量与缺测。只讨论报告中的候选建议，不做因果或医学结论，不修改计划或标签。") }
    }

    /** Prepare a draft only. Room completion unlocks sending; it never triggers a request. */
    fun selectFocusReview(localSessionId: Long) {
        if (reviewSessionId == localSessionId || sendJob?.isActive == true) return
        reviewSessionId = localSessionId
        reviewJob?.cancel()
        _uiState.update { it.copy(focusReview = FocusReviewState(), focusAnalysis = null, focusToolNotice = null,
            input = "复盘本次专注：请先读取本次会话摘要，说明行为评分、数据质量和休息建议；缺失数据请明确说明，不修改计划或标签。") }
        reviewJob = viewModelScope.launch {
            focusReviewProvider.observe(localSessionId).collect { state ->
                _uiState.update { it.copy(focusReview = state) }
            }
        }
    }

    init {
        loadHistory()
        viewModelScope.launch {
            aiDirectPreferences.settings.collect { directSettings = it }
        }
        viewModelScope.launch {
            repository.observeMessages().collect { rows ->
                _uiState.update { st ->
                    val messages = rows.map {
                        ChatMessageUi(
                            id = it.id,
                            role = it.role,
                            content = it.content,
                            thinking = it.thinking,
                            createdAt = it.createdAt
                        )
                    }
                    val streamingPersisted = st.streaming?.let { active ->
                        rows.any {
                            it.role == "assistant" &&
                                it.content == active.content &&
                                it.thinking == active.thinking
                        }
                    } == true
                    st.copy(
                        messages = messages,
                        streaming = if (streamingPersisted) null else st.streaming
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
        if (!BuildConfig.BACKEND_ENABLED) return false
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

    /** 后端恢复后：清错误并安全补推离线历史（流式中不打断）。 */
    fun recoverConnection() {
        val state = _uiState.value
        if (state.connection == ChatConnection.STREAMING) return
        if (state.connection == ChatConnection.IDLE && state.error == null && !state.direct) return
        _uiState.update { it.copy(connection = ChatConnection.IDLE, direct = false, error = null) }
        viewModelScope.launch { repository.flushChatHistory() }
    }

    fun send() {
        if (sendJob?.isActive == true) return
        if (!_uiState.value.canSend) return
        val focusContext = _uiState.value.focusReview?.context
        val analysisContext = _uiState.value.focusAnalysis
        val text = _uiState.value.input.trim()
        if (text.isEmpty()) return
        lastSentText = text
        _uiState.update {
            it.copy(
                input = "",
                streaming = null,
                toolStatus = null,
                focusToolNotice = null,
                error = null,
                connection = ChatConnection.STREAMING,
                scrollTick = it.scrollTick + 1
            )
        }
        sendJob = viewModelScope.launch {
            try {
                // Focus MCP exists only on the authenticated backend, even in DIRECT/AUTO mode.
                val useDirect = focusContext == null && analysisContext == null && shouldGoDirect()
                _uiState.update { it.copy(direct = useDirect) }
                if (useDirect && !directSettings.usable) {
                    _uiState.update {
                        it.copy(
                            connection = ChatConnection.ERROR,
                            error = "${directSettings.provider.label} 直连配置不完整，请先在模型页填写 HTTPS 接口、模型名和 API Key",
                            input = lastSentText.orEmpty()
                        )
                    }
                    return@launch
                }
                if (useDirect) sendViaDirect(text) else sendViaBackend(text, focusContext, analysisContext)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(connection = ChatConnection.ERROR, toolStatus = null,
                    error = "回复中断，请检查连接后重新发送。", input = lastSentText.orEmpty()) }
            }
        }
    }

    /** 按模型页路由选择后端在线、手机直连或自动降级。 */
    private suspend fun shouldGoDirect(): Boolean = if (!BuildConfig.BACKEND_ENABLED) true else when (directSettings.routeMode) {
        AiRouteMode.BACKEND -> false
        AiRouteMode.DIRECT -> true
        AiRouteMode.AUTO -> directSettings.usable && !probeBackend()
    }

    private suspend fun sendViaBackend(text: String, focusContext: FocusReviewContext?, analysisContext: FocusAnalysisContext?) {
        repository.insertMessage(role = "user", content = text)
        val content = StringBuilder()
        val thinking = StringBuilder()
        repository.sendMessage(message = text, focusContext = focusContext, analysisContext = analysisContext).collect { event ->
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
                is AiEvent.ToolResult -> _uiState.update { it.withToolResult(event) }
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
        val failed = _uiState.value.connection == ChatConnection.ERROR
        val finalContent = content.toString()
        if (finalContent.isBlank()) {
            if (failed) {
                _uiState.update { it.copy(streaming = null, toolStatus = null) }
                return
            }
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
            uploaded = uploaded && !failed
        )
        _uiState.update {
            if (failed) {
                // 保留临时气泡，直到 Room 观察流发出刚落库的回复，避免界面闪烁或消失。
                it.copy(toolStatus = null)
            } else {
                it.copy(
                    streaming = null,
                    toolStatus = null,
                    connection = ChatConnection.IDLE
                )
            }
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
        "get_focus_session_summary" -> "正在读取本次专注摘要…"
        "get_focus_tag_report" -> "正在读取所选标签报告…"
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
