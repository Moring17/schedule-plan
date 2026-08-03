package com.scheduleplan.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.scheduleplan.data.local.entity.PendingSyncEntity

@Dao
interface PendingSyncDao {

    @Query("SELECT * FROM pending_syncs ORDER BY created_at ASC, id ASC")
    suspend fun getAll(): List<PendingSyncEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: PendingSyncEntity)

    @Query("DELETE FROM pending_syncs WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM pending_syncs WHERE entity_type = :entityType AND action = :action AND entity_id = :entityId")
    suspend fun deleteByEntity(entityType: String, action: String, entityId: Long)
}
