package com.scheduleplan.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** AI 功能离线写队列：断网时悄悄话/本子/摘录先落这里，联网后补传。 */
@Entity(tableName = "ai_pending_writes", indices = [Index("kind")])
data class AiPendingWriteEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "kind")
    val kind: String, // whisper / hers / quote
    @ColumnInfo(name = "payload")
    val payload: String, // JSON，如 {"text":"..."}
    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis()
)
