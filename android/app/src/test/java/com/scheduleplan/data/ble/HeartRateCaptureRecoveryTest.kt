package com.scheduleplan.data.ble

import com.scheduleplan.data.local.dao.FocusPhysiologyDao
import com.scheduleplan.data.local.entity.FocusSensorGapEntity
import com.scheduleplan.data.local.entity.FocusSensorSampleEntity
import com.scheduleplan.domain.focus.physiology.FocusPhysiologySnapshot
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.Assert.*
import org.junit.Test
import org.mockito.ArgumentMatchers.*
import org.mockito.Mockito.*

@OptIn(ExperimentalCoroutinesApi::class)
class HeartRateCaptureRecoveryTest {
    @Test fun stopDoesNotHideAStorageFailureWhileDrainingAFullBatch() = runTest {
        val rig = Rig(this).apply { setup(); storageFails = true }
        var failed = false
        val job = launch {
            try { rig.capture.run(7, "device", false) } catch (_: IllegalStateException) { failed = true }
        }
        runCurrent()
        repeat(20) { rig.input().send(HeartRateTransportEvent.Measurement(byteArrayOf(0, 72), 1_000L + it)) }
        rig.capture.requestStop(); runCurrent(); job.join()
        assertTrue(failed)
        assertTrue(rig.saved.isEmpty())
    }

    @Test fun overflowFlushesAcceptedPacketsAndLeavesAnExplicitGapWithoutRetrying() = runTest {
        val rig = Rig(this).apply { setup() }
        var reason: String? = null
        val job = launch {
            try { rig.capture.run(7, "device", false) } catch (error: CaptureLinkException) { reason = error.reason }
        }
        runCurrent()
        rig.input().send(HeartRateTransportEvent.Measurement(byteArrayOf(0, 72), 1_001))
        rig.input().close(CaptureLinkException("BUFFER_OVERFLOW"))
        runCurrent(); job.join()
        assertEquals("BUFFER_OVERFLOW", reason)
        assertEquals(1, rig.saved.size)
        assertEquals("BUFFER_OVERFLOW", rig.gaps.last().reason)
        assertNull(rig.gaps.last().endedAt)
        assertEquals(1, rig.connections.size)
    }

    @Test fun backwardsWallClockIsReportedWithoutRewritingSampleTime() = runTest {
        val rig = Rig(this).apply { setup() }
        var reason: String? = null
        val job = launch {
            try { rig.capture.run(7, "device", false) } catch (error: CaptureLinkException) { reason = error.reason }
        }
        runCurrent()
        rig.input().send(HeartRateTransportEvent.Measurement(byteArrayOf(0, 72), 1_010))
        rig.input().send(HeartRateTransportEvent.Measurement(byteArrayOf(0, 72), 1_005))
        runCurrent(); job.join()
        assertEquals("CLOCK_ROLLBACK", reason)
        assertEquals(listOf(1_010L), rig.saved.map { it.receivedAt })
        assertEquals("CLOCK_ROLLBACK", rig.gaps.last().reason)
    }

    @Test fun silenceReconnectsAndSubscriptionDoesNotCloseTheMissingInterval() = runTest {
        val rig = Rig(this).apply { setup() }
        val job = launch { rig.capture.run(7, "device", false) }
        runCurrent()
        rig.input().send(HeartRateTransportEvent.Subscribed)
        runCurrent(); advanceTimeBy(15_001); runCurrent()
        assertTrue(rig.states.any { it.state == FocusPhysiologyState.RECONNECTING })
        assertEquals(1, rig.gaps.size)
        assertNull(rig.gaps.single().endedAt)
        advanceTimeBy(1_001); runCurrent()
        assertEquals(2, rig.connections.size)
        rig.capture.requestStop(); runCurrent(); job.join()
    }

    @Test fun stopDrainsAcceptedPacketsAndDeletedSessionsDiscardPendingData() = runTest {
        val rig = Rig(this).apply { setup() }
        val job = launch { rig.capture.run(7, "device", false) }
        runCurrent()
        repeat(25) { rig.input().send(HeartRateTransportEvent.Measurement(byteArrayOf(0, 72), 1_000L + it)) }
        rig.capture.requestStop(); runCurrent(); job.join()
        assertEquals(25, rig.saved.size)
        val deleted = Rig(this).apply { setup() }
        val other = launch { deleted.capture.run(7, "device", false) }
        runCurrent()
        deleted.input().send(HeartRateTransportEvent.Measurement(byteArrayOf(0, 72), 2_000))
        runCurrent(); deleted.exists = false
        deleted.capture.requestStop(); runCurrent(); other.join()
        assertTrue(deleted.saved.isEmpty())
    }

    @Test fun databaseFailureStopsInsteadOfIgnoringOrRetryingSamples() = runTest {
        val rig = Rig(this).apply { setup(); storageFails = true }
        var failed = false
        val job = launch {
            try { rig.capture.run(7, "device", false) } catch (_: IllegalStateException) { failed = true }
        }
        runCurrent()
        rig.input().send(HeartRateTransportEvent.Measurement(byteArrayOf(0, 72), 1_001))
        runCurrent(); advanceTimeBy(1_001); runCurrent(); job.join()
        assertTrue(failed)
        assertEquals(1, rig.connections.size)
        assertTrue(rig.saved.isEmpty())
    }

    @Test fun permissionRevocationClosesLinkAndWaitsWithoutReconnectStorm() = runTest {
        val rig = Rig(this).apply { setup() }
        val job = launch { rig.capture.run(7, "device", false) }
        runCurrent()
        rig.ready = HeartRateAvailabilityState.PERMISSION_REQUIRED
        advanceTimeBy(3_001); runCurrent()
        assertEquals(FocusPhysiologyState.PERMISSION_REQUIRED, rig.states.last().state)
        assertEquals(1, rig.connections.size)
        rig.capture.requestStop(); advanceTimeBy(251); runCurrent(); job.join()
    }

    @Test fun recoveryReusesOpenGapAndKeepsNewConnectionIdentity() = runTest {
        val rig = Rig(this).apply { setup(); gaps += FocusSensorGapEntity(1, 7, 900, null, "PROCESS_RECOVERY", 1) }
        val job = launch { rig.capture.run(7, "device", true) }
        runCurrent()
        rig.input().send(HeartRateTransportEvent.Measurement(byteArrayOf(0, 72), 1_001))
        runCurrent(); advanceTimeBy(1_001); runCurrent()
        assertEquals(1, rig.gaps.size)
        assertEquals(1_001L, rig.gaps.single().endedAt)
        assertEquals(11L, rig.saved.single().connectionGeneration)
        rig.capture.requestStop(); runCurrent(); job.join()
    }

    private class Rig(private val scope: TestScope) {
        val dao = mock(FocusPhysiologyDao::class.java)
        val connections = mutableListOf<Channel<HeartRateTransportEvent>>()
        val states = mutableListOf<FocusPhysiologySnapshot>()
        val saved = mutableListOf<FocusSensorSampleEntity>()
        val gaps = mutableListOf<FocusSensorGapEntity>()
        var ready = HeartRateAvailabilityState.READY
        var exists = true
        var storageFails = false
        var generation = 10L
        fun input() = connections.last()
        val transport = object : HeartRateTransport {
            override fun connect(address: String) = flow {
                val packets = Channel<HeartRateTransportEvent>(256)
                connections += packets
                for (packet in packets) emit(packet)
            }
            override fun disconnect() { connections.lastOrNull()?.close() }
        }
        val capture = HeartRateCapture(dao, transport, { exists }, { ++generation },
            { 1_000 + scope.testScheduler.currentTime }, { scope.testScheduler.currentTime }, { ready }, { states += it })
        suspend fun setup() {
            `when`(dao.observeLatestSample(7)).thenReturn(flowOf(null))
            doAnswer { gaps.firstOrNull { it.endedAt == null } }.`when`(dao).getOpenGap(7)
            doAnswer { gaps += it.getArgument<FocusSensorGapEntity>(0); 1L }.`when`(dao).insertOpenGap(
                any() ?: FocusSensorGapEntity(0, 7, 0, null, "test", 1))
            doAnswer { call ->
                val index = gaps.indexOfFirst { it.endedAt == null }
                if (index >= 0) gaps[index] = gaps[index].copy(endedAt = call.getArgument(1), openMarker = null)
                if (index >= 0) 1 else 0
            }.`when`(dao).closeOpenGap(anyLong(), anyLong())
            doAnswer {
                if (storageFails) throw IllegalStateException("storage unavailable")
                saved += it.getArgument<List<FocusSensorSampleEntity>>(0); null
            }.`when`(dao).insertSamples(anyList())
        }
    }
}
