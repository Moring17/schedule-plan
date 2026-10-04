package com.scheduleplan.data.local.dao

import androidx.room.*
import com.scheduleplan.data.local.entity.*
import kotlinx.coroutines.flow.Flow

@Dao
interface FocusAdviceDao {
    @Transaction
    suspend fun saveReceipt(action: FocusAdviceActionEntity, advice: FocusAdviceEntity) {
        updateAction(action)
        saveAdvice(advice)
    }
    @Upsert suspend fun saveAdvice(value: FocusAdviceEntity)
    @Query("SELECT * FROM focus_advice_local WHERE backend_identity = :backend AND advice_id = :id")
    suspend fun advice(backend: String, id: Long): FocusAdviceEntity?
    @Query("SELECT * FROM focus_advice_local WHERE backend_identity = :backend ORDER BY advice_id DESC LIMIT 50")
    fun observeAdvice(backend: String): Flow<List<FocusAdviceEntity>>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertAction(value: FocusAdviceActionEntity): Long
    @Query("SELECT * FROM focus_advice_actions WHERE backend_identity = :backend AND intent_key = :key")
    suspend fun action(backend: String, key: String): FocusAdviceActionEntity?
    @Update suspend fun updateAction(value: FocusAdviceActionEntity)
    @Insert suspend fun insertApplication(value: FocusAdviceApplicationEntity)
    @Update suspend fun updateApplication(value: FocusAdviceApplicationEntity)
    @Query("SELECT * FROM focus_advice_applications WHERE backend_identity = :backend AND local_session_id = :id")
    suspend fun application(backend: String, id: Long): FocusAdviceApplicationEntity?
    @Query("SELECT a.* FROM focus_advice_applications a INNER JOIN focus_session_sync_states s ON s.local_session_id = a.local_session_id " +
        "WHERE a.backend_identity = :backend AND a.state IN ('WAITING_SESSION','PENDING') AND s.state = 'COMPLETE' " +
        "ORDER BY a.local_session_id LIMIT 8")
    suspend fun pending(backend: String): List<FocusAdviceApplicationEntity>
    @Query("UPDATE focus_advice_applications SET state = 'PENDING' WHERE backend_identity = :backend AND state = 'AUTH_REQUIRED'")
    suspend fun wakeAuthentication(backend: String)
    @Query("UPDATE focus_advice_applications SET state = 'PENDING' WHERE backend_identity = :backend AND advice_id = :id AND state = 'DISABLED'")
    suspend fun wakeDisabled(backend: String, id: Long)
    @Query("SELECT * FROM focus_advice_applications WHERE backend_identity = :backend ORDER BY local_session_id DESC LIMIT 50")
    fun observeApplications(backend: String): Flow<List<FocusAdviceApplicationEntity>>
}
