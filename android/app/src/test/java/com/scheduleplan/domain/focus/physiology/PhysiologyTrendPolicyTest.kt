package com.scheduleplan.domain.focus.physiology

import com.scheduleplan.domain.focus.FocusSessionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhysiologyTrendPolicyTest {
    @Test
    fun `two threshold windows produce fifty load score and first suggestion`() {
        val windows = listOf(
            window(0, 60_000, meanHeartRate = 60.0, lnRmssd = 4.0),
            window(30_000, 90_000, meanHeartRate = 62.0, lnRmssd = 4.1),
            window(60_000, 120_000, meanHeartRate = 61.0, lnRmssd = 3.9),
            window(90_000, 150_000, meanHeartRate = 66.0, lnRmssd = 3.85),
            window(120_000, 180_000, meanHeartRate = 66.0, lnRmssd = 3.85)
        )

        val result = PhysiologyTrendPolicy.evaluate(
            windows = windows,
            context = PhysiologyTrendContext(
                effectiveFocusDurationMillis = 10 * 60_000L,
                focusState = FocusSessionStatus.FOCUSING,
                hasOpenExclusion = false,
                priorSuggestionCount = 0,
                lastSuggestionAtMillis = null,
                evaluatedAtMillis = 180_000
            )
        )

        assertEquals(61.0, result.baselineMeanHeartRateBpm!!, 0.000_001)
        assertEquals(4.0, result.baselineLnRmssd!!, 0.000_001)
        assertEquals(50.0, result.currentLoadScore!!, 0.000_001)
        assertEquals(PhysiologicalLoadTrend.SUSTAINED_ELEVATION, result.trend)
        assertEquals(3, result.restSuggestion?.durationMinutes)
        assertEquals(180_000L, result.restSuggestion?.generatedAtMillis)
    }

    @Test
    fun `load score is joint evidence and clamps at one hundred`() {
        val baseline = listOf(
            window(0, 60_000, meanHeartRate = 60.0, lnRmssd = 4.0),
            window(30_000, 90_000, meanHeartRate = 60.0, lnRmssd = 4.0),
            window(60_000, 120_000, meanHeartRate = 60.0, lnRmssd = 4.0)
        )
        val fullScale = PhysiologyTrendPolicy.evaluate(
            windows = baseline + window(
                90_000,
                150_000,
                meanHeartRate = 70.0,
                lnRmssd = 3.70
            ),
            context = context(evaluatedAtMillis = 150_000)
        )
        val heartRateOnly = PhysiologyTrendPolicy.evaluate(
            windows = baseline + window(
                90_000,
                150_000,
                meanHeartRate = 75.0,
                lnRmssd = 4.0
            ),
            context = context(evaluatedAtMillis = 150_000)
        )

        assertEquals(100.0, fullScale.currentLoadScore!!, 0.000_001)
        assertEquals(PhysiologicalLoadTrend.ELEVATED_SINGLE_WINDOW, fullScale.trend)
        assertEquals(0.0, heartRateOnly.currentLoadScore!!, 0.000_001)
        assertEquals(PhysiologicalLoadTrend.BASELINE_RANGE, heartRateOnly.trend)
    }

    @Test
    fun `low quality window breaks sustained elevation`() {
        val windows = listOf(
            window(0, 60_000, 60.0, 4.0),
            window(30_000, 90_000, 60.0, 4.0),
            window(60_000, 120_000, 60.0, 4.0),
            window(90_000, 150_000, 65.0, 3.85),
            window(
                120_000,
                180_000,
                65.0,
                3.85,
                quality = HrvWindowQuality.INSUFFICIENT
            ),
            window(150_000, 210_000, 65.0, 3.85)
        )

        val result = PhysiologyTrendPolicy.evaluate(
            windows = windows,
            context = context(evaluatedAtMillis = 210_000)
        )

        assertEquals(50.0, result.currentLoadScore!!, 0.000_001)
        assertEquals(PhysiologicalLoadTrend.ELEVATED_SINGLE_WINDOW, result.trend)
        assertEquals(null, result.restSuggestion)
    }

    @Test
    fun `heart rate above safety gate hides load score and trend`() {
        val windows = listOf(
            window(0, 60_000, 60.0, 4.0),
            window(30_000, 90_000, 60.0, 4.0),
            window(60_000, 120_000, 60.0, 4.0),
            window(90_000, 150_000, 121.0, 3.0)
        )

        val result = PhysiologyTrendPolicy.evaluate(
            windows = windows,
            context = context(evaluatedAtMillis = 150_000)
        )

        assertEquals(null, result.currentLoadScore)
        assertEquals(PhysiologicalLoadTrend.INDETERMINATE, result.trend)
        assertTrue(PhysiologyTrendReason.HIGH_HEART_RATE in result.reasons)
        assertEquals(null, result.restSuggestion)
    }

    @Test
    fun `suggestion gates suppress otherwise sustained elevation`() {
        val windows = sustainedElevationWindows()
        val cases = listOf(
            context(
                evaluatedAtMillis = 2_000_000,
                effectiveFocusDurationMillis = 599_999
            ) to PhysiologyTrendReason.INSUFFICIENT_FOCUS_DURATION,
            context(
                evaluatedAtMillis = 2_000_000,
                focusState = FocusSessionStatus.PAUSED
            ) to PhysiologyTrendReason.SESSION_NOT_FOCUSING,
            context(
                evaluatedAtMillis = 2_000_000,
                hasOpenExclusion = true
            ) to PhysiologyTrendReason.OPEN_EXCLUSION,
            context(
                evaluatedAtMillis = 2_000_000,
                priorSuggestionCount = 2
            ) to PhysiologyTrendReason.SUGGESTION_LIMIT_REACHED,
            context(
                evaluatedAtMillis = 2_000_000,
                lastSuggestionAtMillis = 1_100_001
            ) to PhysiologyTrendReason.COOLDOWN_ACTIVE
        )

        cases.forEach { (context, expectedReason) ->
            val result = PhysiologyTrendPolicy.evaluate(windows, context)
            assertEquals(PhysiologicalLoadTrend.SUSTAINED_ELEVATION, result.trend)
            assertEquals(null, result.restSuggestion)
            assertTrue(expectedReason in result.reasons)
        }
    }

    @Test
    fun `second suggestion is five minutes at inclusive cooldown boundary`() {
        val result = PhysiologyTrendPolicy.evaluate(
            windows = sustainedElevationWindows(),
            context = context(
                evaluatedAtMillis = 2_000_000,
                priorSuggestionCount = 1,
                lastSuggestionAtMillis = 1_100_000
            )
        )

        assertEquals(5, result.restSuggestion?.durationMinutes)
        assertTrue(result.reasons.isEmpty())
    }

    @Test
    fun `baseline requires three consecutive qualified windows`() {
        val windows = listOf(
            window(0, 60_000, 60.0, 4.0),
            window(
                30_000,
                90_000,
                60.0,
                4.0,
                quality = HrvWindowQuality.INSUFFICIENT
            ),
            window(60_000, 120_000, 60.0, 4.0),
            window(90_000, 150_000, 60.0, 4.0)
        )

        val result = PhysiologyTrendPolicy.evaluate(
            windows = windows,
            context = context(evaluatedAtMillis = 150_000)
        )

        assertEquals(null, result.baselineMeanHeartRateBpm)
        assertEquals(null, result.baselineLnRmssd)
        assertEquals(PhysiologicalLoadTrend.WARMING_UP, result.trend)
        assertTrue(PhysiologyTrendReason.NOT_ENOUGH_BASELINE_WINDOWS in result.reasons)
    }

    private fun sustainedElevationWindows(): List<HrvWindowResult> = listOf(
        window(0, 60_000, 60.0, 4.0),
        window(30_000, 90_000, 60.0, 4.0),
        window(60_000, 120_000, 60.0, 4.0),
        window(90_000, 150_000, 65.0, 3.85),
        window(120_000, 180_000, 65.0, 3.85)
    )

    private fun context(
        evaluatedAtMillis: Long,
        effectiveFocusDurationMillis: Long = 10 * 60_000L,
        focusState: FocusSessionStatus = FocusSessionStatus.FOCUSING,
        hasOpenExclusion: Boolean = false,
        priorSuggestionCount: Int = 0,
        lastSuggestionAtMillis: Long? = null
    ): PhysiologyTrendContext =
        PhysiologyTrendContext(
            effectiveFocusDurationMillis = effectiveFocusDurationMillis,
            focusState = focusState,
            hasOpenExclusion = hasOpenExclusion,
            priorSuggestionCount = priorSuggestionCount,
            lastSuggestionAtMillis = lastSuggestionAtMillis,
            evaluatedAtMillis = evaluatedAtMillis
        )

    private fun window(
        startedAtMillis: Long,
        endedAtMillis: Long,
        meanHeartRate: Double,
        lnRmssd: Double,
        quality: HrvWindowQuality = HrvWindowQuality.SUFFICIENT
    ): HrvWindowResult = HrvWindowResult(
        windowStartedAtMillis = startedAtMillis,
        windowEndedAtMillis = endedAtMillis,
        meanHeartRateBpm = meanHeartRate,
        validRrCount = 60,
        totalRrCount = 60,
        coverage = 1.0,
        rejectionRatio = 0.0,
        quality = quality,
        qualityReasons = emptySet(),
        rmssdMillis = 50.0,
        lnRmssd = lnRmssd,
        sdnnMillis = 40.0,
        algorithmVersion = HrvWindowCalculator.ALGORITHM_VERSION
    )
}
