package com.scheduleplan.data.local.entity

import androidx.room.*

/** No physiological payload: prevents an interrupted capture being mistaken for finalized facts. */
@Entity(tableName = "focus_capture_finalizations", foreignKeys = [ForeignKey(entity = FocusSessionEntity::class,
    parentColumns = ["id"], childColumns = ["local_session_id"], onDelete = ForeignKey.CASCADE)])
data class FocusCaptureFinalizationEntity(@PrimaryKey @ColumnInfo(name = "local_session_id") val localSessionId: Long,
    val state: String)
