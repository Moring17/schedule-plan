package com.scheduleplan.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.scheduleplan.data.local.entity.FocusHrvWindowEntity
import com.scheduleplan.data.local.entity.FocusSensorSampleEntity
import com.scheduleplan.data.local.entity.FocusSensorGapEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FocusPhysiologyDao {
    @Query("SELECT COUNT(*) FROM focus_sensor_samples WHERE session_id = :id")
    suspend fun packetCount(id: Long): Int
    @Query("SELECT EXISTS(SELECT 1 FROM focus_sensor_samples WHERE session_id = :id AND rr_source = 'DEVICE')")
    suspend fun hasDeviceRr(id: Long): Boolean
    @Query("SELECT EXISTS(SELECT 1 FROM focus_sensor_samples WHERE session_id = :id AND (received_at < :start OR received_at > :end))")
    suspend fun hasOutOfRangePackets(id: Long, start: Long, end: Long): Boolean
    @Query("SELECT * FROM focus_sensor_samples WHERE session_id = :id ORDER BY received_at, connection_generation, sequence_no LIMIT :limit OFFSET :offset")
    suspend fun packetPage(id: Long, limit: Int, offset: Int): List<FocusSensorSampleEntity>
    @Query("SELECT * FROM focus_sensor_gaps WHERE session_id = :id ORDER BY started_at, id")
    suspend fun allGaps(id: Long): List<FocusSensorGapEntity>
    @Query("SELECT * FROM focus_hrv_windows WHERE session_id = :id ORDER BY window_ended_at")
    suspend fun allWindows(id: Long): List<FocusHrvWindowEntity>
    @Query("SELECT COALESCE(MAX(connection_generation), 0) FROM focus_sensor_samples WHERE session_id = :sessionId")
    suspend fun maxConnectionGeneration(sessionId: Long): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSamples(samples: List<FocusSensorSampleEntity>)

    @Query(
        "SELECT * FROM focus_sensor_samples WHERE session_id = :sessionId " +
            "ORDER BY received_at DESC, connection_generation DESC, sequence_no DESC LIMIT 1"
    )
    fun observeLatestSample(sessionId: Long): Flow<FocusSensorSampleEntity?>

    @Query(
        "SELECT * FROM focus_sensor_samples WHERE session_id = :sessionId " +
            "AND received_at > :startExclusive AND received_at <= :endInclusive " +
            "ORDER BY received_at, connection_generation, sequence_no"
    )
    suspend fun getSamplesInWindow(
        sessionId: Long,
        startExclusive: Long,
        endInclusive: Long
    ): List<FocusSensorSampleEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertOpenGap(gap: FocusSensorGapEntity): Long

    @Query("SELECT * FROM focus_sensor_gaps WHERE session_id = :sessionId AND open_marker = 1 LIMIT 1")
    suspend fun getOpenGap(sessionId: Long): FocusSensorGapEntity?

    @Query(
        "UPDATE focus_sensor_gaps SET ended_at = :endedAt, open_marker = NULL " +
            "WHERE session_id = :sessionId AND open_marker = 1 AND started_at <= :endedAt"
    )
    suspend fun closeOpenGap(sessionId: Long, endedAt: Long): Int

    @Query(
        "SELECT * FROM focus_sensor_gaps WHERE session_id = :sessionId " +
            "AND started_at <= :endInclusive AND (ended_at IS NULL OR ended_at > :startExclusive) " +
            "ORDER BY started_at, id"
    )
    suspend fun getGapsOverlapping(
        sessionId: Long,
        startExclusive: Long,
        endInclusive: Long
    ): List<FocusSensorGapEntity>

    @Upsert
    suspend fun upsertWindow(window: FocusHrvWindowEntity)

    @Query(
        "SELECT * FROM focus_hrv_windows WHERE session_id = :sessionId " +
            "ORDER BY window_ended_at DESC LIMIT 1"
    )
    fun observeLatestWindow(sessionId: Long): Flow<FocusHrvWindowEntity?>

    @Query(
        "SELECT * FROM focus_hrv_windows WHERE session_id = :sessionId " +
            "AND window_ended_at > :startExclusive AND window_ended_at <= :endInclusive " +
            "ORDER BY window_ended_at"
    )
    suspend fun getWindows(
        sessionId: Long,
        startExclusive: Long,
        endInclusive: Long
    ): List<FocusHrvWindowEntity>

    @Query(
        "SELECT * FROM focus_hrv_windows WHERE session_id = :sessionId " +
            "AND suggestion_status IS NOT NULL ORDER BY window_ended_at"
    )
    fun observeSuggestionHistory(sessionId: Long): Flow<List<FocusHrvWindowEntity>>

    @Query(
        "SELECT * FROM focus_hrv_windows WHERE session_id = :sessionId " +
            "AND suggestion_status IS NOT NULL ORDER BY window_ended_at"
    )
    suspend fun getSuggestionHistory(sessionId: Long): List<FocusHrvWindowEntity>

    @Query(
        "SELECT * FROM focus_hrv_windows WHERE session_id = :sessionId " +
            "AND suggestion_status = 'PENDING' ORDER BY window_ended_at DESC LIMIT 1"
    )
    suspend fun getLatestPendingSuggestion(sessionId: Long): FocusHrvWindowEntity?

    @Query(
        "UPDATE focus_hrv_windows SET suggestion_status = :status, " +
            "suggestion_responded_at = :respondedAt " +
            "WHERE session_id = :sessionId AND window_ended_at = :windowEndedAt " +
            "AND suggestion_status = 'PENDING'"
    )
    suspend fun updatePendingSuggestionStatus(
        sessionId: Long,
        windowEndedAt: Long,
        status: String,
        respondedAt: Long
    ): Int
}
