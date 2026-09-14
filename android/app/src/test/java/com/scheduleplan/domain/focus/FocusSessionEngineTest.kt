package com.scheduleplan.domain.focus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusSessionEngineTest {
    @Test
    fun startPauseResumeAndCompleteFollowLegalTransitions() {
        val started = startAt(1_000)

        val paused = applied(FocusSessionEngine.transition(started, FocusCommand.Pause, 2_000))
        assertEquals(FocusSessionStatus.PAUSED, paused.session.status)
        assertTrue(paused.events.single { it.type == FocusEventType.MANUAL_PAUSE }.isOpen)

        val resumed = applied(FocusSessionEngine.transition(paused, FocusCommand.Resume, 3_000))
        assertEquals(FocusSessionStatus.FOCUSING, resumed.session.status)
        assertEquals(
            3_000L,
            resumed.events.single { it.type == FocusEventType.MANUAL_PAUSE }.endedAt
        )

        val completed = applied(FocusSessionEngine.transition(resumed, FocusCommand.Complete, 4_000))
        assertEquals(FocusSessionStatus.COMPLETED, completed.session.status)
        assertEquals(FocusSessionResult.COMPLETED, completed.session.result)
        assertEquals(4_000L, completed.session.endedAt)
    }

    @Test
    fun pausedSessionCanEndEarlyAndClosesEveryOpenEvent() {
        val paused = applied(FocusSessionEngine.transition(startAt(1_000), FocusCommand.Pause, 2_000))
        val outside = applied(
            FocusSessionEngine.transition(
                paused,
                FocusCommand.BeginExclusion(
                    FocusEventType.ABNORMAL_EXIT,
                    FocusEventSource.SYSTEM
                ),
                2_500
            )
        )

        val ended = applied(FocusSessionEngine.transition(outside, FocusCommand.End, 4_000))

        assertEquals(FocusSessionStatus.ENDED, ended.session.status)
        assertEquals(FocusSessionResult.ENDED_EARLY, ended.session.result)
        assertTrue(ended.events.none { it.isOpen })
    }

    @Test
    fun invalidUserTransitionsAreRejected() {
        val focusing = startAt(1_000)
        assertEquals(
            FocusEngineResult.InvalidTransition,
            FocusSessionEngine.transition(focusing, FocusCommand.Resume, 2_000)
        )
        assertEquals(
            FocusEngineResult.InvalidTransition,
            FocusSessionEngine.transition(focusing, FocusCommand.End, 2_000)
        )

        val paused = applied(FocusSessionEngine.transition(focusing, FocusCommand.Pause, 2_000))
        assertEquals(
            FocusEngineResult.InvalidTransition,
            FocusSessionEngine.transition(paused, FocusCommand.Complete, 3_000)
        )

        val ended = applied(FocusSessionEngine.transition(paused, FocusCommand.End, 3_000))
        assertEquals(
            FocusEngineResult.InvalidTransition,
            FocusSessionEngine.transition(ended, FocusCommand.Resume, 4_000)
        )
    }

    @Test
    fun duplicateEnvironmentCallbacksAreIdempotent() {
        val focusing = startAt(1_000)
        val began = applied(
            FocusSessionEngine.transition(
                focusing,
                FocusCommand.BeginExclusion(
                    FocusEventType.SYSTEM_INTERRUPTION,
                    FocusEventSource.SYSTEM
                ),
                2_000
            )
        )

        assertTrue(
            FocusSessionEngine.transition(
                began,
                FocusCommand.BeginExclusion(
                    FocusEventType.SYSTEM_INTERRUPTION,
                    FocusEventSource.SYSTEM
                ),
                2_000
            ) is FocusEngineResult.NoChange
        )

        val closed = applied(
            FocusSessionEngine.transition(
                began,
                FocusCommand.EndExclusion(FocusEventType.SYSTEM_INTERRUPTION),
                3_000
            )
        )
        assertTrue(
            FocusSessionEngine.transition(
                closed,
                FocusCommand.EndExclusion(FocusEventType.SYSTEM_INTERRUPTION),
                3_000
            ) is FocusEngineResult.NoChange
        )
    }

    @Test
    fun timestampsCannotMoveBackwards() {
        val paused = applied(FocusSessionEngine.transition(startAt(1_000), FocusCommand.Pause, 3_000))
        assertEquals(
            FocusEngineResult.InvalidTimestamp,
            FocusSessionEngine.transition(paused, FocusCommand.Resume, 2_999)
        )
    }

    @Test
    fun manualPauseCannotBeOpenedThroughEnvironmentCommand() {
        assertEquals(
            FocusEngineResult.InvalidEventType,
            FocusSessionEngine.transition(
                startAt(1_000),
                FocusCommand.BeginExclusion(
                    FocusEventType.MANUAL_PAUSE,
                    FocusEventSource.USER
                ),
                2_000
            )
        )
    }

    private fun startAt(now: Long): FocusSessionSnapshot {
        val snapshot = FocusSessionEngine.start(
            planId = 10,
            planTitle = "Read",
            mainTagId = 20,
            mainTagName = "Study",
            plannedStartAt = 500,
            targetDurationSec = 1_500,
            nowMillis = now
        )
        return snapshot.copy(session = snapshot.session.copy(id = 1))
    }

    private fun applied(result: FocusEngineResult): FocusSessionSnapshot {
        assertTrue(result is FocusEngineResult.Applied)
        val snapshot = (result as FocusEngineResult.Applied).snapshot
        var nextId = snapshot.events.maxOfOrNull { it.id }?.coerceAtLeast(0) ?: 0
        return snapshot.copy(
            events = snapshot.events.map { event ->
                if (event.id == 0L) event.copy(id = ++nextId) else event
            }
        )
    }
}
