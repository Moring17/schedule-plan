package com.scheduleplan.data.local.dao

import androidx.room.*
import com.scheduleplan.data.local.entity.FocusSessionSyncStateEntity
import com.scheduleplan.data.local.entity.FocusSyncChunkEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FocusSyncDao {
    @Upsert suspend fun markCapture(value: com.scheduleplan.data.local.entity.FocusCaptureFinalizationEntity)
    @Query("SELECT state FROM focus_capture_finalizations WHERE local_session_id = :id")
    suspend fun captureState(id: Long): String?
    @Query("SELECT EXISTS(SELECT 1 FROM focus_session_sync_states WHERE state IN ('PENDING','RETRYABLE_FAILURE','SYNCING'))")
    suspend fun hasPending(): Boolean
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertState(state: FocusSessionSyncStateEntity): Long
    @Update suspend fun updateState(state: FocusSessionSyncStateEntity)
    @Query("SELECT * FROM focus_session_sync_states WHERE local_session_id = :id")
    suspend fun state(id: Long): FocusSessionSyncStateEntity?
    @Query("SELECT * FROM focus_session_sync_states WHERE local_session_id = :id")
    fun observeState(id: Long): Flow<FocusSessionSyncStateEntity?>
    @Query("SELECT * FROM focus_session_sync_states WHERE state IN ('PENDING','RETRYABLE_FAILURE','SYNCING') " +
        "AND next_attempt_at <= :now AND lease_until <= :now ORDER BY next_attempt_at, local_session_id LIMIT 8")
    suspend fun due(now: Long): List<FocusSessionSyncStateEntity>
    @Query("UPDATE focus_session_sync_states SET state = 'SYNCING', lease_token = :token, lease_until = :until " +
        "WHERE local_session_id = :id AND state IN ('PENDING','RETRYABLE_FAILURE','SYNCING') " +
        "AND next_attempt_at <= :now AND lease_until <= :now")
    suspend fun claim(id: Long, token: String, now: Long, until: Long): Int
    @Query("UPDATE focus_session_sync_states SET lease_token = NULL, lease_until = 0, " +
        "state = CASE WHEN state = 'SYNCING' THEN 'PENDING' ELSE state END " +
        "WHERE local_session_id = :id AND lease_token = :token")
    suspend fun release(id: Long, token: String): Int
    @Query("UPDATE focus_session_sync_states SET state = 'PENDING', next_attempt_at = 0 " +
        "WHERE state = 'AUTH_REQUIRED' AND backend_identity = :backend AND lease_token IS NULL")
    suspend fun wakeAuthentication(backend: String): Int
    @Insert suspend fun insertChunks(chunks: List<FocusSyncChunkEntity>)
    @Query("SELECT * FROM focus_session_sync_chunks WHERE local_session_id = :id ORDER BY data_type, chunk_index")
    suspend fun chunks(id: Long): List<FocusSyncChunkEntity>
    @Query("DELETE FROM focus_session_sync_chunks WHERE local_session_id = :id AND data_type = :type")
    suspend fun deleteDomainChunks(id: Long, type: String)
}
