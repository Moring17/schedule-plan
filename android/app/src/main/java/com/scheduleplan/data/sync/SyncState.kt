package com.scheduleplan.data.sync

import java.time.LocalDateTime

enum class SyncStatus {
    SYNCING,
    SUCCESS,
    OFFLINE,
    FAILED
}

data class SyncState(
    val status: SyncStatus = SyncStatus.OFFLINE,
    val lastSyncAt: LocalDateTime? = null,
    val message: String? = null
)
