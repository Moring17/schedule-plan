package com.scheduleplan.domain.focus

object FocusProtectionEventPolicy {
    fun commandsFor(
        snapshot: FocusSessionSnapshot,
        signal: FocusProtectionSignal
    ): List<FocusCommand> {
        if (!snapshot.session.isActive) return emptyList()

        return when (signal) {
            is FocusProtectionSignal.ProtectionObserved -> when {
                signal.state.isProtected -> listOf(
                    FocusCommand.EndExclusion(FocusEventType.ABNORMAL_EXIT)
                )
                signal.state is FocusProtectionState.Off ||
                    signal.state is FocusProtectionState.Error -> listOf(
                        FocusCommand.BeginExclusion(
                            type = FocusEventType.ABNORMAL_EXIT,
                            source = FocusEventSource.SYSTEM,
                            reason = "screen_pinning_released"
                        )
                    )
                else -> emptyList()
            }

            is FocusProtectionSignal.HostStopped -> when {
                signal.state.isProtected || signal.state is FocusProtectionState.DeviceLocked ->
                    listOf(
                        FocusCommand.BeginExclusion(
                            type = FocusEventType.SYSTEM_INTERRUPTION,
                            source = FocusEventSource.SYSTEM,
                            reason = "focus_host_stopped"
                        )
                    )
                signal.state is FocusProtectionState.Off ||
                    signal.state is FocusProtectionState.Error -> listOf(
                        FocusCommand.BeginExclusion(
                            type = FocusEventType.ABNORMAL_EXIT,
                            source = FocusEventSource.SYSTEM,
                            reason = "screen_pinning_released"
                        )
                    )
                else -> emptyList()
            }

            FocusProtectionSignal.HostResumed -> listOf(
                FocusCommand.EndExclusion(FocusEventType.SYSTEM_INTERRUPTION)
            )
        }
    }
}
