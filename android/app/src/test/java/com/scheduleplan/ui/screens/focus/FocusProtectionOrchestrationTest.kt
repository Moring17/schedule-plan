package com.scheduleplan.ui.screens.focus

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.scheduleplan.domain.focus.FocusClock
import com.scheduleplan.domain.focus.FocusCommand
import com.scheduleplan.domain.focus.FocusCommandResult
import com.scheduleplan.domain.focus.FocusEventType
import com.scheduleplan.domain.focus.FocusProtectionState
import com.scheduleplan.domain.focus.FocusSession
import com.scheduleplan.domain.focus.FocusSessionController
import com.scheduleplan.domain.focus.FocusSessionSnapshot
import com.scheduleplan.domain.focus.FocusSessionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FocusProtectionOrchestrationTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `unpin and repin dispatch abnormal interval commands`() = runTest(dispatcher) {
        val controller = RecordingFocusController(orchestrationSnapshot())
        val viewModel = createViewModel(controller)
        runCurrent()

        viewModel.onProtectionObserved(FocusProtectionState.Off)
        viewModel.onProtectionObserved(FocusProtectionState.Pinned)
        runCurrent()

        assertEquals(
            listOf(
                FocusEventType.ABNORMAL_EXIT,
                FocusEventType.ABNORMAL_EXIT
            ),
            controller.commands.map {
                when (it) {
                    is FocusCommand.BeginExclusion -> it.type
                    is FocusCommand.EndExclusion -> it.type
                    else -> error("Unexpected command: $it")
                }
            }
        )
        viewModel.viewModelScope.cancel()
    }

    @Test
    fun `screen lock stop and resume dispatch system interruption interval`() =
        runTest(dispatcher) {
            val controller = RecordingFocusController(orchestrationSnapshot())
            val viewModel = createViewModel(controller)
            runCurrent()

            viewModel.onHostStopped(FocusProtectionState.DeviceLocked)
            viewModel.onHostResumed()
            runCurrent()

            assertEquals(
                listOf(
                    FocusEventType.SYSTEM_INTERRUPTION,
                    FocusEventType.SYSTEM_INTERRUPTION
                ),
                controller.commands.map {
                    when (it) {
                        is FocusCommand.BeginExclusion -> it.type
                        is FocusCommand.EndExclusion -> it.type
                        else -> error("Unexpected command: $it")
                    }
                }
            )
            viewModel.viewModelScope.cancel()
        }

    private fun createViewModel(controller: FocusSessionController) = FocusRunViewModel(
        savedStateHandle = SavedStateHandle(mapOf("sessionId" to 1L)),
        focusSessionController = controller,
        clock = FocusClock { 1_000L }
    )
}

private class RecordingFocusController(
    snapshot: FocusSessionSnapshot
) : FocusSessionController {
    private val session = MutableStateFlow<FocusSessionSnapshot?>(snapshot)
    val commands = mutableListOf<FocusCommand>()

    override fun observeActiveSession(): Flow<FocusSessionSnapshot?> = session

    override fun observeSession(sessionId: Long): Flow<FocusSessionSnapshot?> = session

    override suspend fun execute(command: FocusCommand): FocusCommandResult {
        commands += command
        return FocusCommandResult.NoChange(requireNotNull(session.value))
    }
}

private fun orchestrationSnapshot() = FocusSessionSnapshot(
    session = FocusSession(
        id = 1,
        planId = 10,
        planTitleSnapshot = "Read",
        mainTagId = 20,
        mainTagNameSnapshot = "Study",
        plannedStartAt = null,
        targetDurationSec = 1_500,
        startedAt = 1_000,
        status = FocusSessionStatus.FOCUSING,
        createdAt = 1_000,
        updatedAt = 1_000
    ),
    events = emptyList()
)
