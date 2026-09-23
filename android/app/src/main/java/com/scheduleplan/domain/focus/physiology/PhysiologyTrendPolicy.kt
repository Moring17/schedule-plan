package com.scheduleplan.domain.focus.physiology

import com.scheduleplan.domain.focus.FocusSessionStatus

enum class PhysiologicalLoadTrend {
    WARMING_UP,
    BASELINE_RANGE,
    ELEVATED_SINGLE_WINDOW,
    SUSTAINED_ELEVATION,
    INDETERMINATE
}

enum class PhysiologyTrendReason {
    NOT_ENOUGH_BASELINE_WINDOWS,
    CURRENT_WINDOW_UNAVAILABLE,
    HIGH_HEART_RATE,
    NON_CONSECUTIVE_ELEVATION,
    INSUFFICIENT_FOCUS_DURATION,
    SESSION_NOT_FOCUSING,
    OPEN_EXCLUSION,
    COOLDOWN_ACTIVE,
    SUGGESTION_LIMIT_REACHED
}

data class PhysiologyTrendContext(
    val effectiveFocusDurationMillis: Long,
    val focusState: FocusSessionStatus,
    val hasOpenExclusion: Boolean,
    val priorSuggestionCount: Int,
    val lastSuggestionAtMillis: Long?,
    val evaluatedAtMillis: Long
)

data class PhysiologyTrendEvaluation(
    val baselineMeanHeartRateBpm: Double?,
    val baselineLnRmssd: Double?,
    val currentLoadScore: Double?,
    val trend: PhysiologicalLoadTrend,
    val restSuggestion: FocusRestSuggestion?,
    val reasons: Set<PhysiologyTrendReason>,
    val algorithmVersion: String
)

object PhysiologyTrendPolicy {
    const val ALGORITHM_VERSION = "m8d-d1-load-v1"

    private const val BASELINE_WINDOW_COUNT = 3
    private const val WINDOW_STEP_MILLIS = 30_000L
    private const val HEART_RATE_ELEVATION_BPM = 5.0
    private const val LN_RMSSD_DROP = 0.15
    private const val FULL_SCALE_HEART_RATE_ELEVATION_BPM = 10.0
    private const val FULL_SCALE_LN_RMSSD_DROP = 0.30
    private const val HIGH_HEART_RATE_BPM = 120.0
    private const val MIN_FOCUS_DURATION_MILLIS = 10 * 60_000L
    private const val COOLDOWN_MILLIS = 15 * 60_000L
    private const val MAX_SUGGESTIONS = 2
    private const val EPSILON = 1e-9

    fun evaluate(
        windows: List<HrvWindowResult>,
        context: PhysiologyTrendContext
    ): PhysiologyTrendEvaluation {
        val ordered = windows.sortedBy(HrvWindowResult::windowEndedAtMillis)
        val baselineWindows = firstConsecutiveBaseline(ordered)
        if (baselineWindows.size < BASELINE_WINDOW_COUNT) {
            return unavailable(
                trend = PhysiologicalLoadTrend.WARMING_UP,
                reasons = setOf(PhysiologyTrendReason.NOT_ENOUGH_BASELINE_WINDOWS)
            )
        }

        val baselineMeanHeartRate = median(
            baselineWindows.map { requireNotNull(it.meanHeartRateBpm) }
        )
        val baselineLnRmssd = median(
            baselineWindows.map { requireNotNull(it.lnRmssd) }
        )
        val evaluationWindows = ordered.filter {
            it.windowEndedAtMillis > baselineWindows.last().windowEndedAtMillis
        }
        val current = evaluationWindows.lastOrNull()
            ?: return evaluation(
                baselineMeanHeartRate,
                baselineLnRmssd,
                score = null,
                trend = PhysiologicalLoadTrend.WARMING_UP,
                suggestion = null,
                reasons = setOf(PhysiologyTrendReason.CURRENT_WINDOW_UNAVAILABLE)
            )
        val currentScore = loadScore(current, baselineMeanHeartRate, baselineLnRmssd)
        if (currentScore == null) {
            val reason = if ((current.meanHeartRateBpm ?: 0.0) > HIGH_HEART_RATE_BPM) {
                PhysiologyTrendReason.HIGH_HEART_RATE
            } else {
                PhysiologyTrendReason.CURRENT_WINDOW_UNAVAILABLE
            }
            return evaluation(
                baselineMeanHeartRate,
                baselineLnRmssd,
                score = null,
                trend = PhysiologicalLoadTrend.INDETERMINATE,
                suggestion = null,
                reasons = setOf(reason)
            )
        }

        val currentElevated = isElevated(current, baselineMeanHeartRate, baselineLnRmssd)
        if (!currentElevated) {
            return evaluation(
                baselineMeanHeartRate,
                baselineLnRmssd,
                score = currentScore,
                trend = PhysiologicalLoadTrend.BASELINE_RANGE,
                suggestion = null,
                reasons = emptySet()
            )
        }

        val previous = evaluationWindows.dropLast(1).lastOrNull()
        val sustained = previous != null &&
            current.windowEndedAtMillis - previous.windowEndedAtMillis == WINDOW_STEP_MILLIS &&
            isElevated(previous, baselineMeanHeartRate, baselineLnRmssd)
        if (!sustained) {
            return evaluation(
                baselineMeanHeartRate,
                baselineLnRmssd,
                score = currentScore,
                trend = PhysiologicalLoadTrend.ELEVATED_SINGLE_WINDOW,
                suggestion = null,
                reasons = setOf(PhysiologyTrendReason.NON_CONSECUTIVE_ELEVATION)
            )
        }

        val blockers = suggestionBlockers(context)
        val suggestion = if (blockers.isEmpty()) {
            FocusRestSuggestion(
                durationMinutes = if (context.priorSuggestionCount == 0) 3 else 5,
                generatedAtMillis = context.evaluatedAtMillis
            )
        } else {
            null
        }
        return evaluation(
            baselineMeanHeartRate,
            baselineLnRmssd,
            score = currentScore,
            trend = PhysiologicalLoadTrend.SUSTAINED_ELEVATION,
            suggestion = suggestion,
            reasons = blockers
        )
    }

    private fun loadScore(
        window: HrvWindowResult,
        baselineMeanHeartRate: Double,
        baselineLnRmssd: Double
    ): Double? {
        if (!isTrendEligible(window)) return null
        val meanHeartRate = requireNotNull(window.meanHeartRateBpm)
        val lnRmssd = requireNotNull(window.lnRmssd)
        val heartRateComponent = (
            100.0 * (meanHeartRate - baselineMeanHeartRate) /
                FULL_SCALE_HEART_RATE_ELEVATION_BPM
            ).coerceIn(0.0, 100.0)
        val hrvComponent = (
            100.0 * (baselineLnRmssd - lnRmssd) /
                FULL_SCALE_LN_RMSSD_DROP
            ).coerceIn(0.0, 100.0)
        return minOf(heartRateComponent, hrvComponent)
    }

    private fun isElevated(
        window: HrvWindowResult,
        baselineMeanHeartRate: Double,
        baselineLnRmssd: Double
    ): Boolean {
        if (!isTrendEligible(window)) return false
        val heartRateDelta = requireNotNull(window.meanHeartRateBpm) - baselineMeanHeartRate
        val lnRmssdDrop = baselineLnRmssd - requireNotNull(window.lnRmssd)
        return heartRateDelta + EPSILON >= HEART_RATE_ELEVATION_BPM &&
            lnRmssdDrop + EPSILON >= LN_RMSSD_DROP
    }

    private fun isBaselineEligible(window: HrvWindowResult): Boolean =
        isTrendEligible(window)

    private fun firstConsecutiveBaseline(
        ordered: List<HrvWindowResult>
    ): List<HrvWindowResult> {
        val currentRun = mutableListOf<HrvWindowResult>()
        ordered.forEach { window ->
            val followsPrevious = currentRun.lastOrNull()?.let { previous ->
                window.windowEndedAtMillis - previous.windowEndedAtMillis == WINDOW_STEP_MILLIS
            } ?: true
            if (!isBaselineEligible(window) || !followsPrevious) {
                currentRun.clear()
            }
            if (isBaselineEligible(window)) {
                currentRun += window
            }
            if (currentRun.size == BASELINE_WINDOW_COUNT) {
                return currentRun.toList()
            }
        }
        return emptyList()
    }

    private fun isTrendEligible(window: HrvWindowResult): Boolean =
        window.quality == HrvWindowQuality.SUFFICIENT &&
            window.meanHeartRateBpm != null &&
            window.lnRmssd != null &&
            window.meanHeartRateBpm <= HIGH_HEART_RATE_BPM

    private fun suggestionBlockers(
        context: PhysiologyTrendContext
    ): Set<PhysiologyTrendReason> = buildSet {
        if (context.effectiveFocusDurationMillis < MIN_FOCUS_DURATION_MILLIS) {
            add(PhysiologyTrendReason.INSUFFICIENT_FOCUS_DURATION)
        }
        if (context.focusState != FocusSessionStatus.FOCUSING) {
            add(PhysiologyTrendReason.SESSION_NOT_FOCUSING)
        }
        if (context.hasOpenExclusion) {
            add(PhysiologyTrendReason.OPEN_EXCLUSION)
        }
        if (context.priorSuggestionCount >= MAX_SUGGESTIONS) {
            add(PhysiologyTrendReason.SUGGESTION_LIMIT_REACHED)
        }
        val lastSuggestionAt = context.lastSuggestionAtMillis
        if (lastSuggestionAt != null &&
            context.evaluatedAtMillis - lastSuggestionAt < COOLDOWN_MILLIS
        ) {
            add(PhysiologyTrendReason.COOLDOWN_ACTIVE)
        }
    }

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            (sorted[middle - 1] + sorted[middle]) / 2.0
        } else {
            sorted[middle]
        }
    }

    private fun unavailable(
        trend: PhysiologicalLoadTrend,
        reasons: Set<PhysiologyTrendReason>
    ): PhysiologyTrendEvaluation = PhysiologyTrendEvaluation(
        baselineMeanHeartRateBpm = null,
        baselineLnRmssd = null,
        currentLoadScore = null,
        trend = trend,
        restSuggestion = null,
        reasons = reasons,
        algorithmVersion = ALGORITHM_VERSION
    )

    private fun evaluation(
        baselineMeanHeartRate: Double,
        baselineLnRmssd: Double,
        score: Double?,
        trend: PhysiologicalLoadTrend,
        suggestion: FocusRestSuggestion?,
        reasons: Set<PhysiologyTrendReason>
    ): PhysiologyTrendEvaluation = PhysiologyTrendEvaluation(
        baselineMeanHeartRateBpm = baselineMeanHeartRate,
        baselineLnRmssd = baselineLnRmssd,
        currentLoadScore = score,
        trend = trend,
        restSuggestion = suggestion,
        reasons = reasons,
        algorithmVersion = ALGORITHM_VERSION
    )
}
