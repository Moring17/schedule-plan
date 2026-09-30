package com.scheduleplan.domain.focus.analysis

import com.scheduleplan.domain.focus.FocusEvent
import com.scheduleplan.domain.focus.FocusSession
import com.scheduleplan.domain.focus.FocusSessionResult
import com.scheduleplan.domain.focus.FocusSessionSnapshot
import com.scheduleplan.domain.focus.FocusSessionStatus
import com.scheduleplan.domain.focus.physiology.HrvWindowQuality
import com.scheduleplan.domain.focus.physiology.HrvWindowResult
import com.scheduleplan.domain.focus.physiology.PhysiologicalLoadTrend
import com.scheduleplan.domain.focus.physiology.PhysiologyTrendEvaluation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusSessionAnalysisAssemblerTest {
    @Test
    fun `one result supplies behavior physiology and suggestion facts`() {
        val result = FocusSessionAnalysisAssembler.assemble(
            FocusSessionAnalysisInput(
                snapshot = completedSnapshot(),
                physiologyWindows = listOf(
                    FocusPhysiologyAnalysisWindow(
                        window = sufficientWindow(),
                        evaluation = PhysiologyTrendEvaluation(
                            baselineMeanHeartRateBpm = 70.0,
                            baselineLnRmssd = 3.5,
                            currentLoadScore = 42.0,
                            trend = PhysiologicalLoadTrend.SUSTAINED_ELEVATION,
                            restSuggestion = null,
                            reasons = emptySet(),
                            algorithmVersion = "load-v1"
                        )
                    )
                ),
                suggestions = listOf(
                    FocusRestSuggestionRecord(
                        windowEndedAtMillis = 600_000,
                        durationMinutes = 3,
                        generatedAtMillis = 600_000,
                        status = FocusRestSuggestionStatus.IGNORED,
                        respondedAtMillis = 601_000
                    )
                ),
                evaluatedAtMillis = 600_000
            )
        )

        assertTrue(result.behaviorScore is FocusBehaviorScoreResult.Scored)
        assertEquals(100.0, (result.behaviorScore as FocusBehaviorScoreResult.Scored).totalScore, 0.000_001)
        assertTrue(result.session.targetAchieved)
        assertEquals(42.0, result.physiology.latestLoadScore!!, 0.000_001)
        assertEquals(PhysiologicalLoadTrend.SUSTAINED_ELEVATION, result.physiology.latestTrend)
        assertEquals(FocusRestSuggestionStatus.IGNORED, result.suggestions.single().status)
    }

    private fun completedSnapshot(): FocusSessionSnapshot = FocusSessionSnapshot(
        session = FocusSession(
            id = 1,
            planId = 10,
            planTitleSnapshot = "Read",
            mainTagId = 20,
            mainTagNameSnapshot = "Study",
            plannedStartAt = 0,
            targetDurationSec = 300,
            startedAt = 0,
            endedAt = 600_000,
            status = FocusSessionStatus.COMPLETED,
            result = FocusSessionResult.COMPLETED,
            createdAt = 0,
            updatedAt = 600_000
        ),
        events = emptyList<FocusEvent>()
    )

    private fun sufficientWindow(): HrvWindowResult = HrvWindowResult(
        windowStartedAtMillis = 540_000,
        windowEndedAtMillis = 600_000,
        meanHeartRateBpm = 76.0,
        validRrCount = 60,
        totalRrCount = 60,
        coverage = 1.0,
        rejectionRatio = 0.0,
        quality = HrvWindowQuality.SUFFICIENT,
        qualityReasons = emptySet(),
        rmssdMillis = 28.0,
        lnRmssd = 3.33,
        sdnnMillis = 32.0,
        algorithmVersion = "hrv-v1"
    )
}
