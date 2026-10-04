package com.scheduleplan.ui.screens.partner

import com.scheduleplan.data.focus.FocusReviewState
import com.scheduleplan.data.remote.AiEvent

data class ChatMessageUi(
    val id: Long,
    val role: String,
    val content: String,
    val thinking: String? = null,
    /** 消息时间（epoch ms，UTC 基准）。本地直连/在线=创建时刻；服务端历史=按 UTC 解析的落库时间。 */
    val createdAt: Long = 0L
)

enum class ChatConnection {
    IDLE,
    STREAMING,
    ERROR
}

data class ChatUiState(
    val messages: List<ChatMessageUi> = emptyList(),
    val streaming: ChatMessageUi? = null,
    val toolStatus: String? = null,
    val connection: ChatConnection = ChatConnection.IDLE,
    val direct: Boolean = false,
    val error: String? = null,
    val input: String = "",
    val focusReview: FocusReviewState? = null,
    val focusAnalysis: com.scheduleplan.data.focus.FocusAnalysisContext? = null,
    val focusToolNotice: String? = null,
    /** 每次发送 +1，聊天页据此强制滚到底部（发消息后让用户立刻看到自己的话）。 */
    val scrollTick: Int = 0
) {
    val canSend: Boolean get() = connection != ChatConnection.STREAMING &&
        input.isNotBlank() && (focusReview == null || focusReview.context != null)

    fun withToolResult(event: AiEvent.ToolResult): ChatUiState =
        if (event.name in setOf("get_focus_session_summary", "get_focus_tag_report")) copy(
            toolStatus = null,
            focusToolNotice = event.summary.ifBlank {
                if (event.ok) "专注摘要已读取" else "专注数据暂不可用，请勿推断缺失数据。"
            }
        ) else this
}
