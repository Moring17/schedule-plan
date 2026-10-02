package com.scheduleplan.ui.screens.partner

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.scheduleplan.data.focus.FocusReviewContext
import com.scheduleplan.data.focus.FocusReviewState
import com.scheduleplan.data.prefs.ThemeSettings
import com.scheduleplan.data.remote.AiEvent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Synthetic UI state only; never creates an App DB, reads keys or connects a backend. */
class FocusReviewChatScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun waitingDisablesSendAndDegradationRemainsAfterReply() {
        val state = mutableStateOf(ChatUiState(input = "复盘本次专注",
            focusReview = FocusReviewState(message = "正在等待本次专注同步完成")))
        var sends = 0
        compose.setContent {
            MaterialTheme { ChatContent(state.value, ThemeSettings(), {}, { sends++ }) }
        }
        compose.onNodeWithText("正在等待本次专注同步完成").assertIsDisplayed()
        compose.onNodeWithContentDescription("发送").assertIsNotEnabled()
        compose.runOnIdle {
            state.value = state.value.copy(focusReview = FocusReviewState(FocusReviewContext(901,
                "00000000-0000-4000-8000-000000000001", "2026-10-02T00:00:00.000Z"), "只读复盘"))
        }
        compose.onNodeWithContentDescription("发送").assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(1, sends)
            state.value = state.value.withToolResult(AiEvent.ToolResult("get_focus_session_summary", false,
                "专注数据暂不可用（MCP_TIMEOUT）")).copy(connection = ChatConnection.ERROR,
                error = "timeout", streaming = ChatMessageUi(0, "assistant", "保留普通回复"))
        }
        compose.onNodeWithText("专注数据暂不可用（MCP_TIMEOUT）").assertIsDisplayed()
        compose.onNodeWithText("保留普通回复").assertIsDisplayed()
        compose.onNodeWithContentDescription("发送").assertIsEnabled()
    }
}
