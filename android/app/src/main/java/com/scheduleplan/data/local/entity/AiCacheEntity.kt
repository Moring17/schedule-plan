package com.scheduleplan.data.local.entity

import androidx.room.Entity
import androidx.room.ColumnInfo
import androidx.room.PrimaryKey

/** AI 功能页通用缓存：按 key 存最近一次服务端数据 JSON，离线时回退展示。 */
@Entity(tableName = "ai_cache")
data class AiCacheEntity(
    @PrimaryKey val key: String,
    val json: String,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)
