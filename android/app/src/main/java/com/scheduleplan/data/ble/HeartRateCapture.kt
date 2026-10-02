package com.scheduleplan.data.ble

import com.scheduleplan.data.local.FocusPhysiologyMapper.toSampleEntity
import com.scheduleplan.data.local.dao.FocusPhysiologyDao
import com.scheduleplan.data.local.entity.FocusSensorSampleEntity
import com.scheduleplan.domain.focus.physiology.FocusPhysiologySnapshot
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyState
import com.scheduleplan.domain.focus.physiology.HeartRateMeasurementParseResult
import com.scheduleplan.domain.focus.physiology.HeartRateMeasurementParser
import com.scheduleplan.domain.focus.physiology.HeartRatePacket
import com.scheduleplan.domain.focus.physiology.RrSource
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import com.scheduleplan.data.local.entity.FocusSensorGapEntity

/** Serial owner of a session's incoming measurements. Never sends a behavior command. */
internal class HeartRateCapture(
    private val dao: FocusPhysiologyDao,
    private val transport: HeartRateTransport,
    private val sessionExists: suspend () -> Boolean,
    private val nextGeneration: suspend () -> Long,
    private val epochMillis: () -> Long,
    private val elapsedMillis: () -> Long,
    private val availability: () -> HeartRateAvailabilityState,
    private val publish: (FocusPhysiologySnapshot) -> Unit,
    private val onSamplesPersisted: suspend (throughMillis: Long) -> Unit = {},
    private val sessionEndMillis: suspend () -> Long? = { null }
) {
    @Volatile private var stopping = false

    fun requestStop() { stopping = true; transport.disconnect() }

    suspend fun run(sessionId: Long, address: String, recovery: Boolean) = coroutineScope {
        val batch = mutableListOf<FocusSensorSampleEntity>()
        var lastFlush = elapsedMillis()
        var lastPersistedAt = dao.observeLatestSample(sessionId).first()?.receivedAt
        var lastReceivedAt = lastPersistedAt
        var missingSince = elapsedMillis()
        suspend fun gap(reason: String, at: Long = lastPersistedAt ?: epochMillis()) {
            if (sessionEndMillis() != null) return
            if (sessionExists() && dao.getOpenGap(sessionId) == null) {
                dao.insertOpenGap(FocusSensorGapEntity(sessionId = sessionId, startedAt = at,
                    endedAt = null, reason = reason, openMarker = 1))
                missingSince = elapsedMillis()
            }
        }
        suspend fun flush() {
            if (batch.isNotEmpty() && sessionExists()) {
                val endedAt = sessionEndMillis()
                val accepted = batch.filter { endedAt == null || it.receivedAt <= endedAt }
                // ABORT failures are terminal; never retry a possibly committed batch blindly.
                batch.clear()
                if (accepted.isNotEmpty()) {
                    dao.insertSamples(accepted)
                    lastPersistedAt = accepted.last().receivedAt
                    onSamplesPersisted(requireNotNull(lastPersistedAt))
                    dao.getOpenGap(sessionId)?.takeIf { it.endedAt == null }?.let { open ->
                        val firstAfterGap = accepted.firstOrNull { it.receivedAt >= open.startedAt }
                        if (firstAfterGap != null) dao.closeOpenGap(sessionId, firstAfterGap.receivedAt)
                    }
                }
            }
            batch.clear()
            lastFlush = elapsedMillis()
        }
        var attempt = 0
        try {
          gap(if (recovery) "PROCESS_RECOVERY" else "INITIAL_CONNECT",
              if (recovery) lastPersistedAt ?: epochMillis() else epochMillis())
          while (!stopping) {
            val ready = availability()
            if (ready != HeartRateAvailabilityState.READY) {
                publish(FocusPhysiologySnapshot(sessionId, when (ready) {
                    HeartRateAvailabilityState.PERMISSION_REQUIRED -> FocusPhysiologyState.PERMISSION_REQUIRED
                    HeartRateAvailabilityState.BLUETOOTH_OFF -> FocusPhysiologyState.BLUETOOTH_OFF
                    else -> FocusPhysiologyState.UNAVAILABLE
                }))
                gap(if (ready == HeartRateAvailabilityState.PERMISSION_REQUIRED) "PERMISSION_REVOKED" else "BLUETOOTH_OFF")
                delay(250)
                continue
            }
            val generation = nextGeneration()
            if (stopping) break
            var sequence = 0L
            var lastValidElapsed: Long? = null
            var firstValidElapsed: Long? = null
            var subscribedAt: Long? = null
            var interruptedReason: String? = null
            var failureReason = "DISCONNECTED"
            publish(FocusPhysiologySnapshot(sessionId, if (elapsedMillis() - missingSince >= CaptureLimits.UNAVAILABLE_MS)
                FocusPhysiologyState.UNAVAILABLE else if (attempt == 0) FocusPhysiologyState.CONNECTING else FocusPhysiologyState.RECONNECTING))
            val input = Channel<HeartRateTransportEvent>(Channel.RENDEZVOUS)
            val producer = launch(start = CoroutineStart.LAZY) {
                try { transport.connect(address).collect { input.send(it) }; input.close() }
                catch (error: Exception) { input.close(error) }
            }
            producer.start()
            try {
            while (true) {
                if (stopping) transport.disconnect()
                if (!stopping && interruptedReason == null) {
                    val current = availability()
                    val reason = when {
                        current == HeartRateAvailabilityState.PERMISSION_REQUIRED -> "PERMISSION_REVOKED"
                        current != HeartRateAvailabilityState.READY -> "BLUETOOTH_OFF"
                        (lastValidElapsed ?: subscribedAt)?.let { elapsedMillis() - it >= CaptureLimits.SILENCE_MS } == true -> "NO_MEASUREMENT"
                        else -> null
                    }
                    if (reason != null) { interruptedReason = reason; transport.disconnect() }
                }
                val result = withTimeoutOrNull((CaptureLimits.FLUSH_MS - (elapsedMillis() - lastFlush)).coerceAtLeast(1)) {
                    input.receiveCatching()
                }
                if (result == null) { flush(); continue }
                if (result.isClosed) { result.exceptionOrNull()?.let { throw it }; break }
                val event = result.getOrThrow()
                if (event is HeartRateTransportEvent.Subscribed) subscribedAt = elapsedMillis()
                if (event is HeartRateTransportEvent.Measurement) {
                    sequence = Math.addExact(sequence, 1)
                    val parsed = HeartRateMeasurementParser.parse(event.value)
                    if (parsed is HeartRateMeasurementParseResult.Parsed) {
                        if (lastReceivedAt?.let { event.receivedAtMillis < it } == true) {
                            flush(); gap("CLOCK_ROLLBACK")
                            throw CaptureLinkException("CLOCK_ROLLBACK")
                        }
                        lastReceivedAt = event.receivedAtMillis
                        lastValidElapsed = elapsedMillis()
                        if (firstValidElapsed == null) firstValidElapsed = lastValidElapsed
                        if (elapsedMillis() - firstValidElapsed >= CaptureLimits.STABLE_MS) attempt = 0
                        batch += HeartRatePacket(sessionId, generation, sequence, event.receivedAtMillis,
                            parsed.measurement).toSampleEntity()
                        publish(FocusPhysiologySnapshot(sessionId,
                            if (parsed.measurement.rrSource == RrSource.DEVICE) FocusPhysiologyState.WARMING_UP_RR
                            else FocusPhysiologyState.STREAMING_BPM_ONLY, parsed.measurement.heartRateBpm))
                        if (batch.size >= CaptureLimits.BATCH_SIZE || elapsedMillis() - lastFlush >= CaptureLimits.FLUSH_MS) flush()
                    }
                }
            }
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                val linkFailure = error is CaptureLinkException ||
                    error is kotlinx.coroutines.TimeoutCancellationException || error is SecurityException ||
                    (error is kotlinx.coroutines.CancellationException && (stopping || interruptedReason != null))
                if (!linkFailure) throw error
                failureReason = when (error) {
                    is CaptureLinkException -> error.reason
                    is SecurityException -> "PERMISSION_REVOKED"
                    else -> "CONNECTION_TIMEOUT"
                }
            } finally {
                transport.disconnect()
                withContext(NonCancellable) { producer.cancelAndJoin(); flush() }
            }
            if (!stopping) {
                val reason = interruptedReason ?: failureReason
                gap(reason)
                if (reason in setOf("BUFFER_OVERFLOW", "CLOCK_ROLLBACK")) throw CaptureLinkException(reason)
                publish(FocusPhysiologySnapshot(sessionId, if (elapsedMillis() - missingSince >= CaptureLimits.UNAVAILABLE_MS)
                    FocusPhysiologyState.UNAVAILABLE else FocusPhysiologyState.RECONNECTING))
                val retryUntil = elapsedMillis() + if (reason == "INCOMPATIBLE_DEVICE") 30_000L
                    else CaptureLimits.RETRY_MS[attempt.coerceAtMost(CaptureLimits.RETRY_MS.lastIndex)]
                attempt = (attempt + 1).coerceAtMost(CaptureLimits.RETRY_MS.lastIndex)
                while (!stopping && elapsedMillis() < retryUntil) delay(minOf(100, retryUntil - elapsedMillis()))
            }
          }
        } finally {
            transport.disconnect()
            withContext(NonCancellable) {
                flush()
                if (stopping && sessionExists()) dao.getOpenGap(sessionId)?.takeIf { it.endedAt == null }?.let {
                    val endedAt = sessionEndMillis()
                    if (endedAt == null) dao.closeOpenGap(sessionId, maxOf(it.startedAt, epochMillis()))
                    else if (endedAt >= it.startedAt) dao.closeOpenGap(sessionId, endedAt)
                    Unit
                }
            }
        }
    }
}
