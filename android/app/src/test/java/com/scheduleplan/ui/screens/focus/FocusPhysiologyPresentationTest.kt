package com.scheduleplan.ui.screens.focus

import com.scheduleplan.domain.focus.physiology.FocusPhysiologySnapshot
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyState
import com.scheduleplan.domain.focus.physiology.HrvWindowQuality
import com.scheduleplan.domain.focus.physiology.HrvWindowQualityReason
import com.scheduleplan.domain.focus.physiology.HrvWindowResult
import com.scheduleplan.domain.focus.physiology.PhysiologicalLoadTrend
import com.scheduleplan.domain.focus.physiology.PhysiologyTrendEvaluation
import com.scheduleplan.domain.focus.physiology.PhysiologyTrendPolicy
import com.scheduleplan.domain.focus.physiology.PhysiologyTrendReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusPhysiologyPresentationTest {
    @Test
    fun `available load is rounded and paired with non medical trend wording`() {
        val presentation = physiologyLoadPresentation(
            snapshot(
                state = FocusPhysiologyState.STREAMING_RR,
                score = 52.6,
                trend = PhysiologicalLoadTrend.SUSTAINED_ELEVATION
            )
        )

        assertEquals(53, presentation.score)
        assertEquals("持续升高", presentation.status)
        assertTrue(presentation.detail.contains("不是医学结论"))
    }

    @Test
    fun `missing rr and warming baseline never become zero score`() {
        val bpmOnly = physiologyLoadPresentation(
            FocusPhysiologySnapshot(1, FocusPhysiologyState.STREAMING_BPM_ONLY, 72)
        )
        val warming = physiologyLoadPresentation(
            snapshot(
                state = FocusPhysiologyState.WARMING_UP_RR,
                score = null,
                trend = PhysiologicalLoadTrend.WARMING_UP
            )
        )

        assertNull(bpmOnly.score)
        assertEquals("暂无可计算的原生 RR", bpmOnly.status)
        assertNull(warming.score)
        assertEquals("基线建立中", warming.status)
    }

    @Test
    fun `disconnect keeps the last valid load while marking it stale`() {
        val presentation = physiologyLoadPresentation(
            snapshot(
                state = FocusPhysiologyState.RECONNECTING,
                score = 52.6,
                trend = PhysiologicalLoadTrend.BASELINE_RANGE
            )
        )

        assertEquals(53, presentation.score)
        assertEquals("采集已中断 · 最近一次接近基线", presentation.status)
    }

    private fun snapshot(
        state: FocusPhysiologyState,
        score: Double?,
        trend: PhysiologicalLoadTrend
    ) = FocusPhysiologySnapshot(
        sessionId = 1,
        state = state,
        latestHeartRateBpm = 72,
        latestWindow = HrvWindowResult(
            windowStartedAtMillis = 0,
            windowEndedAtMillis = 60_000,
            meanHeartRateBpm = 72.0,
            validRrCount = 60,
            totalRrCount = 60,
            coverage = 1.0,
            rejectionRatio = 0.0,
            quality = HrvWindowQuality.SUFFICIENT,
            qualityReasons = emptySet<HrvWindowQualityReason>(),
            rmssdMillis = 40.0,
            lnRmssd = 3.7,
            sdnnMillis = 35.0,
            algorithmVersion = "test"
        ),
        latestTrendEvaluation = PhysiologyTrendEvaluation(
            baselineMeanHeartRateBpm = 65.0,
            baselineLnRmssd = 4.0,
            currentLoadScore = score,
            trend = trend,
            restSuggestion = null,
            reasons = if (score == null) {
                setOf(PhysiologyTrendReason.NOT_ENOUGH_BASELINE_WINDOWS)
            } else {
                emptySet()
            },
            algorithmVersion = PhysiologyTrendPolicy.ALGORITHM_VERSION
        )
    )
}
