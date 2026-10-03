package com.scheduleplan.data.local.dao

import androidx.room.*
import com.scheduleplan.data.local.entity.FocusPlanOutcomeEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FocusPlanOutcomeDao {
    @Update suspend fun update(value: FocusPlanOutcomeEntity)
    @Query("SELECT * FROM focus_plan_outcomes WHERE local_session_id = :id")
    suspend fun get(id: Long): FocusPlanOutcomeEntity?
    @Query("SELECT o.* FROM focus_plan_outcomes o JOIN focus_session_sync_states s ON s.local_session_id = o.local_session_id " +
        "WHERE s.state = 'COMPLETE' AND o.state IN ('PENDING','RETRYABLE_FAILURE','SYNCING') " +
        "AND o.next_attempt_at <= :now AND o.lease_until <= :now ORDER BY o.next_attempt_at, o.local_session_id LIMIT 8")
    suspend fun due(now: Long): List<FocusPlanOutcomeEntity>
    @Query("SELECT EXISTS(SELECT 1 FROM focus_plan_outcomes o JOIN focus_session_sync_states s ON s.local_session_id = o.local_session_id " +
        "WHERE s.state = 'COMPLETE' AND o.state IN ('PENDING','RETRYABLE_FAILURE','SYNCING'))")
    suspend fun hasPending(): Boolean
    @Query("UPDATE focus_plan_outcomes SET state = 'SYNCING', lease_token = :token, lease_until = :until " +
        "WHERE local_session_id = :id AND state IN ('PENDING','RETRYABLE_FAILURE','SYNCING') AND next_attempt_at <= :now AND lease_until <= :now")
    suspend fun claim(id: Long, token: String, now: Long, until: Long): Int
    @Query("UPDATE focus_plan_outcomes SET lease_token = NULL, lease_until = 0, state = CASE WHEN state = 'SYNCING' THEN 'PENDING' ELSE state END " +
        "WHERE local_session_id = :id AND lease_token = :token")
    suspend fun release(id: Long, token: String): Int
    @Query("UPDATE focus_plan_outcomes SET state = 'PENDING', next_attempt_at = 0 WHERE state = 'AUTH_REQUIRED' AND backend_identity = :backend AND lease_token IS NULL")
    suspend fun wakeAuthentication(backend: String): Int
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(value: FocusPlanOutcomeEntity): Long
    @Query("SELECT * FROM focus_plan_outcomes WHERE local_session_id = :id")
    fun observe(id: Long): Flow<FocusPlanOutcomeEntity?>
}
