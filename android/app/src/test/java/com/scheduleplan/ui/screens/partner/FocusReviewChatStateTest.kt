package com.scheduleplan.ui.screens.partner

import com.scheduleplan.data.focus.FocusReviewContext
import com.scheduleplan.data.focus.FocusReviewState
import com.scheduleplan.data.remote.AiEvent
import org.junit.Assert.*
import org.junit.Test

class FocusReviewChatStateTest {
    @Test fun `unavailable review blocks sending and degradation survives streamed reply`() {
        val waiting = ChatUiState(input = "复盘", focusReview = FocusReviewState())
        assertFalse(waiting.canSend)
        val ready = waiting.copy(focusReview = FocusReviewState(FocusReviewContext(901,
            "00000000-0000-4000-8000-000000000001", "2026-10-02T00:00:00.000Z")))
        assertTrue(ready.canSend)
        val streaming = ready.copy(connection = ChatConnection.STREAMING, toolStatus = "正在读取")
            .withToolResult(AiEvent.ToolResult("get_focus_session_summary", false,
                "专注数据暂不可用（MCP_TIMEOUT），可继续普通对话"))
        assertFalse(streaming.canSend)
        assertNull(streaming.toolStatus)
        val done = streaming.copy(connection = ChatConnection.IDLE,
            streaming = ChatMessageUi(0, "assistant", "可以继续普通对话"))
        assertEquals("专注数据暂不可用（MCP_TIMEOUT），可继续普通对话", done.focusToolNotice)
        assertTrue(done.canSend)
        val failed = done.copy(connection = ChatConnection.ERROR, input = "复盘", error = "timeout")
        assertTrue(failed.canSend)
        assertEquals("复盘", failed.input)
    }
}
