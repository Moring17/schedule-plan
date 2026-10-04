package com.scheduleplan.data.focus

import com.scheduleplan.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** Small public workflow: explicit decide; durable actual-start links wait for E3 COMPLETE. */
@Singleton
class FocusAdviceRepository @Inject constructor(private val client: FocusReportClient,
    private val store: RoomFocusAdviceStore) {
    private val writes = Mutex()
    fun observeAdvice() = store.observeAdvice()
    fun observeApplications() = store.observeApplications()
    suspend fun localAdvice(id: Long) = store.localAdvice(id)
    suspend fun refresh(id: Long): FocusAdviceView {
        enabled()
        return client.advice(id).also { store.save(it); store.wakeDisabled(id) }
    }
    suspend fun wakeAuthentication() = store.wakeAuthentication()
    suspend fun decide(report: FocusTagReport, candidate: FocusCandidate, decision: String): FocusAdviceView = writes.withLock {
        enabled()
        require(decision in setOf("ACCEPTED", "IGNORED") && candidate in report.candidates)
        val key = "create:${report.cohortDigest}:${candidate.candidateId}"
        val create = store.action(key, "CREATE", null, mapOf("scope" to report.scope,
            "reportVersion" to report.reportVersion, "policyVersion" to report.policyVersion,
            "cohortDigest" to report.cohortDigest, "candidateId" to candidate.candidateId))
        val proposed = if (create.receiptJson != null) store.decode(create.receiptJson) else
            client.action(create.operation, null, create.body).also { store.receipt(create, it) }
        require(proposed.candidate == candidate && proposed.scope == report.scope && proposed.cohortDigest == report.cohortDigest)
        val action = store.action("decision:${proposed.id}:$decision", "DECISION", proposed.id, mapOf("decision" to decision))
        if (action.receiptJson == null) client.action(action.operation, action.adviceId, action.body).also { store.receipt(action, it) }
        // UUID retries return the original receipt snapshot, not necessarily the current state.
        refresh(proposed.id)
    }
    suspend fun syncApplications(): Boolean = writes.withLock {
        if (!BuildConfig.BACKEND_ENABLED || !BuildConfig.FOCUS_LONGITUDINAL_ENABLED || !BuildConfig.FOCUS_SYNC_ENABLED) return@withLock false
        var retry = false
        for (row in store.pending()) {
            try {
                val body = store.prepareApplication(row) ?: continue
                val view = client.action("APPLICATION", row.adviceId, body)
                require(view.id == row.adviceId && view.state == "APPLIED")
                // The receipt proves this application was committed; later GET refreshes all applications.
                store.save(view)
                store.applicationResult(row, "COMPLETE")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                val failure = error as? FocusReportFailure ?: FocusReportFailure("SERVER_UNAVAILABLE", 503)
                val state = when {
                    failure.status == 401 -> "AUTH_REQUIRED"
                    failure.errorCode == "FEATURE_DISABLED" -> "DISABLED" // explicit successful advice refresh wakes it
                    failure.retryable -> "PENDING"
                    else -> "FAILED"
                }
                store.applicationResult(row, state, failure.errorCode)
                retry = retry || state == "PENDING"
            }
        }
        retry
    }
    private fun enabled() {
        if (!BuildConfig.BACKEND_ENABLED || !BuildConfig.FOCUS_LONGITUDINAL_ENABLED) throw FocusReportFailure("FEATURE_DISABLED", 503)
    }
}
