package com.scheduleplan.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.scheduleplan.data.local.entity.AiMessageEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AiMessageDao {

    @Query("SELECT * FROM ai_messages WHERE session_id = :sessionId ORDER BY id ASC")
    fun observeMessages(sessionId: String): Flow<List<AiMessageEntity>>

    @Query(
        "SELECT * FROM ai_messages WHERE session_id = :sessionId " +
            "ORDER BY id DESC LIMIT :limit"
    )
    suspend fun getRecent(sessionId: String, limit: Int): List<AiMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: AiMessageEntity): Long

    @Query("DELETE FROM ai_messages WHERE session_id = :sessionId")
    suspend fun clearSession(sessionId: String)

    @Query(
        "DELETE FROM ai_messages WHERE id NOT IN " +
            "(SELECT id FROM ai_messages ORDER BY id DESC LIMIT 300)"
    )
    suspend fun trim()
}
