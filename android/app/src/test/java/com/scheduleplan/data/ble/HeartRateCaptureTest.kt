package com.scheduleplan.data.ble

import com.scheduleplan.data.local.dao.FocusPhysiologyDao
import com.scheduleplan.data.local.entity.FocusSensorSampleEntity
import com.scheduleplan.domain.focus.physiology.FocusPhysiologySnapshot
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.Assert.*
import org.junit.Test
import org.mockito.ArgumentMatchers.anyList
import org.mockito.Mockito.*
import com.scheduleplan.data.local.entity.FocusSensorGapEntity
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyLong

@OptIn(ExperimentalCoroutinesApi::class)
class HeartRateCaptureTest {
    @Test fun terminalFlushExcludesPacketsAfterTheActualSessionEnd() = runTest {
        val dao = mock(FocusPhysiologyDao::class.java)
        `when`(dao.observeLatestSample(7)).thenReturn(flowOf(null))
        val saved = mutableListOf<FocusSensorSampleEntity>()
        doAnswer { saved += it.getArgument<List<FocusSensorSampleEntity>>(0); null }
            .`when`(dao).insertSamples(anyList())
        val packets = Channel<HeartRateTransportEvent>(Channel.UNLIMITED)
        val transport = object : HeartRateTransport {
            override fun connect(address: String) = flow { for (packet in packets) emit(packet) }
            override fun disconnect() { packets.close() }
        }
        var endedAt: Long? = null
        val capture = HeartRateCapture(dao, transport, { true }, { 1L }, { 2000L },
            { testScheduler.currentTime }, { HeartRateAvailabilityState.READY }, {},
            sessionEndMillis = { endedAt })
        val job = launch { capture.run(7, "device", false) }
        runCurrent()
        packets.send(HeartRateTransportEvent.Measurement(byteArrayOf(0, 72), 2002))
        packets.send(HeartRateTransportEvent.Measurement(byteArrayOf(0, 73), 2011))
        runCurrent()
        endedAt = 2010
        capture.requestStop(); runCurrent(); job.join()
        assertEquals(listOf(2002L), saved.map { it.receivedAt })
    }
    @Test fun initialGapClosesOnlyWhenAValidMeasurementHasBeenPersisted() = runTest {
        val dao = mock(FocusPhysiologyDao::class.java)
        `when`(dao.observeLatestSample(7)).thenReturn(flowOf(null))
        var gap: FocusSensorGapEntity? = null
        doAnswer { gap = it.getArgument(0); 1L }.`when`(dao).insertOpenGap(
            any() ?: FocusSensorGapEntity(0, 7, 1_000, null, "INITIAL_CONNECT", 1))
        doAnswer { gap }.`when`(dao).getOpenGap(7)
        doAnswer { gap = gap?.copy(endedAt = it.getArgument(1), openMarker = null); 1 }
            .`when`(dao).closeOpenGap(anyLong(), anyLong())
        val packets = Channel<HeartRateTransportEvent>(Channel.UNLIMITED)
        val transport = object : HeartRateTransport {
            override fun connect(address: String) = flow { for (packet in packets) emit(packet) }
            override fun disconnect() { packets.close() }
        }
        val capture = HeartRateCapture(dao, transport, { true }, { 1L }, { 1_000L },
            { testScheduler.currentTime }, { HeartRateAvailabilityState.READY }, {})
        val job = launch { capture.run(7, "device", recovery = false) }
        runCurrent()
        packets.send(HeartRateTransportEvent.Subscribed)
        runCurrent()
        assertEquals(1_000L, gap?.startedAt)
        assertNull(gap?.endedAt)
        packets.send(HeartRateTransportEvent.Measurement(byteArrayOf(0, 72), 1_010))
        runCurrent(); advanceTimeBy(1_001); runCurrent()
        assertEquals(1_010L, gap?.endedAt)
        capture.requestStop(); runCurrent(); job.join()
    }

    @Test fun disconnectedLinkRetriesAfterOneSecondWithANewGeneration() = runTest {
        val dao = mock(FocusPhysiologyDao::class.java)
        `when`(dao.observeLatestSample(7)).thenReturn(flowOf(null))
        val starts = mutableListOf<Long>()
        val packets = Channel<HeartRateTransportEvent>(Channel.UNLIMITED)
        var generation = 0L
        val transport = object : HeartRateTransport {
            override fun connect(address: String) = flow {
                starts += testScheduler.currentTime
                if (starts.size == 1) throw CaptureLinkException("DISCONNECTED")
                for (packet in packets) emit(packet)
            }
            override fun disconnect() { if (starts.size > 1) packets.close() }
        }
        val capture = HeartRateCapture(dao, transport, { true }, { ++generation }, { 1_000L },
            { testScheduler.currentTime }, { HeartRateAvailabilityState.READY }, {})
        val job = launch { capture.run(7, "device", recovery = false) }
        runCurrent()
        advanceTimeBy(999); runCurrent()
        assertEquals(listOf(0L), starts)
        advanceTimeBy(1); runCurrent()
        assertEquals(listOf(0L, 1_000L), starts)
        assertEquals(2L, generation)
        capture.requestStop(); runCurrent(); job.join()
    }

    @Test fun partialBatchIsPersistedWithinOneSecondWithoutStopping() = runTest {
        val dao = mock(FocusPhysiologyDao::class.java)
        `when`(dao.observeLatestSample(7)).thenReturn(flowOf(null))
        val saved = mutableListOf<FocusSensorSampleEntity>()
        doAnswer { saved += it.getArgument<List<FocusSensorSampleEntity>>(0); null }
            .`when`(dao).insertSamples(anyList())
        val packets = Channel<HeartRateTransportEvent>(Channel.UNLIMITED)
        val transport = object : HeartRateTransport {
            override fun connect(address: String) = flow { for (packet in packets) emit(packet) }
            override fun disconnect() { packets.close() }
        }
        var processedThrough: Long? = null
        val capture = HeartRateCapture(dao, transport, { true }, { 1L }, { 1_000L },
            { testScheduler.currentTime }, { HeartRateAvailabilityState.READY }, {},
            { processedThrough = it })
        val job = launch { capture.run(7, "device", recovery = false) }
        runCurrent()
        packets.send(HeartRateTransportEvent.Measurement(byteArrayOf(0, 72), 1_002))
        runCurrent()
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(1, saved.size)
        assertEquals(1_002L, processedThrough)
        capture.requestStop()
        runCurrent()
        job.join()
    }

    @Test fun malformedConsumesSequenceButOnlyValidNativeDataIsSavedOnStop() = runTest {
        val dao = mock(FocusPhysiologyDao::class.java)
        `when`(dao.observeLatestSample(7)).thenReturn(flowOf(null))
        val saved = mutableListOf<FocusSensorSampleEntity>()
        doAnswer { saved += it.getArgument<List<FocusSensorSampleEntity>>(0); null }
            .`when`(dao).insertSamples(anyList())
        val packets = Channel<HeartRateTransportEvent>(Channel.UNLIMITED)
        val transport = object : HeartRateTransport {
            override fun connect(address: String) = flow { for (packet in packets) emit(packet) }
            override fun disconnect() { packets.close() }
        }
        val states = mutableListOf<FocusPhysiologySnapshot>()
        val capture = HeartRateCapture(dao, transport, { true }, { 9L }, { 1_000L },
            { testScheduler.currentTime }, { HeartRateAvailabilityState.READY }, { states += it })
        val job = launch { capture.run(7, "device", recovery = false) }
        runCurrent()
        packets.send(HeartRateTransportEvent.Subscribed)
        packets.send(HeartRateTransportEvent.Measurement(byteArrayOf(1), 1_001))
        packets.send(HeartRateTransportEvent.Measurement(byteArrayOf(0, 72), 1_002))
        packets.send(HeartRateTransportEvent.Measurement(byteArrayOf(16, 73, 0, 4), 1_003))
        runCurrent()
        assertEquals(FocusPhysiologyState.WARMING_UP_RR, states.last().state)
        capture.requestStop()
        runCurrent()
        job.join()
        assertEquals(listOf(2L, 3L), saved.map { it.sequenceNo })
        assertEquals(listOf(9L, 9L), saved.map { it.connectionGeneration })
        assertEquals(listOf("ABSENT", "DEVICE"), saved.map { it.rrSource })
        assertEquals("[1024]", saved.last().rrRawJson)
        assertNull(states.last().latestWindow)
    }
}
