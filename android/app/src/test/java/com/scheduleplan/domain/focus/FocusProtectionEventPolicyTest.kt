package com.scheduleplan.domain.focus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusProtectionEventPolicyTest {
    @Test
    fun `unprotected active session begins abnormal exit`() {
        val commands = FocusProtectionEventPolicy.commandsFor(
            activeSnapshot(),
            FocusProtectionSignal.ProtectionObserved(FocusProtectionState.Off)
        )

        assertEquals(
            FocusCommand.BeginExclusion(
                FocusEventType.ABNORMAL_EXIT,
                FocusEventSource.SYSTEM,
                "screen_pinning_released"
            ),
            commands.single()
        )
    }

    @Test
    fun `protected session closes abnormal exit`() {
        val commands = FocusProtectionEventPolicy.commandsFor(
            activeSnapshot(),
            FocusProtectionSignal.ProtectionObserved(FocusProtectionState.Pinned)
        )

        assertEquals(
            FocusCommand.EndExclusion(FocusEventType.ABNORMAL_EXIT),
            commands.single()
        )
    }

    @Test
    fun `host stop while protected keeps focus time running`() {
        val commands = FocusProtectionEventPolicy.commandsFor(
            activeSnapshot(),
            FocusProtectionSignal.HostStopped(FocusProtectionState.Locked)
        )

        assertTrue(commands.isEmpty())
    }

    @Test
    fun `device lock keeps focus time running`() {
        val commands = FocusProtectionEventPolicy.commandsFor(
            activeSnapshot(),
            FocusProtectionSignal.HostStopped(FocusProtectionState.DeviceLocked)
        )

        assertTrue(commands.isEmpty())
    }

    @Test
    fun `host resume closes system interruption`() {
        val commands = FocusProtectionEventPolicy.commandsFor(
            activeSnapshot(),
            FocusProtectionSignal.HostResumed
        )

        assertEquals(
            FocusCommand.EndExclusion(FocusEventType.SYSTEM_INTERRUPTION),
            commands.single()
        )
    }

    @Test
    fun `terminal session ignores protection signals`() {
        val terminal = activeSnapshot().let { snapshot ->
            snapshot.copy(
                session = snapshot.session.copy(
                    status = FocusSessionStatus.COMPLETED,
                    result = FocusSessionResult.COMPLETED,
                    endedAt = 2_000
                )
            )
        }

        assertTrue(
            FocusProtectionEventPolicy.commandsFor(
                terminal,
                FocusProtectionSignal.ProtectionObserved(FocusProtectionState.Off)
            ).isEmpty()
        )
    }

    private fun activeSnapshot() = FocusSessionSnapshot(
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
}
