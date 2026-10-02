package com.scheduleplan.data.sync.focus

import com.google.gson.Gson
import java.util.UUID
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

enum class FocusClientState { PENDING, SYNCING, AUTH_REQUIRED, RETRYABLE_FAILURE,
    PERMANENT_FAILURE, POLICY_BLOCKED, COMPLETE }

data class FocusSyncTask(val localId: Long, val clientSessionId: String, val clientUpdatedAt: String,
    val backendIdentity: String, val state: FocusClientState = FocusClientState.PENDING,
    val manifestBody: String? = null, val serverSessionId: Long? = null,
    val remoteStatusJson: String? = null, val attemptCount: Int = 0, val nextAttemptAt: Long = 0,
    val lastErrorCode: String? = null, val leaseToken: String? = null)

interface FocusSyncStore {
    suspend fun due(now: Long): List<FocusSyncTask>
    suspend fun claim(localId: Long, token: String, now: Long): FocusSyncTask?
    suspend fun prepare(task: FocusSyncTask, rawAllowed: Boolean): PreparedFocusRevision
    suspend fun chunks(localId: Long): List<FocusChunkPayload>
    suspend fun save(task: FocusSyncTask): Boolean
    suspend fun release(localId: Long, token: String, now: Long)
    suspend fun replaceChunks(localId: Long, token: String, type: FocusDataType, chunks: List<FocusChunkPayload>)
}

interface FocusSyncTransport {
    suspend fun putManifest(clientId: String, body: String): FocusRemoteStatus
    suspend fun putChunk(clientId: String, chunk: FocusChunkPayload): FocusRemoteStatus
    suspend fun getStatus(clientId: String): FocusRemoteStatus
}

class FocusSynchronizer(private val store: FocusSyncStore, private val transport: FocusSyncTransport,
    private val enabled: Boolean, private val rawAllowed: Boolean, private val backendIdentity: String,
    private val now: () -> Long = System::currentTimeMillis, private val jitter: () -> Long = { (0L..5000L).random() }) {
    suspend fun syncDue() {
        if (!enabled) return
        for (candidate in store.due(now()).take(8)) {
            val token = UUID.randomUUID().toString()
            var task = store.claim(candidate.localId, token, now()) ?: continue
            try {
                if (task.backendIdentity != backendIdentity) throw FocusSyncFailure("BACKEND_TARGET_CHANGED")
                val prepared = store.prepare(task, rawAllowed)
                if (prepared.clientSessionId != task.clientSessionId || prepared.clientUpdatedAt != task.clientUpdatedAt)
                    throw FocusSyncFailure("LOCAL_REVISION_CHANGED")
                task = task.copy(manifestBody = prepared.manifestBody)
                if (!store.save(task)) throw FocusSyncFailure("LEASE_LOST")
                var status = if (task.serverSessionId == null && task.attemptCount == 0)
                    transport.putManifest(task.clientSessionId, prepared.manifestBody)
                else statusOrManifest(task, prepared)
                var chunks = store.chunks(task.localId)
                suspend fun accept(value: FocusRemoteStatus) {
                    validate(value, prepared, chunks, task.serverSessionId)
                    status = value
                    task = task.copy(serverSessionId = value.serverSessionId,
                        remoteStatusJson = Gson().toJson(value), lastErrorCode = null)
                    if (!store.save(task)) throw FocusSyncFailure("LEASE_LOST")
                }
                accept(status)
                var budget = 8
                for (type in FocusDataType.entries) {
                    val domain = status.domains.getValue(type.name)
                    if (domain.requiredRecords == 0 || domain.state == "COMPLETE") continue
                    if (type == FocusDataType.SENSOR_PACKETS && !rawAllowed)
                        throw FocusSyncFailure("RAW_POLICY_BLOCKED")
                    val domainChunks = chunks.filter { it.dataType == type }
                    if (domainChunks.sumOf { it.recordCount } != domain.requiredRecords)
                        throw FocusSyncFailure("LOCAL_OUTBOX_MISMATCH")
                    for (chunk in domainChunks) {
                        if (chunk.chunkIndex in status.domains.getValue(type.name).receivedChunks) continue
                        if (budget-- == 0) break
                        try { accept(transport.putChunk(task.clientSessionId, chunk)) }
                        catch (failure: FocusSyncFailure) {
                            when {
                                failure.httpStatus == 404 && failure.errorCode == "MANIFEST_NOT_FOUND" -> {
                                    accept(transport.putManifest(task.clientSessionId, prepared.manifestBody))
                                    throw FocusSyncFailure("SERVER_UNAVAILABLE", 503)
                                }
                                failure.errorCode == "RAW_PHYSIOLOGY_DISABLED" -> {
                                    accept(transport.getStatus(task.clientSessionId))
                                    if (status.domains.getValue(type.name).requiredRecords > 0)
                                        throw FocusSyncFailure("RAW_POLICY_BLOCKED")
                                    break
                                }
                                failure.httpStatus == 413 -> {
                                    accept(transport.getStatus(task.clientSessionId))
                                    val confirmed = status.domains.getValue(type.name)
                                    if (status.state == "COMPLETE" || confirmed.receivedChunks.isNotEmpty())
                                        throw FocusSyncFailure("PAYLOAD_LAYOUT_LOCKED")
                                    val limit = (domainChunks.maxOf { it.body.toByteArray().size } / 2)
                                    if (limit < 512) throw FocusSyncFailure("LOCAL_PAYLOAD_TOO_LARGE")
                                    val smaller = FocusSyncCodec.rechunk(task.clientSessionId, task.clientUpdatedAt,
                                        type, domainChunks.map { it.recordsJson }, limit)
                                    store.replaceChunks(task.localId, token, type, smaller)
                                    chunks = store.chunks(task.localId)
                                    throw FocusSyncFailure("SERVER_UNAVAILABLE", 503)
                                }
                                else -> throw failure
                            }
                        }
                    }
                    if (budget <= 0) break
                }
                accept(transport.getStatus(task.clientSessionId))
                task = task.copy(state = if (status.state == "COMPLETE") FocusClientState.COMPLETE else FocusClientState.PENDING,
                    nextAttemptAt = if (status.state == "COMPLETE") 0 else now() + 30_000L,
                    attemptCount = 0)
                if (!store.save(task)) throw FocusSyncFailure("LEASE_LOST")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                val failure = when (error) {
                    is FocusSyncFailure -> error
                    is IOException -> FocusSyncFailure("SERVER_UNAVAILABLE", 503)
                    is IllegalArgumentException -> FocusSyncFailure("LOCAL_INVALID_FIELD")
                    else -> FocusSyncFailure("LOCAL_STORAGE_FAILURE", 503)
                }
                val state = when {
                    failure.httpStatus == 401 -> FocusClientState.AUTH_REQUIRED
                    failure.errorCode == "RAW_POLICY_BLOCKED" -> FocusClientState.POLICY_BLOCKED
                    failure.httpStatus == 429 || failure.httpStatus in 500..599 ||
                        failure.errorCode == "CAPTURE_NOT_READY" -> FocusClientState.RETRYABLE_FAILURE
                    else -> FocusClientState.PERMANENT_FAILURE
                }
                val attempts = (task.attemptCount + 1).coerceAtMost(1000)
                val delays = longArrayOf(30_000, 120_000, 600_000, 1_800_000, 7_200_000, 14_400_000, 21_600_000)
                val delay = failure.retryAfterMillis?.coerceIn(0, 21_600_000)
                    ?: (delays[(attempts - 1).coerceAtMost(delays.lastIndex)] + jitter().coerceIn(0, 5000)).coerceAtMost(21_600_000)
                task = task.copy(state = state, attemptCount = attempts,
                    nextAttemptAt = now() + delay, lastErrorCode = failure.errorCode)
                store.save(task)
            } finally {
                withContext(NonCancellable) { store.release(task.localId, token, now()) }
            }
        }
    }

    private suspend fun statusOrManifest(task: FocusSyncTask, prepared: PreparedFocusRevision): FocusRemoteStatus =
        try { transport.getStatus(task.clientSessionId) }
        catch (failure: FocusSyncFailure) {
            if (failure.httpStatus == 404 && failure.errorCode == "MANIFEST_NOT_FOUND")
                transport.putManifest(task.clientSessionId, prepared.manifestBody) else throw failure
        }

    private fun validate(status: FocusRemoteStatus, prepared: PreparedFocusRevision,
        chunks: List<FocusChunkPayload>, previousServerId: Long?) {
        fun requireProtocol(value: Boolean) { if (!value) throw FocusSyncFailure("INVALID_SERVER_STATUS") }
        requireProtocol(status.serverSessionId > 0 && (previousServerId == null || previousServerId == status.serverSessionId))
        requireProtocol(status.clientSessionId == prepared.clientSessionId && status.clientUpdatedAt == prepared.clientUpdatedAt)
        requireProtocol(status.state in listOf("MANIFEST_ACCEPTED", "PARTIAL", "COMPLETE"))
        requireProtocol(status.domains.keys == FocusDataType.entries.map { it.name }.toSet())
        for (type in FocusDataType.entries) {
            val domain = status.domains.getValue(type.name)
            requireProtocol(domain.expectedRecords == prepared.expected.getValue(type))
            requireProtocol(domain.requiredRecords >= 0 && domain.receivedRecords in 0..domain.requiredRecords)
            requireProtocol(domain.receivedChunks.distinct().size == domain.receivedChunks.size)
            when (domain.state) {
                "RAW_DISABLED" -> requireProtocol(type == FocusDataType.SENSOR_PACKETS && domain.requiredRecords == 0 &&
                    domain.receivedRecords == 0 && domain.receivedChunks.isEmpty())
                "NOT_REQUIRED" -> requireProtocol(domain.expectedRecords == 0 && domain.requiredRecords == 0 &&
                    domain.receivedRecords == 0 && domain.receivedChunks.isEmpty())
                "PENDING", "COMPLETE" -> {
                    requireProtocol(domain.requiredRecords == domain.expectedRecords && domain.requiredRecords > 0)
                    val local = chunks.filter { it.dataType == type }
                    if (type != FocusDataType.SENSOR_PACKETS || rawAllowed || local.isNotEmpty()) {
                        requireProtocol(domain.receivedChunks.all { index -> local.any { it.chunkIndex == index } })
                        requireProtocol(local.filter { it.chunkIndex in domain.receivedChunks }.sumOf { it.recordCount } == domain.receivedRecords)
                    }
                    requireProtocol((domain.state == "COMPLETE") == (domain.receivedRecords == domain.requiredRecords))
                }
                else -> requireProtocol(false)
            }
        }
        requireProtocol((status.state == "COMPLETE") == status.domains.values.all { it.requiredRecords == it.receivedRecords })
    }
}
