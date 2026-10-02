package com.scheduleplan.data.sync.focus

import javax.inject.Singleton
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.local.entity.FocusCaptureFinalizationEntity
import androidx.room.withTransaction
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The capture owner marks completion only after its non-cancellable flush/cleanup has finished. */
@Singleton
class FocusCaptureReadiness(private val db: AppDatabase? = null) {
    private val mutex = Mutex()
    private val capturing = mutableSetOf<Long>()
    private val failed = mutableSetOf<Long>()
    suspend fun started(id: Long): Boolean {
        mutex.withLock { capturing += id; failed -= id }
        val recorded = try { db?.withTransaction {
            if (db.focusSessionDao().getActiveSession()?.session?.id != id) false
            else { db.focusSyncDao().markCapture(FocusCaptureFinalizationEntity(id, "CAPTURING")); true }
        } ?: true } catch (error: Exception) {
            mutex.withLock { capturing -= id; failed += id }
            throw error
        }
        if (!recorded) mutex.withLock { capturing -= id }
        return recorded
    }
    suspend fun finished(id: Long, success: Boolean) {
        db?.focusSyncDao()?.markCapture(FocusCaptureFinalizationEntity(id, if (success) "READY" else "FAILED"))
        mutex.withLock {
            capturing -= id
            if (!success) failed += id else failed -= id
        }
    }
    suspend fun requireReady(id: Long) {
        val persisted = db?.focusSyncDao()?.captureState(id)
        mutex.withLock {
            if (id in capturing) throw FocusSyncFailure("CAPTURE_NOT_READY")
            if (id in failed) throw FocusSyncFailure("CAPTURE_FINALIZATION_FAILED")
        }
        when (persisted) {
            "CAPTURING" -> throw FocusSyncFailure("CAPTURE_FINALIZATION_UNCONFIRMED")
            "FAILED" -> throw FocusSyncFailure("CAPTURE_FINALIZATION_FAILED")
            null, "READY" -> Unit
            else -> throw FocusSyncFailure("CAPTURE_FINALIZATION_UNKNOWN")
        }
    }
}
