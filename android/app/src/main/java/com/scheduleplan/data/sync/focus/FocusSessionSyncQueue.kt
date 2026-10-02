package com.scheduleplan.data.sync.focus

import com.scheduleplan.BuildConfig
import com.scheduleplan.data.sync.FocusSyncScheduler
import javax.inject.Inject
import javax.inject.Singleton

fun interface FocusSessionSyncQueue {
    suspend fun enqueueTerminalSession(localId: Long)
    companion object { val NONE = FocusSessionSyncQueue { } }
}

@Singleton
class FocusSessionSyncCoordinator @Inject constructor(private val store: RoomFocusSyncStore,
    private val scheduler: FocusSyncScheduler) : FocusSessionSyncQueue {
    override suspend fun enqueueTerminalSession(localId: Long) {
        if (!BuildConfig.BACKEND_ENABLED || !BuildConfig.FOCUS_SYNC_ENABLED) return
        val inheritedTransaction = store.inTransaction()
        store.enqueueTerminalSession(localId, BuildConfig.API_BASE_URL)
        if (!inheritedTransaction) scheduler.requestOnce()
    }
}
