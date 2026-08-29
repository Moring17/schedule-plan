package com.scheduleplan.ui.screens.partner

data class ChatMessageUi(
    val id: Long,
    val role: String,
    val content: String,
    val thinking: String? = null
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
    /** 每次发送 +1，聊天页据此强制滚到底部（发消息后让用户立刻看到自己的话）。 */
    val scrollTick: Int = 0
)
