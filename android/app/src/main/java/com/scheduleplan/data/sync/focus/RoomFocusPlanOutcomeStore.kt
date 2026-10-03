package com.scheduleplan.data.sync.focus

import com.scheduleplan.BuildConfig
import androidx.room.withTransaction
import com.google.gson.JsonObject
import com.google.gson.JsonNull
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.local.entity.FocusPlanOutcomeEntity
import com.scheduleplan.domain.model.PlanStatus
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

data class TerminalPlanOutcome(val planServerId: Long?, val observedAt: Long, val result: String,
    val unavailableReason: String?, val syncState: String)

@Singleton
class RoomFocusPlanOutcomeStore @Inject constructor(private val db: AppDatabase) {
    private val dao get() = db.focusPlanOutcomeDao()
    suspend fun hasPending() = dao.hasPending()
    suspend fun wakeAuthentication(backend: String) = dao.wakeAuthentication(backend)
    internal suspend fun due(now: Long) = dao.due(now)
    internal suspend fun claim(id: Long, token: String, now: Long): FocusPlanOutcomeEntity? = db.withTransaction {
        val core = db.focusSyncDao().state(id) ?: return@withTransaction null
        if (core.state != "COMPLETE") return@withTransaction null
        if (dao.claim(id, token, now, now + 15 * 60_000) != 1) null else dao.get(id)
    }
    internal suspend fun prepare(row: FocusPlanOutcomeEntity): Pair<String, Long> = db.withTransaction {
        if (dao.get(row.localSessionId)?.leaseToken != row.leaseToken) throw FocusSyncFailure("LEASE_LOST")
        val core = requireNotNull(db.focusSyncDao().state(row.localSessionId))
        if (core.state != "COMPLETE" || core.serverSessionId == null) throw FocusSyncFailure("SESSION_NOT_COMPLETE", 409)
        if (core.backendIdentity != row.backendIdentity) throw FocusSyncFailure("BACKEND_TARGET_CHANGED")
        if (core.clientUpdatedAt != row.clientUpdatedAt) throw FocusSyncFailure("LOCAL_REVISION_CHANGED")
        val body = row.body ?: JsonObject().apply {
            addProperty("outcomeVersion", "focus-plan-outcome.v1")
            addProperty("clientSessionId", core.clientSessionId)
            addProperty("clientUpdatedAt", row.clientUpdatedAt)
            add("planServerId", row.planServerId?.let { com.google.gson.JsonPrimitive(it) } ?: JsonNull.INSTANCE)
            addProperty("observedAt", FocusSyncCodec.timestamp(row.observedAt))
            addProperty("result", row.result)
            add("unavailableReason", row.unavailableReason?.let { com.google.gson.JsonPrimitive(it) } ?: JsonNull.INSTANCE)
            addProperty("source", "ANDROID_TERMINAL_PLAN_SNAPSHOT")
            addProperty("mappingVersion", "plan-status.v1")
        }.toString()
        dao.update(row.copy(body = body))
        body to core.serverSessionId
    }
    internal suspend fun clientId(id: Long) = requireNotNull(db.focusSyncDao().state(id)).clientSessionId
    internal suspend fun finish(row: FocusPlanOutcomeEntity, state: String, code: String? = null, next: Long = 0): Boolean = db.withTransaction {
        val current = dao.get(row.localSessionId) ?: return@withTransaction false
        if (current.leaseToken != row.leaseToken || row.leaseToken == null) return@withTransaction false
        dao.update(current.copy(state = state, lastErrorCode = code, nextAttemptAt = next,
            attemptCount = if (state == "COMPLETE") 0 else current.attemptCount + 1))
        true
    }
    internal suspend fun release(id: Long, token: String) { dao.release(id, token) }
    fun observe(localId: Long, uploadEnabled: Boolean = BuildConfig.BACKEND_ENABLED &&
        BuildConfig.FOCUS_SYNC_ENABLED && BuildConfig.FOCUS_PLAN_OUTCOME_ENABLED) = db.focusPlanOutcomeDao().observe(localId).map { row -> row?.let {
        TerminalPlanOutcome(it.planServerId, it.observedAt, it.result, it.unavailableReason,
            if (!uploadEnabled && it.state != "COMPLETE") "DISABLED" else it.state)
    } }

    /** Called only in the controller's terminal transaction, after any plan update. */
    internal suspend fun captureTerminal(localId: Long) {
        check(db.inTransaction())
        val session = requireNotNull(db.focusSessionDao().getSession(localId)).session
        check(session.status in listOf("COMPLETED", "ENDED"))
        val plan = session.planId?.let { db.planDao().getPlanEntityById(it) }
        val mapped = when (plan?.status) {
            PlanStatus.COMPLETED.label -> "DONE"
            PlanStatus.PENDING.label -> "TODO"
            PlanStatus.IN_PROGRESS.label -> "IN_PROGRESS"
            PlanStatus.CANCELLED.label -> "CANCELLED"
            else -> "UNKNOWN"
        }
        val reason = when {
            plan == null -> "PLAN_NOT_FOUND"
            plan.deletedAt != null -> "PLAN_DELETED"
            plan.serverId == null || plan.serverId <= 0 -> "PLAN_ID_UNAVAILABLE"
            mapped == "UNKNOWN" -> "UNRECOGNIZED_PLAN_STATUS"
            else -> null
        }
        db.focusPlanOutcomeDao().insert(FocusPlanOutcomeEntity(localId,
            plan?.serverId?.takeIf { it > 0 }, requireNotNull(session.endedAt),
            FocusSyncCodec.timestamp(session.updatedAt), if (reason == null) mapped else "UNKNOWN",
            reason, BuildConfig.API_BASE_URL))
    }
}
