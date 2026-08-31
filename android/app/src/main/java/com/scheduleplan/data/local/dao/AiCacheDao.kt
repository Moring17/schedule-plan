package com.scheduleplan.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.scheduleplan.data.local.entity.AiCacheEntity

@Dao
interface AiCacheDao {

    @Query("SELECT json FROM ai_cache WHERE `key` = :key")
    suspend fun getJson(key: String): String?

    @Query("SELECT * FROM ai_cache WHERE `key` = :key")
    suspend fun get(key: String): AiCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AiCacheEntity)

    @Query("DELETE FROM ai_cache")
    suspend fun clearAll()
}
