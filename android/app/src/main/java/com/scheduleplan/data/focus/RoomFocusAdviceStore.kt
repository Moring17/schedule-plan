package com.scheduleplan.data.focus

import androidx.room.withTransaction
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.scheduleplan.BuildConfig
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.local.entity.*
import com.scheduleplan.data.sync.focus.FocusSyncCodec
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomFocusAdviceStore @Inject constructor(private val db: AppDatabase) {
    private val dao get() = db.focusAdviceDao()
    private val backend get() = BuildConfig.API_BASE_URL
    private val gson = Gson()
    fun observeAdvice() = dao.observeAdvice(backend).map { rows -> rows.map { decode(it.json) } }
    fun observeApplications() = dao.observeApplications(backend)
    suspend fun localAdvice(id: Long) = dao.advice(backend, id)?.let { decode(it.json) }
    suspend fun save(view: FocusAdviceView) = dao.saveAdvice(FocusAdviceEntity(backend, view.id, gson.toJson(view)))

    /** Must execute inside the controller's start transaction. Failure rolls back the session. */
    suspend fun captureStart(adviceId: Long, session: FocusSessionEntity, tagServerId: Long?) {
        val view = localAdvice(adviceId) ?: throw FocusReportFailure("ADVICE_NOT_FOUND")
        require(view.state in setOf("ACCEPTED", "APPLIED")) { "请先采纳该建议" }
        require(tagServerId == view.candidate.evidenceRef.primaryTagId) { "主标签与建议不一致，请重新选择" }
        require(session.startedAt >= FocusSyncCodec.millis(requireNotNull(view.decidedAt))) { "会话开始时间早于采纳时间" }
        if (view.candidate.kind == "TRY_TARGET_DURATION") {
            require(session.targetDurationSec == requireNotNull(view.candidate.parameter) * 60L) { "目标时长与建议不一致；请移除建议关联后开始" }
        }
        dao.insertApplication(FocusAdviceApplicationEntity(backend, session.id, adviceId, UUID.randomUUID().toString()))
    }

    suspend fun prepareApplication(candidate: FocusAdviceApplicationEntity): String? = db.withTransaction {
        require(candidate.backendIdentity == backend)
        val row = dao.application(backend, candidate.localSessionId) ?: return@withTransaction null
        if (row.state !in setOf("WAITING_SESSION", "PENDING", "AUTH_REQUIRED")) return@withTransaction null
        val session = db.focusSessionDao().getSession(row.localSessionId)?.session ?: return@withTransaction null
        if (session.endedAt == null || session.status !in setOf("COMPLETED", "ENDED")) return@withTransaction null
        val sync = db.focusSyncDao().state(row.localSessionId) ?: return@withTransaction null
        if (sync.state != "COMPLETE") return@withTransaction null
        if (sync.backendIdentity != backend || sync.serverSessionId == null || sync.serverSessionId <= 0 ||
            sync.clientUpdatedAt != FocusSyncCodec.timestamp(session.updatedAt)) throw FocusReportFailure("APPLICATION_IDENTITY_MISMATCH", 409)
        FocusSyncCodec.identity(sync.clientSessionId)
        val body = gson.toJson(mapOf("requestId" to row.requestId, "serverSessionId" to sync.serverSessionId,
            "clientSessionId" to sync.clientSessionId, "clientUpdatedAt" to sync.clientUpdatedAt))
        if (row.body != null && row.body != body) throw FocusReportFailure("APPLICATION_IDENTITY_MISMATCH", 409)
        dao.updateApplication(row.copy(body = body, state = "PENDING", lastError = null))
        body
    }
    suspend fun pending() = dao.pending(backend)
    suspend fun wakeAuthentication() = dao.wakeAuthentication(backend)
    suspend fun wakeDisabled(id: Long) = dao.wakeDisabled(backend, id)
    suspend fun applicationResult(row: FocusAdviceApplicationEntity, state: String, error: String? = null) {
        val current = dao.application(backend, row.localSessionId) ?: return
        if (current.state == "COMPLETE") return
        dao.updateApplication(current.copy(state = state, lastError = error))
    }
    suspend fun action(key: String, operation: String, id: Long?, payload: Map<String, Any>): FocusAdviceActionEntity {
        val body = gson.toJson(payload + ("requestId" to UUID.randomUUID().toString()))
        dao.insertAction(FocusAdviceActionEntity(backend, key, operation, id, body))
        return requireNotNull(dao.action(backend, key))
    }
    suspend fun receipt(action: FocusAdviceActionEntity, view: FocusAdviceView) =
        dao.saveReceipt(action.copy(receiptJson = gson.toJson(view)), FocusAdviceEntity(backend, view.id, gson.toJson(view)))
    fun decode(json: String) = FocusReportContract.advice(JsonParser.parseString(json).asJsonObject)
}
