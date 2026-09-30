package com.scheduleplan.ui.screens.focus

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.scheduleplan.domain.focus.FocusClock
import com.scheduleplan.domain.focus.FocusCommand
import com.scheduleplan.domain.focus.FocusCommandResult
import com.scheduleplan.domain.focus.FocusSession
import com.scheduleplan.domain.focus.FocusSessionController
import com.scheduleplan.domain.focus.FocusSessionResult
import com.scheduleplan.domain.focus.FocusSessionSnapshot
import com.scheduleplan.domain.focus.FocusSessionStatus
import com.scheduleplan.domain.focus.analysis.FocusRestSuggestionActionResult
import com.scheduleplan.domain.focus.analysis.FocusRestSuggestionController
import com.scheduleplan.domain.focus.analysis.FocusRestSuggestionRecord
import com.scheduleplan.domain.focus.analysis.FocusRestSuggestionState
import com.scheduleplan.domain.focus.analysis.FocusRestSuggestionStatus
import com.scheduleplan.domain.focus.analysis.FocusSessionAnalysisAssembler
import com.scheduleplan.domain.focus.analysis.FocusSessionAnalysisInput
import com.scheduleplan.domain.focus.analysis.FocusSessionAnalysisProvider
import com.scheduleplan.domain.focus.analysis.FocusSessionAnalysisResult
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyController
import com.scheduleplan.domain.focus.physiology.FocusPhysiologySnapshot
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyStartResult
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FocusRunViewModelTest {
    private lateinit var dispatcher: TestDispatcher

    @Before
    fun setUp() {
        dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `restores session and shows positive effective time`() = runTest(dispatcher) {
        val clock = MutableClock(1_000)
        val controller = FakeFocusSessionController(snapshot(targetDurationSec = 120))
        val viewModel = viewModel(controller, clock)
        runCurrent()

        assertEquals(0L, viewModel.uiState.value.elapsedMillis)

        clock.now = 61_000
        dispatcher.scheduler.advanceTimeBy(1_000)
        runCurrent()

        assertEquals(60_000L, viewModel.uiState.value.elapsedMillis)
        assertEquals(0.5f, viewModel.uiState.value.targetProgress, 0.0001f)
        assertFalse(viewModel.uiState.value.hasReachedTarget)
        viewModel.viewModelScope.cancel()
    }

    @Test
    fun `terminal session time stays fixed at ended at`() = runTest(dispatcher) {
        val terminal = snapshot(targetDurationSec = 30).let { base ->
            base.copy(
                session = base.session.copy(
                    endedAt = 61_000,
                    status = FocusSessionStatus.COMPLETED,
                    result = FocusSessionResult.COMPLETED
                )
            )
        }
        val viewModel = viewModel(
            controller = FakeFocusSessionController(terminal),
            clock = MutableClock(600_000)
        )
        runCurrent()

        assertEquals(60_000L, viewModel.uiState.value.elapsedMillis)
        assertTrue(viewModel.uiState.value.hasReachedTarget)
        assertEquals(30_000L, viewModel.uiState.value.overtimeMillis)
        viewModel.viewModelScope.cancel()
    }

    @Test
    fun `terminal session loads deterministic analysis once`() = runTest(dispatcher) {
        val terminal = snapshot(targetDurationSec = 300).let { base ->
            base.copy(
                session = base.session.copy(
                    endedAt = 601_000,
                    status = FocusSessionStatus.COMPLETED,
                    result = FocusSessionResult.COMPLETED,
                    updatedAt = 601_000
                )
            )
        }
        val analysisProvider = FakeSessionAnalysisProvider()
        val viewModel = viewModel(
            controller = FakeFocusSessionController(terminal),
            clock = MutableClock(900_000),
            analysisProvider = analysisProvider
        )
        runCurrent()

        assertEquals(1, analysisProvider.calls)
        assertTrue(viewModel.uiState.value.analysis?.behaviorScore is com.scheduleplan.domain.focus.analysis.FocusBehaviorScoreResult.Scored)
        viewModel.viewModelScope.cancel()
    }

    @Test
    fun `physiology snapshot is part of run ui state`() = runTest(dispatcher) {
        val physiology = FocusPhysiologySnapshot(
            sessionId = 1,
            state = FocusPhysiologyState.WARMING_UP_RR,
            latestHeartRateBpm = 76
        )
        val viewModel = viewModel(
            controller = FakeFocusSessionController(snapshot()),
            clock = MutableClock(1_000),
            physiologyController = FakeFocusPhysiologyController(physiology)
        )
        runCurrent()

        assertEquals(physiology, viewModel.uiState.value.physiology)
        viewModel.viewModelScope.cancel()
    }

    @Test
    fun `pending rest suggestion and active break remaining time are exposed`() = runTest(dispatcher) {
        val suggestion = FocusRestSuggestionRecord(
            windowEndedAtMillis = 600_000,
            durationMinutes = 3,
            generatedAtMillis = 600_000,
            status = FocusRestSuggestionStatus.PENDING,
            respondedAtMillis = null
        )
        val restSuggestions = FakeRestSuggestionController(
            FocusRestSuggestionState(pending = suggestion)
        )
        val viewModel = viewModel(
            controller = FakeFocusSessionController(snapshot()),
            clock = MutableClock(610_000),
            restSuggestionController = restSuggestions
        )
        runCurrent()

        assertEquals(suggestion, viewModel.uiState.value.restSuggestion.pending)
        assertEquals(null, viewModel.uiState.value.restBreakRemainingMillis)
        viewModel.viewModelScope.cancel()
    }

    @Test
    fun `active session ensures physiology capture only once`() = runTest(dispatcher) {
        val physiology = FakeFocusPhysiologyController()
        val viewModel = viewModel(
            controller = FakeFocusSessionController(snapshot()),
            clock = MutableClock(1_000),
            physiologyController = physiology
        )
        runCurrent()
        dispatcher.scheduler.advanceTimeBy(3_000)
        runCurrent()

        assertEquals(1, physiology.startCount)
        viewModel.viewModelScope.cancel()
    }

    @Test
    fun `duplicate action is ignored while command is running`() = runTest(dispatcher) {
        val gate = CompletableDeferred<FocusCommandResult>()
        var commandCount = 0
        val controller = FakeFocusSessionController(snapshot()) {
            commandCount++
            gate.await()
        }
        val viewModel = viewModel(controller, MutableClock(1_000))
        runCurrent()

        viewModel.pause()
        viewModel.pause()
        runCurrent()

        assertEquals(1, commandCount)
        assertTrue(viewModel.uiState.value.isCommandRunning)

        gate.complete(FocusCommandResult.InvalidTransition)
        runCurrent()

        assertFalse(viewModel.uiState.value.isCommandRunning)
        assertEquals("当前状态不允许此操作", viewModel.uiState.value.message)
        viewModel.viewModelScope.cancel()
    }

    @Test
    fun `missing linked plan explains how to end the session`() = runTest(dispatcher) {
        val controller = FakeFocusSessionController(snapshot()) {
            FocusCommandResult.PlanNotFound
        }
        val viewModel = viewModel(controller, MutableClock(1_000))
        runCurrent()

        viewModel.confirmComplete()
        runCurrent()

        val message = viewModel.uiState.value.message
        val isCommandRunning = viewModel.uiState.value.isCommandRunning
        viewModel.viewModelScope.cancel()
        assertEquals(
            "关联计划已不存在，无法标记完成；可先中断，再结束本次专注",
            message
        )
        assertFalse(isCommandRunning)
    }

    @Test
    fun `cancelled linked plan explains how to end the session`() = runTest(dispatcher) {
        val controller = FakeFocusSessionController(snapshot()) {
            FocusCommandResult.PlanNotEligible
        }
        val viewModel = viewModel(controller, MutableClock(1_000))
        runCurrent()

        viewModel.confirmComplete()
        runCurrent()

        val message = viewModel.uiState.value.message
        val isCommandRunning = viewModel.uiState.value.isCommandRunning
        viewModel.viewModelScope.cancel()
        assertEquals(
            "关联计划已取消，无法标记完成；可先中断，再结束本次专注",
            message
        )
        assertFalse(isCommandRunning)
    }

    private fun viewModel(
        controller: FocusSessionController,
        clock: FocusClock,
        physiologyController: FocusPhysiologyController = FakeFocusPhysiologyController(),
        restSuggestionController: FocusRestSuggestionController = FakeRestSuggestionController(),
        analysisProvider: FocusSessionAnalysisProvider = FakeSessionAnalysisProvider()
    ): FocusRunViewModel = FocusRunViewModel(
        savedStateHandle = SavedStateHandle(mapOf("sessionId" to 1L)),
        focusSessionController = controller,
        physiologyController = physiologyController,
        restSuggestionController = restSuggestionController,
        analysisProvider = analysisProvider,
        clock = clock
    )

    private fun snapshot(targetDurationSec: Long = 1_500): FocusSessionSnapshot =
        FocusSessionSnapshot(
            session = FocusSession(
                id = 1,
                planId = 10,
                planTitleSnapshot = "Read",
                mainTagId = 20,
                mainTagNameSnapshot = "Study",
                plannedStartAt = 500,
                targetDurationSec = targetDurationSec,
                startedAt = 1_000,
                status = FocusSessionStatus.FOCUSING,
                createdAt = 1_000,
                updatedAt = 1_000
            ),
            events = emptyList()
        )
}

class FakeSessionAnalysisProvider : FocusSessionAnalysisProvider {
    var calls = 0

    override suspend fun analyze(snapshot: FocusSessionSnapshot): FocusSessionAnalysisResult {
        calls += 1
        return FocusSessionAnalysisAssembler.assemble(
            FocusSessionAnalysisInput(
                snapshot = snapshot,
                physiologyWindows = emptyList(),
                suggestions = emptyList(),
                evaluatedAtMillis = snapshot.session.endedAt ?: snapshot.session.updatedAt
            )
        )
    }
}

class FakeRestSuggestionController(
    initial: FocusRestSuggestionState = FocusRestSuggestionState()
) : FocusRestSuggestionController {
    private val state = MutableStateFlow(initial)

    override fun observe(sessionId: Long): Flow<FocusRestSuggestionState> = state

    override suspend fun accept(
        sessionId: Long,
        windowEndedAtMillis: Long
    ): FocusRestSuggestionActionResult = FocusRestSuggestionActionResult.NoChange(state.value)

    override suspend fun ignore(
        sessionId: Long,
        windowEndedAtMillis: Long
    ): FocusRestSuggestionActionResult = FocusRestSuggestionActionResult.NoChange(state.value)

    override suspend fun finishBreak(
        sessionId: Long
    ): FocusRestSuggestionActionResult = FocusRestSuggestionActionResult.NoChange(state.value)

    override suspend fun reconcile(
        sessionId: Long
    ): FocusRestSuggestionActionResult = FocusRestSuggestionActionResult.NoChange(state.value)
}

class FakeFocusPhysiologyController(
    initial: FocusPhysiologySnapshot = FocusPhysiologySnapshot(
        sessionId = 1,
        state = FocusPhysiologyState.NOT_CONFIGURED
    )
) : FocusPhysiologyController {
    private val snapshot = MutableStateFlow(initial)
    var startCount = 0

    override fun observe(sessionId: Long): Flow<FocusPhysiologySnapshot> = snapshot

    override suspend fun ensureRunning(sessionId: Long): FocusPhysiologyStartResult =
        FocusPhysiologyStartResult.AlreadyRunning.also { startCount += 1 }

    override suspend fun stop(sessionId: Long) = Unit
}

private class MutableClock(var now: Long) : FocusClock {
    override fun nowMillis(): Long = now
}

private class FakeFocusSessionController(
    initialSnapshot: FocusSessionSnapshot?,
    private val commandHandler: suspend (FocusCommand) -> FocusCommandResult = {
        FocusCommandResult.InvalidTransition
    }
) : FocusSessionController {
    private val session = MutableStateFlow(initialSnapshot)

    override fun observeActiveSession(): Flow<FocusSessionSnapshot?> = session

    override fun observeSession(sessionId: Long): Flow<FocusSessionSnapshot?> = session

    override suspend fun execute(command: FocusCommand): FocusCommandResult =
        commandHandler(command)
}
