package com.scheduleplan.domain.focus

sealed interface FocusCommand {
    data class Start(
        val planId: Long,
        val mainTagId: Long,
        val targetDurationSec: Long,
        val adviceId: Long? = null
    ) : FocusCommand

    data object Pause : FocusCommand
    data object Resume : FocusCommand
    data object Complete : FocusCommand
    data object End : FocusCommand

    data class BeginExclusion(
        val type: FocusEventType,
        val source: FocusEventSource,
        val reason: String? = null
    ) : FocusCommand

    data class EndExclusion(
        val type: FocusEventType
    ) : FocusCommand
}

sealed interface FocusCommandResult {
    data class Success(val snapshot: FocusSessionSnapshot) : FocusCommandResult
    data class NoChange(val snapshot: FocusSessionSnapshot) : FocusCommandResult

    data object ActiveSessionExists : FocusCommandResult
    data object NoActiveSession : FocusCommandResult
    data object PlanNotFound : FocusCommandResult
    data object PlanNotEligible : FocusCommandResult
    data object TagNotFound : FocusCommandResult
    data object InvalidDuration : FocusCommandResult
    data object InvalidTransition : FocusCommandResult
    data object InvalidEventType : FocusCommandResult
    data object InvalidTimestamp : FocusCommandResult
    data class PersistenceFailure(val message: String?) : FocusCommandResult
}
