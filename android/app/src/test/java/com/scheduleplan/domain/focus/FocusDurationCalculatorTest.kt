package com.scheduleplan.domain.focus

import org.junit.Assert.assertEquals
import org.junit.Test

class FocusDurationCalculatorTest {
    @Test
    fun overlappingExclusionsAreOnlySubtractedOnce() {
        val snapshot = snapshot(
            endedAt = 11_000,
            events = listOf(
                exclusion(2_000, 6_000, FocusEventType.MANUAL_PAUSE),
                exclusion(4_000, 8_000, FocusEventType.ABNORMAL_EXIT),
                exclusion(9_000, 10_000, FocusEventType.SYSTEM_INTERRUPTION)
            )
        )

        assertEquals(3_000L, snapshot.effectiveFocusDurationMillis(50_000))
    }

    @Test
    fun openExclusionUsesCurrentTimeForActiveSession() {
        val snapshot = snapshot(
            endedAt = null,
            events = listOf(
                FocusEvent(
                    id = 1,
                    sessionId = 1,
                    type = FocusEventType.SUGGESTED_BREAK,
                    source = FocusEventSource.LOCAL_ALGORITHM,
                    startedAt = 4_000
                )
            )
        )

        assertEquals(3_000L, snapshot.effectiveFocusDurationMillis(7_000))
    }

    @Test
    fun exclusionsAreClampedToSessionBounds() {
        val snapshot = snapshot(
            endedAt = 6_000,
            events = listOf(
                exclusion(500, 2_000, FocusEventType.SYSTEM_INTERRUPTION),
                exclusion(5_000, 9_000, FocusEventType.ABNORMAL_EXIT)
            )
        )

        assertEquals(3_000L, snapshot.effectiveFocusDurationMillis(10_000))
    }

    @Test
    fun missingPlannedStartKeepsDeviationUnknown() {
        val session = snapshot(endedAt = null, events = emptyList()).session.copy(plannedStartAt = null)
        assertEquals(null, session.startDeviationMillis)
    }

    @Test
    fun positiveTimeProgressUsesEffectiveFocusDuration() {
        val snapshot = snapshot(
            endedAt = null,
            events = listOf(
                exclusion(3_000, 5_000, FocusEventType.MANUAL_PAUSE)
            )
        ).copy(
            session = snapshot(endedAt = null, events = emptyList()).session.copy(
                targetDurationSec = 10
            )
        )

        val progress = snapshot.timeProgress(8_000)

        assertEquals(5_000L, progress.elapsedMillis)
        assertEquals(10_000L, progress.targetMillis)
        assertEquals(0.5f, progress.targetProgress, 0.0001f)
        assertEquals(false, progress.hasReachedTarget)
        assertEquals(0L, progress.overtimeMillis)
    }

    @Test
    fun positiveTimeProgressKeepsCountingAfterTarget() {
        val base = snapshot(endedAt = null, events = emptyList())
        val snapshot = base.copy(session = base.session.copy(targetDurationSec = 5))

        val progress = snapshot.timeProgress(8_000)

        assertEquals(7_000L, progress.elapsedMillis)
        assertEquals(1f, progress.targetProgress, 0.0001f)
        assertEquals(true, progress.hasReachedTarget)
        assertEquals(2_000L, progress.overtimeMillis)
    }

    private fun snapshot(endedAt: Long?, events: List<FocusEvent>): FocusSessionSnapshot =
        FocusSessionSnapshot(
            session = FocusSession(
                id = 1,
                planId = 10,
                planTitleSnapshot = "Read",
                mainTagId = 20,
                mainTagNameSnapshot = "Study",
                plannedStartAt = 500,
                targetDurationSec = 1_500,
                startedAt = 1_000,
                endedAt = endedAt,
                status = if (endedAt == null) FocusSessionStatus.FOCUSING else FocusSessionStatus.COMPLETED,
                result = if (endedAt == null) null else FocusSessionResult.COMPLETED,
                createdAt = 1_000,
                updatedAt = endedAt ?: 1_000
            ),
            events = events
        )

    private fun exclusion(startedAt: Long, endedAt: Long, type: FocusEventType): FocusEvent =
        FocusEvent(
            id = startedAt,
            sessionId = 1,
            type = type,
            source = FocusEventSource.SYSTEM,
            startedAt = startedAt,
            endedAt = endedAt
        )
}
