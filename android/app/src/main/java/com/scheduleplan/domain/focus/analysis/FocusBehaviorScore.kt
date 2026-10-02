package com.scheduleplan.domain.focus.analysis

import com.scheduleplan.domain.focus.FocusEvent
import com.scheduleplan.domain.focus.FocusEventType
import com.scheduleplan.domain.focus.FocusSessionResult
import com.scheduleplan.domain.focus.FocusSessionSnapshot

sealed interface FocusBehaviorScoreResult {
    val totalDurationMillis: Long
    val evaluableDurationMillis: Long
    val effectiveDurationMillis: Long
    val longestContinuousDurationMillis: Long
    val abnormalExitDurationMillis: Long
    val abnormalExitCount: Int
    val targetAchievementRate: Double?
    val startDeviationMillis: Long?
    val sessionResult: FocusSessionResult?

    data class Scored(
        override val totalDurationMillis: Long,
        override val evaluableDurationMillis: Long,
        override val effectiveDurationMillis: Long,
        override val longestContinuousDurationMillis: Long,
        override val abnormalExitDurationMillis: Long,
        override val abnormalExitCount: Int,
        override val targetAchievementRate: Double?,
        override val startDeviationMillis: Long?,
        override val sessionResult: FocusSessionResult?,
        val effectiveRateScore: Double,
        val continuityScore: Double,
        val distractionControlScore: Double,
        val totalScore: Double
    ) : FocusBehaviorScoreResult

    data class InsufficientDuration(
        override val totalDurationMillis: Long,
        override val evaluableDurationMillis: Long,
        override val effectiveDurationMillis: Long,
        override val longestContinuousDurationMillis: Long,
        override val abnormalExitDurationMillis: Long,
        override val abnormalExitCount: Int,
        override val targetAchievementRate: Double?,
        override val startDeviationMillis: Long?,
        override val sessionResult: FocusSessionResult?
    ) : FocusBehaviorScoreResult
}

object FocusBehaviorScore {
    const val ALGORITHM_VERSION = "m8d-d1-behavior-v1"
    private const val MIN_EVALUABLE_DURATION_MILLIS = 5 * 60_000L

    fun calculate(
        snapshot: FocusSessionSnapshot,
        atMillis: Long
    ): FocusBehaviorScoreResult {
        val session = snapshot.session
        val sessionEnd = (session.endedAt ?: atMillis).coerceAtLeast(session.startedAt)
        val sessionRange = FocusInterval(session.startedAt, sessionEnd)
        val totalDuration = sessionRange.durationMillis
        val neutral = intervals(
            events = snapshot.events.filter { it.type in NEUTRAL_TYPES },
            sessionRange = sessionRange
        )
        val chargeable = intervals(
            events = snapshot.events.filter {
                it.type.excludesFocusTime && it.type !in NEUTRAL_TYPES
            },
            sessionRange = sessionRange
        )
        val abnormal = intervals(
            events = snapshot.events.filter { it.type == FocusEventType.ABNORMAL_EXIT },
            sessionRange = sessionRange
        )
        val evaluableDuration = totalDuration - FocusIntervalMath.totalDuration(neutral)
        val chargeableDuration = FocusIntervalMath.durationOutside(chargeable, neutral)
        val effectiveDuration = (evaluableDuration - chargeableDuration).coerceAtLeast(0L)
        val longestContinuous = FocusIntervalMath.longestIncludedDuration(
            range = sessionRange,
            neutral = neutral,
            chargeable = chargeable
        )
        val abnormalDuration = FocusIntervalMath.durationOutside(abnormal, neutral)
        val abnormalCount = snapshot.events.count { event ->
            event.type == FocusEventType.ABNORMAL_EXIT &&
                eventInterval(event, sessionRange)?.let { interval ->
                    FocusIntervalMath.durationOutside(listOf(interval), neutral) > 0L
                } == true
        }
        val targetDurationMillis = session.targetDurationSec.coerceAtLeast(0L) * 1_000L
        val targetAchievementRate = if (targetDurationMillis == 0L) {
            null
        } else {
            effectiveDuration.toDouble() / targetDurationMillis
        }
        val common = CommonFacts(
            totalDurationMillis = totalDuration,
            evaluableDurationMillis = evaluableDuration,
            effectiveDurationMillis = effectiveDuration,
            longestContinuousDurationMillis = longestContinuous,
            abnormalExitDurationMillis = abnormalDuration,
            abnormalExitCount = abnormalCount,
            targetAchievementRate = targetAchievementRate,
            startDeviationMillis = session.startDeviationMillis,
            sessionResult = session.result
        )

        if (evaluableDuration < MIN_EVALUABLE_DURATION_MILLIS) {
            return common.insufficient()
        }

        val effectiveRateScore: Double
        val continuityScore: Double
        val distractionControlScore: Double
        if (effectiveDuration == 0L) {
            effectiveRateScore = 0.0
            continuityScore = 0.0
            distractionControlScore = 0.0
        } else {
            effectiveRateScore = percentage(effectiveDuration, evaluableDuration)
            continuityScore = percentage(longestContinuous, effectiveDuration)
            distractionControlScore = (
                100.0 -
                    minOf(60.0, percentage(abnormalDuration, evaluableDuration)) -
                    minOf(40.0, abnormalCount * 10.0)
                ).coerceIn(0.0, 100.0)
        }
        return common.scored(
            effectiveRateScore = effectiveRateScore,
            continuityScore = continuityScore,
            distractionControlScore = distractionControlScore,
            totalScore = (
                effectiveRateScore * 0.40 +
                    continuityScore * 0.30 +
                    distractionControlScore * 0.30
                ).coerceIn(0.0, 100.0)
        )
    }

    private fun intervals(
        events: List<FocusEvent>,
        sessionRange: FocusInterval
    ): List<FocusInterval> = FocusIntervalMath.clipAndMerge(
        intervals = events.mapNotNull { eventInterval(it, sessionRange) },
        range = sessionRange
    )

    private fun eventInterval(
        event: FocusEvent,
        sessionRange: FocusInterval
    ): FocusInterval? {
        val end = event.endedAt ?: sessionRange.endedAtMillis
        return if (end > event.startedAt) {
            FocusInterval(event.startedAt, end)
        } else {
            null
        }
    }

    private fun percentage(numerator: Long, denominator: Long): Double =
        if (denominator == 0L) 0.0 else 100.0 * numerator / denominator

    private val NEUTRAL_TYPES = setOf(
        FocusEventType.SUGGESTED_BREAK,
        FocusEventType.SYSTEM_INTERRUPTION
    )

    private data class CommonFacts(
        val totalDurationMillis: Long,
        val evaluableDurationMillis: Long,
        val effectiveDurationMillis: Long,
        val longestContinuousDurationMillis: Long,
        val abnormalExitDurationMillis: Long,
        val abnormalExitCount: Int,
        val targetAchievementRate: Double?,
        val startDeviationMillis: Long?,
        val sessionResult: FocusSessionResult?
    ) {
        fun insufficient(): FocusBehaviorScoreResult.InsufficientDuration =
            FocusBehaviorScoreResult.InsufficientDuration(
                totalDurationMillis,
                evaluableDurationMillis,
                effectiveDurationMillis,
                longestContinuousDurationMillis,
                abnormalExitDurationMillis,
                abnormalExitCount,
                targetAchievementRate,
                startDeviationMillis,
                sessionResult
            )

        fun scored(
            effectiveRateScore: Double,
            continuityScore: Double,
            distractionControlScore: Double,
            totalScore: Double
        ): FocusBehaviorScoreResult.Scored = FocusBehaviorScoreResult.Scored(
            totalDurationMillis,
            evaluableDurationMillis,
            effectiveDurationMillis,
            longestContinuousDurationMillis,
            abnormalExitDurationMillis,
            abnormalExitCount,
            targetAchievementRate,
            startDeviationMillis,
            sessionResult,
            effectiveRateScore,
            continuityScore,
            distractionControlScore,
            totalScore
        )
    }
}
