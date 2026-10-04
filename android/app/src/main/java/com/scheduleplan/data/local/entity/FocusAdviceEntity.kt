package com.scheduleplan.data.local.entity

import androidx.room.*

@Entity(tableName = "focus_advice_local", primaryKeys = ["backend_identity", "advice_id"])
data class FocusAdviceEntity(@ColumnInfo(name = "backend_identity") val backendIdentity: String,
    @ColumnInfo(name = "advice_id") val adviceId: Long, val json: String)

/** One persisted UUID and exact body per user intent, including uncertain HTTP outcomes. */
@Entity(tableName = "focus_advice_actions", primaryKeys = ["backend_identity", "intent_key"])
data class FocusAdviceActionEntity(@ColumnInfo(name = "backend_identity") val backendIdentity: String,
    @ColumnInfo(name = "intent_key") val intentKey: String, val operation: String,
    @ColumnInfo(name = "advice_id") val adviceId: Long?, val body: String,
    @ColumnInfo(name = "receipt_json") val receiptJson: String? = null)

@Entity(tableName = "focus_advice_applications", primaryKeys = ["backend_identity", "local_session_id"],
    foreignKeys = [ForeignKey(entity = FocusSessionEntity::class, parentColumns = ["id"],
        childColumns = ["local_session_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("local_session_id")])
data class FocusAdviceApplicationEntity(@ColumnInfo(name = "backend_identity") val backendIdentity: String,
    @ColumnInfo(name = "local_session_id") val localSessionId: Long,
    @ColumnInfo(name = "advice_id") val adviceId: Long,
    @ColumnInfo(name = "request_id") val requestId: String, val body: String? = null,
    val state: String = "WAITING_SESSION", @ColumnInfo(name = "last_error") val lastError: String? = null)
