package com.scheduleplan.data.sync.focus

import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Optional attachment failures never change the core session receipt or plan. */
class FocusPlanOutcomeSynchronizer(private val store: RoomFocusPlanOutcomeStore,
    private val transport: FocusPlanOutcomeTransport, private val enabled: Boolean,
    private val backendIdentity: String, private val now: () -> Long = System::currentTimeMillis) {
    suspend fun syncDue() {
        if (!enabled) return
        for (candidate in store.due(now())) {
            val token = UUID.randomUUID().toString()
            val row = store.claim(candidate.localSessionId, token, now()) ?: continue
            try {
                if (row.backendIdentity != backendIdentity) throw FocusSyncFailure("BACKEND_TARGET_CHANGED")
                val (body, serverId) = store.prepare(row)
                transport.put(store.clientId(row.localSessionId), body, serverId)
                store.finish(row, "COMPLETE")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                val failure = when (error) {
                    is FocusSyncFailure -> error
                    is IOException -> FocusSyncFailure("SERVER_UNAVAILABLE", 503)
                    else -> FocusSyncFailure("LOCAL_STORAGE_FAILURE", 503)
                }
                val state = when {
                    failure.httpStatus == 401 -> "AUTH_REQUIRED"
                    failure.httpStatus == 429 || failure.httpStatus in 500..599 ||
                        failure.errorCode == "SESSION_NOT_COMPLETE" -> "RETRYABLE_FAILURE"
                    else -> "PERMANENT_FAILURE"
                }
                val delays = longArrayOf(30_000, 120_000, 600_000, 1_800_000, 7_200_000, 21_600_000)
                val delay = failure.retryAfterMillis?.coerceIn(0, 21_600_000)
                    ?: delays[row.attemptCount.coerceAtMost(delays.lastIndex)]
                store.finish(row, state, failure.errorCode, now() + delay)
            } finally { withContext(NonCancellable) { store.release(row.localSessionId, token) } }
        }
    }
}
