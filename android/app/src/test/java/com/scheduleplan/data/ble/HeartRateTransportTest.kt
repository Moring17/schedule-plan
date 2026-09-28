package com.scheduleplan.data.ble

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HeartRateTransportTest {
    @Test fun closingOldConnectionCannotFeedTheNextConnection() = runTest {
        val old = ScriptedGatt()
        val next = ScriptedGatt()
        val drivers = ArrayDeque(listOf(old, next))
        val transport = GattHeartRateTransport { drivers.removeFirst() }
        val first = launch { transport.connect("device").collect {} }
        runCurrent(); first.cancel(); runCurrent()
        val events = mutableListOf<HeartRateTransportEvent>()
        val second = launch { transport.connect("device").collect { events += it } }
        runCurrent()
        assertTrue(old.input.trySend(GattMeasurement(byteArrayOf(0, 99), 1)).isFailure)
        next.input.send(GattMeasurement(byteArrayOf(0, 72), 2)); runCurrent()
        assertEquals(listOf(2L), events.filterIsInstance<HeartRateTransportEvent.Measurement>().map { it.receivedAtMillis })
        second.cancel(); runCurrent()
    }

    @Test fun stalledConnectionTimesOutAndClosesWithoutClaimingSubscription() = runTest {
        val driver = ScriptedGatt(stallConnection = true)
        val events = mutableListOf<HeartRateTransportEvent>()
        var failure: Throwable? = null
        val job = launch {
            try { GattHeartRateTransport { driver }.connect("device").collect { events += it } }
            catch (error: Throwable) { failure = error }
        }
        runCurrent()
        advanceTimeBy(15_001)
        runCurrent()
        assertTrue(job.isCompleted)
        assertNotNull(failure)
        assertTrue(events.isEmpty())
        assertTrue(driver.closed)
    }

    @Test fun failedSubscriptionClosesAndDoesNotEmitMeasurements() = runTest {
        val driver = ScriptedGatt(rejectSubscription = true)
        val events = mutableListOf<HeartRateTransportEvent>()
        var reason: String? = null
        try { GattHeartRateTransport { driver }.connect("device").collect { events += it } }
        catch (error: CaptureLinkException) { reason = error.reason }
        assertEquals("SUBSCRIBE_REJECTED", reason)
        assertTrue(events.isEmpty())
        assertTrue(driver.closed)
    }

    @Test fun subscriptionIsNotAMeasurementAndClosingReleasesConnection() = runTest {
        val driver = ScriptedGatt()
        val transport = GattHeartRateTransport { driver }
        val events = mutableListOf<HeartRateTransportEvent>()
        val job = launch { transport.connect("local-device").collect { events += it } }
        runCurrent()
        assertEquals(listOf(HeartRateTransportEvent.Subscribed), events)
        driver.input.send(GattMeasurement(byteArrayOf(0, 72), 1234))
        runCurrent()
        val measurement = events.last() as HeartRateTransportEvent.Measurement
        assertEquals(1234L, measurement.receivedAtMillis)
        assertArrayEquals(byteArrayOf(0, 72), measurement.value)
        job.cancel()
        runCurrent()
        assertTrue(driver.closed)
    }

    private class ScriptedGatt(
        private val stallConnection: Boolean = false,
        private val rejectSubscription: Boolean = false
    ) : HeartRateGattDriver {
        val input = Channel<GattMeasurement>(Channel.UNLIMITED)
        var closed = false
        override suspend fun connect(address: String) { if (stallConnection) awaitCancellation() }
        override suspend fun discoverHeartRate() = Unit
        override suspend fun subscribe() { if (rejectSubscription) throw CaptureLinkException("SUBSCRIBE_REJECTED") }
        override val measurements: Flow<GattMeasurement> = input.receiveAsFlow()
        override fun close() { closed = true; input.close() }
    }
}
