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

    /** 仅重建最近窗口内的睡眠字段，避免跨日归档规则变更留下重复柱。 */
    @Query("UPDATE gb_health_daily SET sleep_total_min = NULL, sleep_deep_min = NULL, sleep_light_min = NULL, sleep_rem_min = NULL, sleep_start_ts = NULL, sleep_end_ts = NULL WHERE epoch_day >= :fromEpochDay")
    suspend fun clearSleepFieldsFrom(fromEpochDay: Long)
    @Query("SELECT COUNT(*) FROM gb_health_daily")
    suspend fun count(): Int
}
