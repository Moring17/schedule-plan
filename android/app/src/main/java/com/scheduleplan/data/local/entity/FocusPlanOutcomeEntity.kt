package com.scheduleplan.data.local.entity

import androidx.room.*

@Entity(tableName = "focus_plan_outcomes", foreignKeys = [ForeignKey(
    entity = FocusSessionEntity::class, parentColumns = ["id"], childColumns = ["local_session_id"],
    onDelete = ForeignKey.CASCADE)])
data class FocusPlanOutcomeEntity(
    @PrimaryKey @ColumnInfo(name = "local_session_id") val localSessionId: Long,
    @ColumnInfo(name = "plan_server_id") val planServerId: Long?,
    @ColumnInfo(name = "observed_at") val observedAt: Long,
    @ColumnInfo(name = "client_updated_at") val clientUpdatedAt: String,
    val result: String,
    @ColumnInfo(name = "unavailable_reason") val unavailableReason: String?,
    @ColumnInfo(name = "backend_identity") val backendIdentity: String,
    val state: String = "PENDING",
    val body: String? = null,
    @ColumnInfo(name = "next_attempt_at") val nextAttemptAt: Long = 0,
    @ColumnInfo(name = "attempt_count") val attemptCount: Int = 0,
    @ColumnInfo(name = "last_error_code") val lastErrorCode: String? = null,
    @ColumnInfo(name = "lease_token") val leaseToken: String? = null,
    @ColumnInfo(name = "lease_until") val leaseUntil: Long = 0
)
