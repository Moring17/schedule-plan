package com.scheduleplan.domain.focus.analysis

import com.scheduleplan.domain.focus.FocusEvent
import com.scheduleplan.domain.focus.FocusEventSource
import com.scheduleplan.domain.focus.FocusEventType
import com.scheduleplan.domain.focus.FocusSession
import com.scheduleplan.domain.focus.FocusSessionResult
import com.scheduleplan.domain.focus.FocusSessionSnapshot
import com.scheduleplan.domain.focus.FocusSessionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusBehaviorScoreTest {
    @Test
    fun `suggested break is neutral to effective rate and continuity`() {
        val minute = 60_000L
        val snapshot = snapshot(
            endedAt = 25 * minute,
            events = listOf(
                exclusion(
                    startedAt = 10 * minute,
                    endedAt = 15 * minute,
                    type = FocusEventType.SUGGESTED_BREAK
                )
            )
        )

        val result = FocusBehaviorScore.calculate(snapshot, atMillis = 30 * minute)
            as FocusBehaviorScoreResult.Scored

        assertEquals(20 * minute, result.evaluableDurationMillis)
        assertEquals(20 * minute, result.effectiveDurationMillis)
        assertEquals(20 * minute, result.longestContinuousDurationMillis)
        assertEquals(100.0, result.effectiveRateScore, 0.000_001)
        assertEquals(100.0, result.continuityScore, 0.000_001)
        assertEquals(100.0, result.distractionControlScore, 0.000_001)
        assertEquals(100.0, result.totalScore, 0.000_001)
    }

    @Test
    fun `abnormal exit contributes duration count and weighted score`() {
        val minute = 60_000L
        val snapshot = snapshot(
            endedAt = 20 * minute,
            events = listOf(
                exclusion(
                    startedAt = 10 * minute,
                    endedAt = 15 * minute,
                    type = FocusEventType.ABNORMAL_EXIT
                )
            )
        )

        val result = FocusBehaviorScore.calculate(snapshot, atMillis = 30 * minute)
            as FocusBehaviorScoreResult.Scored

        assertEquals(20 * minute, result.evaluableDurationMillis)
        assertEquals(15 * minute, result.effectiveDurationMillis)
        assertEquals(10 * minute, result.longestContinuousDurationMillis)
        assertEquals(5 * minute, result.abnormalExitDurationMillis)
        assertEquals(1, result.abnormalExitCount)
        assertEquals(75.0, result.effectiveRateScore, 0.000_001)
        assertEquals(66.666_666, result.continuityScore, 0.000_001)
        assertEquals(65.0, result.distractionControlScore, 0.000_001)
        assertEquals(69.5, result.totalScore, 0.000_001)
    }

    @Test
    fun `five evaluable minutes is the inclusive scoring boundary`() {
        val belowBoundary = FocusBehaviorScore.calculate(
            snapshot(endedAt = 299_999, events = emptyList()),
            atMillis = 1_000_000
        )
        val atBoundary = FocusBehaviorScore.calculate(
            snapshot(endedAt = 300_000, events = emptyList()),
            atMillis = 1_000_000
        )

        assertTrue(belowBoundary is FocusBehaviorScoreResult.InsufficientDuration)
        assertTrue(atBoundary is FocusBehaviorScoreResult.Scored)
    }

    @Test
    fun `zero effective duration produces zero component and total scores`() {
        val minute = 60_000L
        val result = FocusBehaviorScore.calculate(
            snapshot(
                endedAt = 5 * minute,
                events = listOf(
                    exclusion(0, 5 * minute, FocusEventType.MANUAL_PAUSE)
                )
            ),
            atMillis = 10 * minute
        ) as FocusBehaviorScoreResult.Scored

        assertEquals(0L, result.effectiveDurationMillis)
        assertEquals(0.0, result.effectiveRateScore, 0.000_001)
        assertEquals(0.0, result.continuityScore, 0.000_001)
        assertEquals(0.0, result.distractionControlScore, 0.000_001)
        assertEquals(0.0, result.totalScore, 0.000_001)
    }

    @Test
    fun `neutral overlap is removed from abnormal duration and penalty`() {
        val minute = 60_000L
        val result = FocusBehaviorScore.calculate(
            snapshot(
                endedAt = 10 * minute,
                events = listOf(
                    exclusion(2 * minute, 6 * minute, FocusEventType.SYSTEM_INTERRUPTION),
                    exclusion(4 * minute, 8 * minute, FocusEventType.ABNORMAL_EXIT)
                )
            ),
            atMillis = 20 * minute
        ) as FocusBehaviorScoreResult.Scored

        assertEquals(6 * minute, result.evaluableDurationMillis)
        assertEquals(4 * minute, result.effectiveDurationMillis)
        assertEquals(2 * minute, result.longestContinuousDurationMillis)
        assertEquals(2 * minute, result.abnormalExitDurationMillis)
        assertEquals(1, result.abnormalExitCount)
        assertEquals(58.666_667, result.totalScore, 0.000_001)
    }

    @Test
    fun `active session closes open exclusion at evaluation time`() {
        val minute = 60_000L
        val result = FocusBehaviorScore.calculate(
            snapshot(
                endedAt = null,
                events = listOf(
                    exclusion(8 * minute, null, FocusEventType.MANUAL_PAUSE)
                )
            ),
            atMillis = 10 * minute
        ) as FocusBehaviorScoreResult.Scored

        assertEquals(10 * minute, result.totalDurationMillis)
        assertEquals(8 * minute, result.effectiveDurationMillis)
        assertEquals(8 * minute, result.longestContinuousDurationMillis)
        assertEquals(92.0, result.totalScore, 0.000_001)
    }

    private fun snapshot(
        endedAt: Long?,
        events: List<FocusEvent>
    ): FocusSessionSnapshot = FocusSessionSnapshot(
        session = FocusSession(
            id = 1,
            planId = 10,
            planTitleSnapshot = "Read",
            mainTagId = 20,
            mainTagNameSnapshot = "Study",
            plannedStartAt = null,
            targetDurationSec = 1_500,
            startedAt = 0,
            endedAt = endedAt,
            status = if (endedAt == null) {
                FocusSessionStatus.FOCUSING
            } else {
                FocusSessionStatus.COMPLETED
            },
            result = if (endedAt == null) null else FocusSessionResult.COMPLETED,
            createdAt = 0,
            updatedAt = endedAt ?: 0
        ),
        events = events
    )

    private fun exclusion(
        startedAt: Long,
        endedAt: Long?,
        type: FocusEventType
    ): FocusEvent = FocusEvent(
        id = startedAt,
        sessionId = 1,
        type = type,
        source = FocusEventSource.SYSTEM,
        startedAt = startedAt,
        endedAt = endedAt
    )
}
