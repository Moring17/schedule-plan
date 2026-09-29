package com.scheduleplan.data.ble

import android.content.Context
import com.scheduleplan.data.local.dao.FocusPhysiologyDao
import com.scheduleplan.data.local.dao.FocusSessionDao
import com.scheduleplan.data.local.entity.FocusSessionEntity
import com.scheduleplan.data.local.entity.FocusSessionWithEvents
import com.scheduleplan.data.local.entity.FocusSensorSampleEntity
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyFailure
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyStartResult
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyWindowProcessor
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*

class FocusPhysiologyControllerTest {
    private suspend fun controller(
        readiness: HeartRateAvailabilityState = HeartRateAvailabilityState.READY,
        optedIn: Boolean = true,
        physiology: FocusPhysiologyDao = mock(FocusPhysiologyDao::class.java),
        launcher: CaptureServiceLauncher = object : CaptureServiceLauncher { override fun start(sessionId: Long) {} }
    ): AndroidFocusPhysiologyController {
        val preferences = mock(HeartRateDevicePreferences::class.java)
        `when`(preferences.captureSession).thenReturn(flowOf(if (optedIn) 7L else null))
        `when`(preferences.address()).thenReturn("local-device")
        val availability = mock(HeartRateAvailability::class.java)
        `when`(availability.current()).thenReturn(readiness)
        val sessions = mock(FocusSessionDao::class.java)
        `when`(sessions.getActiveSession()).thenReturn(FocusSessionWithEvents(FocusSessionEntity(
            id = 7, planId = null, planTitleSnapshot = "test", mainTagId = null,
            mainTagNameSnapshot = "test", plannedStartAt = null, targetDurationSec = 1_500,
            startedAt = 1_000, endedAt = null, status = "FOCUSING", result = null, activeSlot = 1,
            createdAt = 1_000, updatedAt = 1_000), emptyList()))
        return AndroidFocusPhysiologyController(mock(Context::class.java), preferences, availability,
            sessions, physiology, mock(FocusPhysiologyWindowProcessor::class.java), launcher)
    }

    @Test fun concurrentStartsHaveOneOwnerAndOldStopDoesNotReleaseIt() = runTest {
        val controller = controller()
        val results = List(8) { async { controller.ensureRunning(7) } }.awaitAll()
        assertEquals(1, results.count { it == FocusPhysiologyStartResult.Started })
        assertEquals(7, results.count { it == FocusPhysiologyStartResult.AlreadyRunning })
        controller.stop(6)
        assertEquals(FocusPhysiologyStartResult.AnotherSessionRunning(7), controller.ensureRunning(8))
        assertEquals(FocusPhysiologyStartResult.AlreadyRunning, controller.ensureRunning(7))
    }

    @Test fun rememberedDeviceWithoutSessionOptInNeverStarts() = runTest {
        assertEquals(FocusPhysiologyStartResult.NotConfigured, controller(optedIn = false).ensureRunning(7))
    }

    @Test fun permissionAndBluetoothFailuresDoNotClaimOwnership() = runTest {
        assertEquals(FocusPhysiologyStartResult.PermissionRequired,
            controller(HeartRateAvailabilityState.PERMISSION_REQUIRED).ensureRunning(7))
        assertEquals(FocusPhysiologyStartResult.BluetoothOff,
            controller(HeartRateAvailabilityState.BLUETOOTH_OFF).ensureRunning(7))
    }

    @Test fun foregroundRejectionIsReportedAndCanBeRetried() = runTest {
        var reject = true
        val controller = controller(launcher = object : CaptureServiceLauncher {
            override fun start(sessionId: Long) { if (reject) throw IllegalStateException("rejected") }
        })
        assertEquals(FocusPhysiologyStartResult.Failed(FocusPhysiologyFailure.SERVICE_START_REJECTED),
            controller.ensureRunning(7))
        reject = false
        assertEquals(FocusPhysiologyStartResult.Started, controller.ensureRunning(7))
    }

    @Test fun observationIncludesLatestPersistedHeartRate() = runTest {
        val physiology = mock(FocusPhysiologyDao::class.java)
        `when`(physiology.observeLatestSample(7)).thenReturn(
            flowOf(
                FocusSensorSampleEntity(
                    sessionId = 7,
                    connectionGeneration = 1,
                    sequenceNo = 3,
                    receivedAt = 61_000,
                    heartRateBpm = 76,
                    rrSource = "DEVICE",
                    rrRawJson = "[819]",
                    energyExpended = null,
                    sensorContact = "DETECTED"
                )
            )
        )
        `when`(physiology.observeLatestWindow(7)).thenReturn(flowOf(null))

        val observed = controller(physiology = physiology).observe(7).first()

        assertEquals(76, observed.latestHeartRateBpm)
    }
}
