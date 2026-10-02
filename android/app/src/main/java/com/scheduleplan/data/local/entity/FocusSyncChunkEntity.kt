package com.scheduleplan.data.local.entity

import androidx.room.*

@Entity(tableName = "focus_session_sync_chunks", primaryKeys = ["local_session_id", "data_type", "chunk_index"],
    foreignKeys = [ForeignKey(entity = FocusSessionSyncStateEntity::class,
        parentColumns = ["local_session_id"], childColumns = ["local_session_id"], onDelete = ForeignKey.CASCADE)])
data class FocusSyncChunkEntity(
    @ColumnInfo(name = "local_session_id") val localSessionId: Long,
    @ColumnInfo(name = "client_updated_at") val clientUpdatedAt: String,
    @ColumnInfo(name = "data_type") val dataType: String,
    @ColumnInfo(name = "chunk_index") val chunkIndex: Int,
    @ColumnInfo(name = "total_chunks") val totalChunks: Int,
    @ColumnInfo(name = "record_count") val recordCount: Int,
    @ColumnInfo(name = "records_sha256") val recordsSha256: String,
    @ColumnInfo(name = "records_json") val recordsJson: String,
    val body: String
)
