package com.scheduleplan.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.scheduleplan.data.local.entity.AiPendingWriteEntity

@Dao
interface AiPendingWriteDao {

    @Query("SELECT * FROM ai_pending_writes WHERE kind = :kind ORDER BY id ASC")
    suspend fun getByKind(kind: String): List<AiPendingWriteEntity>

    @Query("SELECT * FROM ai_pending_writes ORDER BY id ASC")
    suspend fun getAll(): List<AiPendingWriteEntity>

    @Insert
    suspend fun insert(row: AiPendingWriteEntity): Long

    @Query("DELETE FROM ai_pending_writes WHERE id = :id")
    suspend fun deleteById(id: Long)

    /** 覆盖型离线设置只保留最后一次编辑，避免恢复网络后旧值反写。 */
    @Query("DELETE FROM ai_pending_writes WHERE kind = :kind")
    suspend fun deleteByKind(kind: String)
}
