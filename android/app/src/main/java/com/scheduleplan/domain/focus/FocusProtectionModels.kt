package com.scheduleplan.domain.focus

sealed interface FocusProtectionState {
    data object Off : FocusProtectionState
    data object Requesting : FocusProtectionState
    data object Pinned : FocusProtectionState
    data object Locked : FocusProtectionState
    data object DeviceLocked : FocusProtectionState
    data class Error(val message: String) : FocusProtectionState
}

val FocusProtectionState.isProtected: Boolean
    get() = this is FocusProtectionState.Pinned || this is FocusProtectionState.Locked

sealed interface FocusProtectionSignal {
    data class ProtectionObserved(
        val state: FocusProtectionState
    ) : FocusProtectionSignal

    data class HostStopped(
        val state: FocusProtectionState
    ) : FocusProtectionSignal

    data object HostResumed : FocusProtectionSignal
}
