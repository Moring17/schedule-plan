package com.scheduleplan.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "ai_messages")
data class AiMessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    @ColumnInfo(name = "session_id", index = true)
    val sessionId: String = "home",

    @ColumnInfo(name = "role")
    val role: String,

    @ColumnInfo(name = "content")
    val content: String = "",

    @ColumnInfo(name = "thinking")
    val thinking: String? = null,

    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis(),

    /** 离线直连产生的消息还没进服务端历史；联网补录成功后置 true。 */
    @ColumnInfo(name = "uploaded", defaultValue = "1")
    val uploaded: Boolean = true
)
