package com.scheduleplan.data.ble

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout

/** Engineering limits, unrelated to the D1 physiological scoring policy. */
internal object CaptureLimits {
    const val SCAN_MS = 10_000L
    const val CONNECT_MS = 15_000L
    const val OPERATION_MS = 10_000L
    const val SILENCE_MS = 15_000L
    const val STABLE_MS = 30_000L
    const val UNAVAILABLE_MS = 120_000L
    const val FLUSH_MS = 1_000L
    const val BATCH_SIZE = 20
    const val QUEUE_SIZE = 256
    val RETRY_MS = listOf(1_000L, 2_000L, 5_000L, 10_000L, 30_000L)
}

internal data class GattMeasurement(val value: ByteArray, val receivedAtMillis: Long)

/** One driver instance owns exactly one Android GATT connection. */
internal interface HeartRateGattDriver {
    suspend fun connect(address: String)
    suspend fun discoverHeartRate()
    suspend fun subscribe()
    val measurements: Flow<GattMeasurement>
    fun close()
}

internal sealed interface HeartRateTransportEvent {
    data object Subscribed : HeartRateTransportEvent
    data class Measurement(val value: ByteArray, val receivedAtMillis: Long) : HeartRateTransportEvent
}

internal interface HeartRateTransport {
    /** Cold, single-owner flow. Cancellation closes the connection before returning. */
    fun connect(address: String): Flow<HeartRateTransportEvent>
    /** Stop admission, then let the active flow drain already accepted measurements. */
    fun disconnect()
}

internal class GattHeartRateTransport(
    private val createDriver: () -> HeartRateGattDriver
) : HeartRateTransport {
    @Volatile private var active: HeartRateGattDriver? = null
    override fun disconnect() { active?.close() }
    override fun connect(address: String): Flow<HeartRateTransportEvent> = flow {
        val driver = createDriver()
        check(active == null) { "A connection is already active" }
        active = driver
        try {
            withTimeout(CaptureLimits.CONNECT_MS) { driver.connect(address) }
            withTimeout(CaptureLimits.OPERATION_MS) { driver.discoverHeartRate() }
            withTimeout(CaptureLimits.OPERATION_MS) { driver.subscribe() }
            emit(HeartRateTransportEvent.Subscribed)
            driver.measurements.collect {
                emit(HeartRateTransportEvent.Measurement(it.value, it.receivedAtMillis))
            }
        } finally {
            driver.close()
            active = null
        }
    }
}

internal class CaptureLinkException(val reason: String) : Exception(reason)
