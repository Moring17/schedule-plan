package com.scheduleplan.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.scheduleplan.data.local.entity.PlanEntity
import com.scheduleplan.data.local.entity.PlanWithTags
import kotlinx.coroutines.flow.Flow

@Dao
interface PlanDao {

    @Transaction
    @Query(
        "SELECT * FROM plans WHERE deleted_at IS NULL " +
            "ORDER BY CASE WHEN status = '已完成' THEN 1 ELSE 0 END ASC, start_time ASC, created_at DESC"
    )
    fun getAllPlansWithTags(): Flow<List<PlanWithTags>>

    @Transaction
    @Query("SELECT * FROM plans WHERE deleted_at IS NULL AND id = :id")
    suspend fun getPlanWithTagsById(id: Long): PlanWithTags?

    @Transaction
    @Query("""
        SELECT * FROM plans
        WHERE deleted_at IS NULL
          AND start_time >= :startOfDay AND start_time < :endOfDay
        ORDER BY CASE WHEN status = '已完成' THEN 1 ELSE 0 END ASC, start_time ASC
    """)
    fun getPlansByDay(startOfDay: Long, endOfDay: Long): Flow<List<PlanWithTags>>

    @Transaction
    @Query("""
        SELECT * FROM plans
        WHERE deleted_at IS NULL
          AND start_time >= :startOfMonth AND start_time < :endOfMonth
        ORDER BY CASE WHEN status = '已完成' THEN 1 ELSE 0 END ASC, start_time ASC
    """)
    fun getPlansByMonth(startOfMonth: Long, endOfMonth: Long): Flow<List<PlanWithTags>>

    @Query("SELECT * FROM plans WHERE deleted_at IS NULL AND status = :status ORDER BY start_time ASC")
    fun getPlansByStatus(status: String): Flow<List<PlanEntity>>

    @Query("SELECT * FROM plans WHERE deleted_at IS NULL AND title LIKE '%' || :keyword || '%' ORDER BY start_time ASC")
    fun searchPlans(keyword: String): Flow<List<PlanEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlan(plan: PlanEntity): Long

    @Update
    suspend fun updatePlan(plan: PlanEntity)

    @Query("UPDATE plans SET deleted_at = :deletedAt, updated_at = :updatedAt WHERE id = :id")
    suspend fun softDeletePlan(id: Long, deletedAt: Long, updatedAt: Long)

    @Delete
    suspend fun hardDeletePlan(plan: PlanEntity)

    @Query("SELECT * FROM plans WHERE is_synced = 0")
    suspend fun getUnsyncedPlans(): List<PlanEntity>

    @Query("UPDATE plans SET is_synced = 1 WHERE id IN (:ids)")
    suspend fun markAsSynced(ids: List<Long>)

    @Query("SELECT * FROM plans WHERE id = :id")
    suspend fun getPlanEntityById(id: Long): PlanEntity?

    @Query("SELECT * FROM plans WHERE server_id = :serverId LIMIT 1")
    suspend fun getPlanByServerId(serverId: Long): PlanEntity?

    @Query("UPDATE plans SET server_id = :serverId, is_synced = 1 WHERE id = :id")
    suspend fun bindServerId(id: Long, serverId: Long)

    @Query("SELECT * FROM plans WHERE server_id IS NOT NULL AND deleted_at IS NULL")
    suspend fun getActiveSyncedPlans(): List<PlanEntity>

    @Transaction
    @Query("""
        SELECT * FROM plans
        WHERE deleted_at IS NULL
          AND end_time IS NOT NULL
          AND end_time <= :now
          AND status NOT IN (:completedLabel, :cancelledLabel)
        ORDER BY end_time ASC
    """)
    suspend fun getPlansPastEndAtOrBefore(now: Long, completedLabel: String, cancelledLabel: String): List<PlanWithTags>

    @Query("SELECT * FROM plans WHERE deleted_at IS NULL AND start_time BETWEEN :start AND :end")
    fun getPlansBetween(start: Long, end: Long): Flow<List<PlanEntity>>
}
