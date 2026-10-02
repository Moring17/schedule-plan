package com.scheduleplan.data.sync.focus

import androidx.room.withTransaction
import com.google.gson.JsonParser
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.local.FocusPhysiologyMapper.toHeartRatePacket
import com.scheduleplan.data.local.entity.*
import com.scheduleplan.domain.focus.*
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomFocusSyncStore @Inject constructor(private val db: AppDatabase,
    private val readiness: FocusCaptureReadiness) : FocusSyncStore {
    private val dao get() = db.focusSyncDao()
    fun inTransaction() = db.inTransaction()
    suspend fun hasPending() = dao.hasPending()

    suspend fun enqueueTerminalSession(localId: Long, backend: String) = db.withTransaction {
        val session = db.focusSessionDao().getSession(localId)?.session ?: return@withTransaction
        if (session.status !in listOf("COMPLETED", "ENDED")) return@withTransaction
        dao.insertState(FocusSessionSyncStateEntity(localId, UUID.randomUUID().toString(),
            FocusSyncCodec.timestamp(session.updatedAt), backend, createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()))
    }
    suspend fun wakeAuthentication(backend: String) = dao.wakeAuthentication(backend)
    fun observeState(localId: Long) = dao.observeState(localId)
    override suspend fun due(now: Long) = dao.due(now).map(::task)
    override suspend fun claim(localId: Long, token: String, now: Long): FocusSyncTask? = db.withTransaction {
        if (dao.claim(localId, token, now, now + 15 * 60_000) != 1) null else dao.state(localId)?.let(::task)
    }
    override suspend fun prepare(task: FocusSyncTask, rawAllowed: Boolean): PreparedFocusRevision = db.withTransaction {
        val row = requireNotNull(dao.state(task.localId))
        if (row.leaseToken != task.leaseToken) throw FocusSyncFailure("LEASE_LOST")
        if (row.codecVersion != FocusSyncCodec.VERSION) throw FocusSyncFailure("LOCAL_CODEC_VERSION_UNSUPPORTED")
        if (row.manifestBody != null) return@withTransaction restored(row, chunks(task.localId))
        readiness.requireReady(task.localId)
        val stored = requireNotNull(db.focusSessionDao().getSession(task.localId))
        val session = stored.session
        require(session.endedAt != null)
        if (FocusSyncCodec.timestamp(session.updatedAt) != row.clientUpdatedAt) throw FocusSyncFailure("LOCAL_REVISION_CHANGED")
        val physiology = db.focusPhysiologyDao()
        require(!physiology.hasOutOfRangePackets(task.localId, session.startedAt, session.endedAt))
        val windows = physiology.allWindows(task.localId)
        val facts = FocusSyncFacts(
            snapshot = FocusSessionSnapshot(FocusSession(session.id, session.planId, session.planTitleSnapshot,
                session.mainTagId, session.mainTagNameSnapshot, session.plannedStartAt, session.targetDurationSec,
                session.startedAt, session.endedAt, FocusSessionStatus.valueOf(session.status),
                session.result?.let(FocusSessionResult::valueOf), session.createdAt, session.updatedAt),
                stored.events.map { FocusEvent(it.id, it.sessionId, FocusEventType.valueOf(it.type),
                    FocusEventSource.valueOf(it.source), it.startedAt, it.endedAt, it.reason) }),
            planServerId = session.planId?.let { db.planDao().getPlanEntityById(it) }
                ?.takeIf { it.deletedAt == null }?.serverId,
            tagServerId = session.mainTagId?.let { db.tagDao().getTagById(it)?.serverId },
            sensorPacketCount = physiology.packetCount(task.localId), hasDeviceRr = physiology.hasDeviceRr(task.localId),
            gaps = physiology.allGaps(task.localId).map {
                SensorGapRecord(it.id.toString(), FocusSyncCodec.timestamp(it.startedAt),
                    FocusSyncCodec.timestamp(requireNotNull(it.endedAt)), gapReason(it.reason))
            },
            windows = windows.map { HrvWindowRecord(FocusSyncCodec.timestamp(it.windowStartedAt),
                FocusSyncCodec.timestamp(it.windowEndedAt), it.meanHeartRateBpm, it.validRrCount, it.totalRrCount,
                it.coverage, it.rejectionRatio, it.quality, reasons(it.qualityReasonsJson), it.rmssdMillis,
                it.lnRmssd, it.sdnnMillis, it.hrvAlgorithmVersion, it.baselineMeanHeartRateBpm,
                it.baselineLnRmssd, it.currentLoadScore, it.trend, reasons(it.trendReasonsJson), it.trendAlgorithmVersion) },
            suggestions = windows.filter { it.suggestionStatus != null }.map {
                LocalSuggestionRecord(FocusSyncCodec.timestamp(it.windowEndedAt), requireNotNull(it.suggestionDurationMinutes),
                    FocusSyncCodec.timestamp(requireNotNull(it.suggestionGeneratedAt)), requireNotNull(it.suggestionStatus),
                    it.suggestionRespondedAt?.let(FocusSyncCodec::timestamp))
            })
        var prepared = FocusSessionSyncPackageBuilder().build(row.clientSessionId, facts)
        if (rawAllowed) {
            val rawChunks = mutableListOf<FocusChunkPayload>()
            var offset = 0
            while (offset < facts.sensorPacketCount) {
                val page = physiology.packetPage(task.localId, 250, offset)
                require(page.isNotEmpty())
                val packets = page.map { entity ->
                    val packet = entity.toHeartRatePacket()
                    require(packet.connectionGeneration in 1..Int.MAX_VALUE.toLong())
                    val value = packet.measurement
                    SensorPacketRecord(packet.connectionGeneration.toInt(), packet.sequenceNo,
                        FocusSyncCodec.timestamp(packet.receivedAtMillis), value.heartRateBpm, value.rrSource.name,
                        value.rrRaw, value.energyExpended, value.sensorContact.name)
                }
                rawChunks += FocusSyncCodec.chunks(row.clientSessionId, row.clientUpdatedAt, FocusDataType.SENSOR_PACKETS, packets)
                offset += page.size
            }
            prepared = prepared.copy(chunks = prepared.chunks + FocusSyncCodec.reindex(row.clientSessionId, row.clientUpdatedAt, rawChunks))
        }
        dao.insertChunks(prepared.chunks.map { entity(task.localId, task.clientUpdatedAt, it) })
        dao.updateState(row.copy(manifestBody = prepared.manifestBody, updatedAt = System.currentTimeMillis()))
        prepared
    }

    override suspend fun chunks(localId: Long): List<FocusChunkPayload> = dao.chunks(localId).map {
        require(it.body.toByteArray(Charsets.UTF_8).size <= FocusSyncCodec.MAX_BODY_BYTES)
        require(FocusSyncCodec.sha256(it.recordsJson) == it.recordsSha256)
        FocusChunkPayload(FocusDataType.valueOf(it.dataType), it.chunkIndex, it.totalChunks,
            it.recordCount, it.recordsSha256, it.recordsJson, it.body)
    }
    override suspend fun save(task: FocusSyncTask): Boolean = db.withTransaction {
        val row = dao.state(task.localId) ?: return@withTransaction false
        if (row.leaseToken != task.leaseToken || task.leaseToken == null) return@withTransaction false
        require(row.manifestBody == null || task.manifestBody == null || row.manifestBody == task.manifestBody)
        dao.updateState(row.copy(state = task.state.name, manifestBody = row.manifestBody ?: task.manifestBody,
            serverSessionId = task.serverSessionId, remoteStatusJson = task.remoteStatusJson,
            attemptCount = task.attemptCount, nextAttemptAt = task.nextAttemptAt,
            lastErrorCode = task.lastErrorCode, updatedAt = System.currentTimeMillis()))
        true
    }
    override suspend fun release(localId: Long, token: String, now: Long) { dao.release(localId, token) }
    override suspend fun replaceChunks(localId: Long, token: String, type: FocusDataType,
        chunks: List<FocusChunkPayload>) = db.withTransaction {
        val row = requireNotNull(dao.state(localId))
        if (row.leaseToken != token) throw FocusSyncFailure("LEASE_LOST")
        dao.deleteDomainChunks(localId, type.name)
        dao.insertChunks(chunks.map { entity(localId, row.clientUpdatedAt, it) })
    }
    private fun restored(row: FocusSessionSyncStateEntity, chunks: List<FocusChunkPayload>): PreparedFocusRevision {
        val manifest = JsonParser.parseString(requireNotNull(row.manifestBody)).asJsonObject
        require(manifest["clientSessionId"].asString == row.clientSessionId &&
            manifest["clientUpdatedAt"].asString == row.clientUpdatedAt)
        val counts = manifest["expectedRecords"].asJsonObject
        return PreparedFocusRevision(row.clientSessionId, row.clientUpdatedAt, row.manifestBody,
            FocusDataType.entries.associateWith { counts[it.countField].asInt }, chunks)
    }
    private fun task(row: FocusSessionSyncStateEntity) = FocusSyncTask(row.localSessionId, row.clientSessionId,
        row.clientUpdatedAt, row.backendIdentity, FocusClientState.valueOf(row.state), row.manifestBody,
        row.serverSessionId, row.remoteStatusJson, row.attemptCount, row.nextAttemptAt, row.lastErrorCode, row.leaseToken)
    private fun entity(id: Long, revision: String, chunk: FocusChunkPayload) = FocusSyncChunkEntity(id, revision,
        chunk.dataType.name, chunk.chunkIndex, chunk.totalChunks, chunk.recordCount, chunk.recordsSha256, chunk.recordsJson, chunk.body)
    private fun reasons(value: String) = JsonParser.parseString(value).asJsonArray.map {
        require(it.isJsonPrimitive && it.asJsonPrimitive.isString); it.asString
    }.distinct().sorted()
    private fun gapReason(reason: String): String = when (reason) {
        "INITIAL_CONNECT" -> "CONNECTING"
        "PERMISSION_REVOKED" -> "PERMISSION_REQUIRED"
        "DISCONNECTED", "CONNECTING", "CONNECTION_FAILED", "BLUETOOTH_OFF", "PERMISSION_REQUIRED",
        "INCOMPATIBLE_DEVICE", "SERVICE_STOPPED", "STORAGE_UNAVAILABLE" -> reason
        else -> "OTHER"
    }
}
