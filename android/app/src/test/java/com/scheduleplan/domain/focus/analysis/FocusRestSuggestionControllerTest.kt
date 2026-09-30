package com.scheduleplan.domain.focus.analysis

import com.scheduleplan.domain.focus.FocusClock
import com.scheduleplan.domain.focus.FocusCommand
import com.scheduleplan.domain.focus.FocusCommandResult
import com.scheduleplan.domain.focus.FocusEvent
import com.scheduleplan.domain.focus.FocusEventSource
import com.scheduleplan.domain.focus.FocusEventType
import com.scheduleplan.domain.focus.FocusSession
import com.scheduleplan.domain.focus.FocusSessionController
import com.scheduleplan.domain.focus.FocusSessionSnapshot
import com.scheduleplan.domain.focus.FocusSessionStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusRestSuggestionControllerTest {
    @Test
    fun `ignoring a pending suggestion records one response without a focus command`() = runTest {
        val suggestion = pending(windowEndedAt = 600_000, durationMinutes = 3)
        val store = FakeSuggestionStore(listOf(suggestion))
        val sessions = FakeSessionController(null)
        val controller: FocusRestSuggestionController = DefaultFocusRestSuggestionController(
            store = store,
            sessions = sessions,
            clock = FocusClock { 610_000 }
        )

        val first = controller.ignore(sessionId = 1, windowEndedAtMillis = 600_000)
        val second = controller.ignore(sessionId = 1, windowEndedAtMillis = 600_000)

        assertTrue(first is FocusRestSuggestionActionResult.Updated)
        assertTrue(second is FocusRestSuggestionActionResult.NoChange)
        assertEquals(FocusRestSuggestionStatus.IGNORED, store.history(1).single().status)
        assertEquals(610_000L, store.history(1).single().respondedAtMillis)
        assertTrue(sessions.commands.isEmpty())
    }

    @Test
    fun `accepting a pending suggestion starts a timed suggested break then records acceptance`() = runTest {
        val suggestion = pending(windowEndedAt = 600_000, durationMinutes = 3)
        val store = FakeSuggestionStore(listOf(suggestion))
        val breakSnapshot = snapshot(
            FocusEvent(
                id = 2,
                sessionId = 1,
                type = FocusEventType.SUGGESTED_BREAK,
                source = FocusEventSource.LOCAL_ALGORITHM,
                startedAt = 610_000,
                reason = "focus-rest-suggestion:600000:3"
            )
        )
        val sessions = FakeSessionController(snapshot()).apply {
            commandResult = FocusCommandResult.Success(breakSnapshot)
        }
        val controller: FocusRestSuggestionController = DefaultFocusRestSuggestionController(
            store = store,
            sessions = sessions,
            clock = FocusClock { 610_000 }
        )

        val result = controller.accept(sessionId = 1, windowEndedAtMillis = 600_000)

        assertTrue(result is FocusRestSuggestionActionResult.Updated)
        val command = sessions.commands.single() as FocusCommand.BeginExclusion
        assertEquals(FocusEventType.SUGGESTED_BREAK, command.type)
        assertEquals(FocusEventSource.LOCAL_ALGORITHM, command.source)
        assertEquals("focus-rest-suggestion:600000:3", command.reason)
        assertEquals(FocusRestSuggestionStatus.ACCEPTED, store.history(1).single().status)
        val state = (result as FocusRestSuggestionActionResult.Updated).state
        assertEquals(610_000L, state.activeBreak?.startedAtMillis)
        assertEquals(790_000L, state.activeBreak?.endsAtMillis)
    }

    @Test
    fun `accept command failure leaves suggestion pending`() = runTest {
        val suggestion = pending(windowEndedAt = 600_000, durationMinutes = 3)
        val store = FakeSuggestionStore(listOf(suggestion))
        val sessions = FakeSessionController(snapshot()).apply {
            commandResult = FocusCommandResult.PersistenceFailure("disk error")
        }
        val controller: FocusRestSuggestionController = DefaultFocusRestSuggestionController(
            store = store,
            sessions = sessions,
            clock = FocusClock { 610_000 }
        )

        val result = controller.accept(sessionId = 1, windowEndedAtMillis = 600_000)

        assertTrue(result is FocusRestSuggestionActionResult.Failed)
        assertEquals(FocusRestSuggestionStatus.PENDING, store.history(1).single().status)
        assertEquals(null, store.history(1).single().respondedAtMillis)
    }

    @Test
    fun `reconcile marks pending suggestion accepted when its break already exists`() = runTest {
        val suggestion = pending(windowEndedAt = 600_000, durationMinutes = 3)
        val store = FakeSuggestionStore(listOf(suggestion))
        val sessions = FakeSessionController(
            snapshot(
                FocusEvent(
                    id = 2,
                    sessionId = 1,
                    type = FocusEventType.SUGGESTED_BREAK,
                    source = FocusEventSource.LOCAL_ALGORITHM,
                    startedAt = 610_000,
                    reason = "focus-rest-suggestion:600000:3"
                )
            )
        )
        val controller: FocusRestSuggestionController = DefaultFocusRestSuggestionController(
            store = store,
            sessions = sessions,
            clock = FocusClock { 620_000 }
        )

        val result = controller.reconcile(sessionId = 1)

        assertTrue(result is FocusRestSuggestionActionResult.Updated)
        assertTrue(sessions.commands.isEmpty())
        assertEquals(FocusRestSuggestionStatus.ACCEPTED, store.history(1).single().status)
        assertEquals(610_000L, store.history(1).single().respondedAtMillis)
        val state = (result as FocusRestSuggestionActionResult.Updated).state
        assertEquals(790_000L, state.activeBreak?.endsAtMillis)
    }

    @Test
    fun `finishing an active suggested break closes only that exclusion`() = runTest {
        val accepted = pending(windowEndedAt = 600_000, durationMinutes = 3).copy(
            status = FocusRestSuggestionStatus.ACCEPTED,
            respondedAtMillis = 610_000
        )
        val openEvent = FocusEvent(
            id = 2,
            sessionId = 1,
            type = FocusEventType.SUGGESTED_BREAK,
            source = FocusEventSource.LOCAL_ALGORITHM,
            startedAt = 610_000,
            reason = "focus-rest-suggestion:600000:3"
        )
        val store = FakeSuggestionStore(listOf(accepted))
        val sessions = FakeSessionController(snapshot(openEvent)).apply {
            commandResult = FocusCommandResult.Success(
                snapshot(openEvent.copy(endedAt = 790_000))
            )
        }
        val controller: FocusRestSuggestionController = DefaultFocusRestSuggestionController(
            store = store,
            sessions = sessions,
            clock = FocusClock { 790_000 }
        )

        val result = controller.finishBreak(sessionId = 1)

        assertTrue(result is FocusRestSuggestionActionResult.Updated)
        val command = sessions.commands.single() as FocusCommand.EndExclusion
        assertEquals(FocusEventType.SUGGESTED_BREAK, command.type)
        assertEquals(null, (result as FocusRestSuggestionActionResult.Updated).state.activeBreak)
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun `observing an accepted break ends it automatically at its deadline`() = runTest {
        val accepted = pending(windowEndedAt = 600_000, durationMinutes = 3).copy(
            status = FocusRestSuggestionStatus.ACCEPTED,
            respondedAtMillis = 610_000
        )
        val openEvent = FocusEvent(
            id = 2,
            sessionId = 1,
            type = FocusEventType.SUGGESTED_BREAK,
            source = FocusEventSource.LOCAL_ALGORITHM,
            startedAt = 610_000,
            reason = "focus-rest-suggestion:600000:3"
        )
        val sessions = FakeSessionController(snapshot(openEvent)).apply {
            commandResult = FocusCommandResult.Success(
                snapshot(openEvent.copy(endedAt = 790_000))
            )
        }
        val controller: FocusRestSuggestionController = DefaultFocusRestSuggestionController(
            store = FakeSuggestionStore(listOf(accepted)),
            sessions = sessions,
            clock = FocusClock { 610_000 + testScheduler.currentTime }
        )

        val observation = launch { controller.observe(sessionId = 1).collect {} }
        runCurrent()
        advanceTimeBy(179_999)
        runCurrent()
        assertTrue(sessions.commands.isEmpty())

        advanceTimeBy(1)
        runCurrent()

        val command = sessions.commands.single() as FocusCommand.EndExclusion
        assertEquals(FocusEventType.SUGGESTED_BREAK, command.type)
        observation.cancel()
    }

    private fun pending(
        windowEndedAt: Long,
        durationMinutes: Int
    ) = FocusRestSuggestionRecord(
        windowEndedAtMillis = windowEndedAt,
        durationMinutes = durationMinutes,
        generatedAtMillis = windowEndedAt,
        status = FocusRestSuggestionStatus.PENDING,
        respondedAtMillis = null
    )

    private fun snapshot(vararg events: FocusEvent): FocusSessionSnapshot = FocusSessionSnapshot(
        session = FocusSession(
            id = 1,
            planId = 10,
            planTitleSnapshot = "Read",
            mainTagId = 20,
            mainTagNameSnapshot = "Study",
            plannedStartAt = null,
            targetDurationSec = 1_500,
            startedAt = 0,
            status = FocusSessionStatus.FOCUSING,
            createdAt = 0,
            updatedAt = 610_000
        ),
        events = events.toList()
    )
}

private class FakeSuggestionStore(initial: List<FocusRestSuggestionRecord>) :
    FocusRestSuggestionStore {
    private val records = MutableStateFlow(initial)

    override fun observeHistory(sessionId: Long): Flow<List<FocusRestSuggestionRecord>> = records

    override suspend fun history(sessionId: Long): List<FocusRestSuggestionRecord> = records.value

    override suspend fun updatePending(
        sessionId: Long,
        windowEndedAtMillis: Long,
        status: FocusRestSuggestionStatus,
        respondedAtMillis: Long
    ): Boolean {
        val index = records.value.indexOfFirst {
            it.windowEndedAtMillis == windowEndedAtMillis &&
                it.status == FocusRestSuggestionStatus.PENDING
        }
        if (index < 0) return false
        records.value = records.value.toMutableList().also {
            it[index] = it[index].copy(status = status, respondedAtMillis = respondedAtMillis)
        }
        return true
    }
}

private class FakeSessionController(initial: FocusSessionSnapshot?) : FocusSessionController {
    private val session = MutableStateFlow(initial)
    val commands = mutableListOf<FocusCommand>()
    var commandResult: FocusCommandResult = FocusCommandResult.InvalidTransition

    override fun observeActiveSession(): Flow<FocusSessionSnapshot?> = session

    override fun observeSession(sessionId: Long): Flow<FocusSessionSnapshot?> = session

    override suspend fun execute(command: FocusCommand): FocusCommandResult {
        commands += command
        return commandResult.also { result ->
            when (result) {
                is FocusCommandResult.Success -> session.value = result.snapshot
                is FocusCommandResult.NoChange -> session.value = result.snapshot
                else -> Unit
            }
        }
    }
}
