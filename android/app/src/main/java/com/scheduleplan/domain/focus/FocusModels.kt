package com.scheduleplan.domain.focus

enum class FocusSessionStatus {
    FOCUSING,
    PAUSED,
    COMPLETED,
    ENDED
}

enum class FocusSessionResult {
    COMPLETED,
    ENDED_EARLY
}

enum class FocusEventType {
    SESSION_STARTED,
    MANUAL_PAUSE,
    SUGGESTED_BREAK,
    ABNORMAL_EXIT,
    SYSTEM_INTERRUPTION,
    SESSION_COMPLETED,
    SESSION_ENDED;

    val excludesFocusTime: Boolean
        get() = this in EXCLUSION_TYPES

    companion object {
        val EXCLUSION_TYPES: Set<FocusEventType> = setOf(
            MANUAL_PAUSE,
            SUGGESTED_BREAK,
            ABNORMAL_EXIT,
            SYSTEM_INTERRUPTION
        )

        val EXTERNAL_EXCLUSION_TYPES: Set<FocusEventType> = setOf(
            SUGGESTED_BREAK,
            ABNORMAL_EXIT,
            SYSTEM_INTERRUPTION
        )
    }
}

enum class FocusEventSource {
    USER,
    SYSTEM,
    APP,
    LOCAL_ALGORITHM
}

data class FocusSession(
    val id: Long = 0,
    val planId: Long?,
    val planTitleSnapshot: String,
    val mainTagId: Long?,
    val mainTagNameSnapshot: String,
    val plannedStartAt: Long?,
    val targetDurationSec: Long,
    val startedAt: Long,
    val endedAt: Long? = null,
    val status: FocusSessionStatus,
    val result: FocusSessionResult? = null,
    val createdAt: Long,
    val updatedAt: Long
) {
    val startDeviationMillis: Long?
        get() = plannedStartAt?.let { startedAt - it }

    val isActive: Boolean
        get() = status == FocusSessionStatus.FOCUSING || status == FocusSessionStatus.PAUSED
}

data class FocusEvent(
    val id: Long = 0,
    val sessionId: Long = 0,
    val type: FocusEventType,
    val source: FocusEventSource,
    val startedAt: Long,
    val endedAt: Long? = null,
    val reason: String? = null
) {
    val isOpen: Boolean
        get() = endedAt == null
}

data class FocusSessionSnapshot(
    val session: FocusSession,
    val events: List<FocusEvent>
) {
    fun effectiveFocusDurationMillis(atMillis: Long): Long =
        FocusDurationCalculator.effectiveFocusDurationMillis(this, atMillis)

    fun timeProgress(atMillis: Long): FocusTimeProgress {
        val elapsedMillis = effectiveFocusDurationMillis(atMillis)
        val targetMillis = session.targetDurationSec.coerceAtLeast(0L) * 1_000L
        val hasReachedTarget = elapsedMillis >= targetMillis
        return FocusTimeProgress(
            elapsedMillis = elapsedMillis,
            targetMillis = targetMillis,
            targetProgress = if (targetMillis == 0L) {
                1f
            } else {
                (elapsedMillis.toDouble() / targetMillis).coerceIn(0.0, 1.0).toFloat()
            },
            hasReachedTarget = hasReachedTarget,
            overtimeMillis = (elapsedMillis - targetMillis).coerceAtLeast(0L)
        )
    }
}

data class FocusTimeProgress(
    val elapsedMillis: Long,
    val targetMillis: Long,
    val targetProgress: Float,
    val hasReachedTarget: Boolean,
    val overtimeMillis: Long
)
