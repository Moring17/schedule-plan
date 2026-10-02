package com.scheduleplan.data.sync.focus

import com.scheduleplan.domain.focus.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class FocusSynchronizerTest {
    @Test fun permanentFailureDoesNotBlockAnotherSession() = runBlocking {
        val first = MemoryFocusStore(prepared())
        val second = MemoryFocusStore(prepared(clientId = "018f0000-0000-7000-8000-000000000002"))
        second.task = second.task.copy(localId = 43)
        val stores = mapOf(42L to first, 43L to second)
        val store = object : FocusSyncStore {
            override suspend fun due(now: Long) = stores.values.flatMap { it.due(now) }
            override suspend fun claim(localId: Long, token: String, now: Long) = stores.getValue(localId).claim(localId, token, now)
            override suspend fun prepare(task: FocusSyncTask, rawAllowed: Boolean) = stores.getValue(task.localId).prepare(task, rawAllowed)
            override suspend fun chunks(localId: Long) = stores.getValue(localId).chunks(localId)
            override suspend fun save(task: FocusSyncTask) = stores.getValue(task.localId).save(task)
            override suspend fun release(localId: Long, token: String, now: Long) = stores.getValue(localId).release(localId, token, now)
            override suspend fun replaceChunks(localId: Long, token: String, type: FocusDataType, chunks: List<FocusChunkPayload>) = Unit
        }
        val good = SyntheticFocusTransport(second.prepared)
        val transport = object : FocusSyncTransport {
            override suspend fun putManifest(clientId: String, body: String): FocusRemoteStatus {
                if (clientId == first.prepared.clientSessionId) throw FocusSyncFailure("REVISION_CONFLICT", 409)
                return good.putManifest(clientId, body)
            }
            override suspend fun putChunk(clientId: String, chunk: FocusChunkPayload) = good.putChunk(clientId, chunk)
            override suspend fun getStatus(clientId: String) = good.getStatus(clientId)
        }
        FocusSynchronizer(store, transport, true, false, "synthetic", { 1000L }, { 0L }).syncDue()
        assertEquals(FocusClientState.PERMANENT_FAILURE, first.task.state)
        assertEquals(FocusClientState.COMPLETE, second.task.state)
        assertNull(first.task.leaseToken)
        assertNull(second.task.leaseToken)
    }
    @Test fun missingManifestOnRetryReusesFrozenBodyAndIdentity() = runBlocking {
        val store = MemoryFocusStore(prepared())
        store.task = store.task.copy(attemptCount = 1, state = FocusClientState.RETRYABLE_FAILURE)
        val remote = SyntheticFocusTransport(store.prepared)
        remote.statusMissingOnce = true
        FocusSynchronizer(store, remote, true, false, "synthetic", { 1000L }, { 0L }).syncDue()
        assertEquals(FocusClientState.COMPLETE, store.task.state)
        assertEquals(listOf(store.prepared.manifestBody), remote.manifestBodies)
    }
    @Test fun payloadRejectionAfterReceiptPreservesLayoutAndReportsPermanentFailure() = runBlocking {
        val store = MemoryFocusStore(prepared(eventCount = 251))
        val remote = SyntheticFocusTransport(store.prepared)
        remote.rejectChunkIndex = 1
        FocusSynchronizer(store, remote, true, false, "synthetic", { 1000L }, { 0L }).syncDue()
        assertEquals(FocusClientState.PERMANENT_FAILURE, store.task.state)
        assertEquals("PAYLOAD_LAYOUT_LOCKED", store.task.lastErrorCode)
        assertEquals(250, remote.receivedEventCount)
    }
    @Test fun authenticationFailureWaitsWithoutBlindRetry() = runBlocking {
        val store = MemoryFocusStore(prepared())
        val remote = SyntheticFocusTransport(store.prepared)
        remote.manifestFailure = FocusSyncFailure("AUTH_REQUIRED", 401)
        val sync = FocusSynchronizer(store, remote, true, false, "synthetic", { 1000L }, { 0L })
        sync.syncDue()
        assertEquals(FocusClientState.AUTH_REQUIRED, store.task.state)
        sync.syncDue()
        assertEquals(1, store.task.attemptCount)
    }
    @Test fun rawRequiredButClientDisabledIsNotReportedComplete() = runBlocking {
        val store = MemoryFocusStore(prepared(sensorCount = 2))
        FocusSynchronizer(store, SyntheticFocusTransport(store.prepared), true, false, "synthetic",
            { 1000L }, { 0L }).syncDue()
        assertEquals(FocusClientState.POLICY_BLOCKED, store.task.state)
        assertEquals("RAW_POLICY_BLOCKED", store.task.lastErrorCode)
    }
    @Test fun differentRemoteRevisionCannotMarkLocalTaskComplete() = runBlocking {
        val store = MemoryFocusStore(prepared())
        val remote = SyntheticFocusTransport(store.prepared)
        remote.wrongRevision = true
        FocusSynchronizer(store, remote, true, false, "synthetic", { 1000L }, { 0L }).syncDue()
        assertEquals(FocusClientState.PERMANENT_FAILURE, store.task.state)
        assertEquals("INVALID_SERVER_STATUS", store.task.lastErrorCode)
    }
    @Test fun disabledFeatureDoesNotTouchQueuedTask() = runBlocking {
        val store = MemoryFocusStore(prepared())
        FocusSynchronizer(store, SyntheticFocusTransport(store.prepared), false, false, "synthetic").syncDue()
        assertEquals(FocusClientState.PENDING, store.task.state)
        assertNull(store.task.serverSessionId)
    }
    @Test fun serverFailurePersistsExactRetryAfter() = runBlocking {
        val store = MemoryFocusStore(prepared())
        val remote = SyntheticFocusTransport(store.prepared)
        remote.manifestFailure = FocusSyncFailure("RATE_LIMITED", 429, 120_000)
        FocusSynchronizer(store, remote, true, false, "synthetic", { 1000L }, { 0L }).syncDue()
        assertEquals(FocusClientState.RETRYABLE_FAILURE, store.task.state)
        assertEquals(121_000L, store.task.nextAttemptAt)
    }
    @Test fun lostChunkResponseResumesWithoutDuplicatingAcceptedEvents() = runBlocking {
        var now = 1000L
        val store = MemoryFocusStore(prepared(eventCount = 251))
        val remote = SyntheticFocusTransport(store.prepared)
        remote.loseNextChunkResponse = true
        val sync = FocusSynchronizer(store, remote, true, false, "synthetic", { now }, { 0L })
        sync.syncDue()
        assertEquals(FocusClientState.RETRYABLE_FAILURE, store.task.state)
        now = store.task.nextAttemptAt
        sync.syncDue()
        assertEquals(FocusClientState.COMPLETE, store.task.state)
        assertEquals(251, remote.receivedEventCount)
    }
    @Test fun rawDisabledCompletesAllowedDomainsAndPersistsServerIdentity() = runBlocking {
        val store = MemoryFocusStore(prepared(sensorCount = 2, eventCount = 2))
        val remote = SyntheticFocusTransport(store.prepared, rawDisabled = true)
        FocusSynchronizer(store, remote, true, false, "synthetic", { 1000L }, { 0L }).syncDue()
        assertEquals(FocusClientState.COMPLETE, store.task.state)
        assertEquals(123L, store.task.serverSessionId)
        assertTrue(store.task.remoteStatusJson!!.contains("RAW_DISABLED"))
        assertEquals(0, remote.rawBodies.size)
    }

    private fun prepared(sensorCount: Int = 0, eventCount: Int = 0,
        clientId: String = "018f0000-0000-7000-8000-000000000001"): PreparedFocusRevision {
        val session = FocusSession(42, null, "Synthetic", null, "", null, 1500, 0, 1_500_000,
            FocusSessionStatus.COMPLETED, FocusSessionResult.COMPLETED, 0, 1_500_000)
        return FocusSessionSyncPackageBuilder().build(clientId,
            FocusSyncFacts(FocusSessionSnapshot(session, (1..eventCount).map {
                FocusEvent(it.toLong(), 42, FocusEventType.SESSION_STARTED, FocusEventSource.APP, 0, 0)
            }), sensorPacketCount = sensorCount))
    }
}

class MemoryFocusStore(val prepared: PreparedFocusRevision) : FocusSyncStore {
    var task = FocusSyncTask(42, prepared.clientSessionId, prepared.clientUpdatedAt, "synthetic",
        manifestBody = prepared.manifestBody)
    override suspend fun due(now: Long) = if (task.state in listOf(FocusClientState.PENDING,
        FocusClientState.RETRYABLE_FAILURE) && task.nextAttemptAt <= now) listOf(task) else emptyList()
    override suspend fun claim(localId: Long, token: String, now: Long): FocusSyncTask? {
        if (task.leaseToken != null) return null
        task = task.copy(leaseToken = token, state = FocusClientState.SYNCING)
        return task
    }
    override suspend fun prepare(task: FocusSyncTask, rawAllowed: Boolean) = prepared
    override suspend fun chunks(localId: Long) = prepared.chunks
    override suspend fun save(task: FocusSyncTask): Boolean {
        if (this.task.leaseToken != task.leaseToken) return false
        this.task = task; return true
    }
    override suspend fun release(localId: Long, token: String, now: Long) {
        if (task.leaseToken == token) task = task.copy(leaseToken = null,
            state = if (task.state == FocusClientState.SYNCING) FocusClientState.PENDING else task.state)
    }
    override suspend fun replaceChunks(localId: Long, token: String, type: FocusDataType,
        chunks: List<FocusChunkPayload>) = Unit
}

class SyntheticFocusTransport(val prepared: PreparedFocusRevision, val rawDisabled: Boolean = false) : FocusSyncTransport {
    var statusMissingOnce = false
    var rejectChunkIndex: Int? = null
    val manifestBodies = mutableListOf<String>()
    var manifestFailure: FocusSyncFailure? = null
    var wrongRevision = false
    val rawBodies = mutableListOf<String>()
    var loseNextChunkResponse = false
    private val accepted = mutableSetOf<Pair<FocusDataType, Int>>()
    val receivedEventCount get() = prepared.chunks.filter { it.dataType == FocusDataType.EVENTS &&
        (it.dataType to it.chunkIndex) in accepted }.sumOf { it.recordCount }
    override suspend fun putManifest(clientId: String, body: String): FocusRemoteStatus {
        manifestBodies += body
        manifestFailure?.let { throw it }; return status()
    }
    override suspend fun putChunk(clientId: String, chunk: FocusChunkPayload): FocusRemoteStatus {
        if (chunk.chunkIndex == rejectChunkIndex) throw FocusSyncFailure("PAYLOAD_TOO_LARGE", 413)
        if (chunk.dataType == FocusDataType.SENSOR_PACKETS) rawBodies += chunk.body
        accepted += chunk.dataType to chunk.chunkIndex
        if (loseNextChunkResponse) { loseNextChunkResponse = false; throw IOException("synthetic lost response") }
        return status()
    }
    override suspend fun getStatus(clientId: String): FocusRemoteStatus {
        if (statusMissingOnce) { statusMissingOnce = false; throw FocusSyncFailure("MANIFEST_NOT_FOUND", 404) }
        return status()
    }
    private fun status(): FocusRemoteStatus {
        val domains = FocusDataType.entries.associate { type ->
            val count = prepared.expected.getValue(type)
            val received = prepared.chunks.filter { it.dataType == type && (type to it.chunkIndex) in accepted }
            val required = if (type == FocusDataType.SENSOR_PACKETS && rawDisabled) 0 else count
            type.name to FocusDomainStatus(count, required, received.sumOf { it.recordCount },
                received.map { it.chunkIndex }, if (type == FocusDataType.SENSOR_PACKETS && rawDisabled) "RAW_DISABLED"
                    else if (count == 0) "NOT_REQUIRED" else if (received.sumOf { it.recordCount } == count) "COMPLETE" else "PENDING")
        }
        return FocusRemoteStatus(123, prepared.clientSessionId,
            if (wrongRevision) "1970-01-01T00:00:00.000Z" else prepared.clientUpdatedAt,
            if (domains.values.all { it.requiredRecords == it.receivedRecords }) "COMPLETE" else "PARTIAL", domains)
    }
}
