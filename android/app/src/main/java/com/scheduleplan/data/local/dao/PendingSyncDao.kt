package com.scheduleplan.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.scheduleplan.data.local.entity.PendingSyncEntity
import com.scheduleplan.data.local.entity.PlanEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PendingSyncDao {

    @Query("SELECT * FROM pending_syncs ORDER BY created_at ASC, id ASC")
    suspend fun getAll(): List<PendingSyncEntity>

    @Query(
        "SELECT plans.* FROM plans INNER JOIN pending_syncs " +
            "ON pending_syncs.entity_id = plans.id " +
            "WHERE pending_syncs.entity_type = 'plan' " +
            "AND pending_syncs.action = 'create' " +
            "ORDER BY pending_syncs.created_at ASC"
    )
    fun observePendingPlanCreates(): Flow<List<PlanEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: PendingSyncEntity)

    @Query("DELETE FROM pending_syncs WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM pending_syncs WHERE entity_type = :entityType AND action = :action AND entity_id = :entityId")
    suspend fun deleteByEntity(entityType: String, action: String, entityId: Long)

    @Transaction
    suspend fun replaceEntityAction(
        entityType: String,
        action: String,
        entityId: Long,
        serverId: Long?,
        createdAt: Long = System.currentTimeMillis()
    ) {
        listOf("create", "update", "delete").forEach { existingAction ->
            deleteByEntity(entityType, existingAction, entityId)
        }
        insert(
            PendingSyncEntity(
                entityType = entityType,
                action = action,
                entityId = entityId,
                serverId = serverId,
                createdAt = createdAt
            )
        )
    }
}
