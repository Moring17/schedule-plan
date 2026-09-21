package com.scheduleplan.ui.focus

import com.scheduleplan.domain.focus.FocusProtectionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class FocusProtectionControllerTest {
    @Test
    fun `request observes screen pinning confirmed after asynchronous refresh`() = runTest {
        val controller = DelayedConfirmationFocusProtectionController()

        val result = controller.requestEnterAndAwaitResult(
            timeoutMillis = 1_000L,
            pollIntervalMillis = 10L
        )

        assertEquals(FocusProtectionState.Pinned, result)
    }
}

private class DelayedConfirmationFocusProtectionController : FocusProtectionController {
    private val mutableState = MutableStateFlow<FocusProtectionState>(FocusProtectionState.Off)
    private var refreshCount = 0

    override val state: StateFlow<FocusProtectionState> = mutableState

    override fun requestEnter() {
        mutableState.value = FocusProtectionState.Requesting
    }

    override fun refresh() {
        refreshCount += 1
        if (refreshCount >= 2) {
            mutableState.value = FocusProtectionState.Pinned
        }
    }

    override fun release() = Unit

    override fun onHostResumed() = Unit

    override fun setImmersive(enabled: Boolean) = Unit
}
