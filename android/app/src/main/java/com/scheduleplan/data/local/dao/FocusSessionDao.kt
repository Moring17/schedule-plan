package com.scheduleplan.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.scheduleplan.data.local.entity.FocusEventEntity
import com.scheduleplan.data.local.entity.FocusSessionEntity
import com.scheduleplan.data.local.entity.FocusSessionWithEvents
import kotlinx.coroutines.flow.Flow

@Dao
interface FocusSessionDao {
    @Insert
    suspend fun insertSession(session: FocusSessionEntity): Long

    @Update
    suspend fun updateSession(session: FocusSessionEntity)

    @Insert
    suspend fun insertEvent(event: FocusEventEntity): Long

    @Update
    suspend fun updateEvents(events: List<FocusEventEntity>)

    @Transaction
    @Query("SELECT * FROM focus_sessions WHERE active_slot = 1 LIMIT 1")
    fun observeActiveSession(): Flow<FocusSessionWithEvents?>

    @Transaction
    @Query("SELECT * FROM focus_sessions WHERE id = :sessionId LIMIT 1")
    fun observeSession(sessionId: Long): Flow<FocusSessionWithEvents?>

    @Transaction
    @Query("SELECT * FROM focus_sessions WHERE active_slot = 1 LIMIT 1")
    suspend fun getActiveSession(): FocusSessionWithEvents?

    @Transaction
    @Query("SELECT * FROM focus_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getSession(sessionId: Long): FocusSessionWithEvents?

    @Query(
        "SELECT * FROM focus_events WHERE session_id = :sessionId " +
            "AND started_at < :endExclusive " +
            "AND (ended_at IS NULL OR ended_at > :startExclusive) " +
            "ORDER BY started_at, id"
    )
    suspend fun getEventsOverlapping(
        sessionId: Long,
        startExclusive: Long,
        endExclusive: Long
    ): List<FocusEventEntity>
}
