package com.scheduleplan.data.local.entity

import androidx.room.*

@Entity(tableName = "focus_session_sync_states", foreignKeys = [ForeignKey(
    entity = FocusSessionEntity::class, parentColumns = ["id"], childColumns = ["local_session_id"],
    onDelete = ForeignKey.CASCADE)], indices = [Index(value = ["client_session_id"], unique = true),
    Index(value = ["state", "next_attempt_at"])])
data class FocusSessionSyncStateEntity(
    @PrimaryKey @ColumnInfo(name = "local_session_id") val localSessionId: Long,
    @ColumnInfo(name = "client_session_id") val clientSessionId: String,
    @ColumnInfo(name = "client_updated_at") val clientUpdatedAt: String,
    @ColumnInfo(name = "backend_identity") val backendIdentity: String,
    val state: String = "PENDING",
    @ColumnInfo(name = "codec_version") val codecVersion: String = "focus-compact.v1",
    @ColumnInfo(name = "manifest_body") val manifestBody: String? = null,
    @ColumnInfo(name = "server_session_id") val serverSessionId: Long? = null,
    @ColumnInfo(name = "remote_status_json") val remoteStatusJson: String? = null,
    @ColumnInfo(name = "attempt_count") val attemptCount: Int = 0,
    @ColumnInfo(name = "next_attempt_at") val nextAttemptAt: Long = 0,
    @ColumnInfo(name = "last_error_code") val lastErrorCode: String? = null,
    @ColumnInfo(name = "lease_token") val leaseToken: String? = null,
    @ColumnInfo(name = "lease_until") val leaseUntil: Long = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)
