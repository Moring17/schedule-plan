package com.scheduleplan.domain.focus

enum class FocusDurationOption(val presetMinutes: Int?) {
    MINUTES_25(25),
    MINUTES_45(45),
    MINUTES_60(60),
    CUSTOM(null)
}

data class FocusStartRequest(
    val planId: Long,
    val mainTagId: Long,
    val targetDurationSec: Long,
    val adviceId: Long? = null
)

sealed interface FocusConfigResult {
    data class Ready(val request: FocusStartRequest) : FocusConfigResult

    data object ActiveSessionExists : FocusConfigResult
    data object PlanRequired : FocusConfigResult
    data object PlanNotEligible : FocusConfigResult
    data object TagRequired : FocusConfigResult
    data object TagNotFound : FocusConfigResult
    data object InvalidDuration : FocusConfigResult
}
