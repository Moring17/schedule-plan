package com.scheduleplan.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.scheduleplan.data.local.entity.GbHealthDailyEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface GbHealthDailyDao {

    @Query("SELECT * FROM gb_health_daily ORDER BY epoch_day DESC LIMIT :days")
    fun observeRecent(days: Int): Flow<List<GbHealthDailyEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<GbHealthDailyEntity>)

    @Query("SELECT COUNT(*) FROM gb_health_daily")
    suspend fun count(): Int
}
