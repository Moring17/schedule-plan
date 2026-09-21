package com.scheduleplan.ui.focus

import com.scheduleplan.domain.focus.FocusProtectionState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull

interface FocusProtectionController {
    val state: StateFlow<FocusProtectionState>

    fun requestEnter()
    fun release()
    fun refresh()
    fun onHostResumed()
    fun setImmersive(enabled: Boolean)
}

suspend fun FocusProtectionController.requestEnterAndAwaitResult(
    timeoutMillis: Long = PROTECTION_REQUEST_TIMEOUT_MILLIS,
    pollIntervalMillis: Long = PROTECTION_REQUEST_POLL_INTERVAL_MILLIS
): FocusProtectionState {
    requestEnter()
    return withTimeoutOrNull(timeoutMillis) {
        while (state.value is FocusProtectionState.Requesting) {
            refresh()
            if (state.value is FocusProtectionState.Requesting) {
                delay(pollIntervalMillis)
            }
        }
        state.value
    } ?: FocusProtectionState.Error("未进入屏幕固定，请确认系统设置后重试")
}

private const val PROTECTION_REQUEST_TIMEOUT_MILLIS = 15_000L
private const val PROTECTION_REQUEST_POLL_INTERVAL_MILLIS = 100L
