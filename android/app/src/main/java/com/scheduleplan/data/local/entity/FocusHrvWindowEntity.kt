package com.scheduleplan.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey

@Entity(
    tableName = "focus_hrv_windows",
    primaryKeys = ["session_id", "window_ended_at"],
    foreignKeys = [
        ForeignKey(
            entity = FocusSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class FocusHrvWindowEntity(
    @ColumnInfo(name = "session_id") val sessionId: Long,
    @ColumnInfo(name = "window_started_at") val windowStartedAt: Long,
    @ColumnInfo(name = "window_ended_at") val windowEndedAt: Long,
    @ColumnInfo(name = "mean_heart_rate_bpm") val meanHeartRateBpm: Double?,
    @ColumnInfo(name = "valid_rr_count") val validRrCount: Int,
    @ColumnInfo(name = "total_rr_count") val totalRrCount: Int,
    @ColumnInfo(name = "coverage") val coverage: Double,
    @ColumnInfo(name = "rejection_ratio") val rejectionRatio: Double?,
    @ColumnInfo(name = "quality") val quality: String,
    @ColumnInfo(name = "quality_reasons_json") val qualityReasonsJson: String,
    @ColumnInfo(name = "rmssd_millis") val rmssdMillis: Double?,
    @ColumnInfo(name = "ln_rmssd") val lnRmssd: Double?,
    @ColumnInfo(name = "sdnn_millis") val sdnnMillis: Double?,
    @ColumnInfo(name = "hrv_algorithm_version") val hrvAlgorithmVersion: String,
    @ColumnInfo(name = "baseline_mean_heart_rate_bpm") val baselineMeanHeartRateBpm: Double?,
    @ColumnInfo(name = "baseline_ln_rmssd") val baselineLnRmssd: Double?,
    @ColumnInfo(name = "current_load_score") val currentLoadScore: Double?,
    @ColumnInfo(name = "trend") val trend: String,
    @ColumnInfo(name = "trend_reasons_json") val trendReasonsJson: String,
    @ColumnInfo(name = "trend_algorithm_version") val trendAlgorithmVersion: String,
    @ColumnInfo(name = "suggestion_duration_minutes") val suggestionDurationMinutes: Int? = null,
    @ColumnInfo(name = "suggestion_generated_at") val suggestionGeneratedAt: Long? = null,
    @ColumnInfo(name = "suggestion_status") val suggestionStatus: String? = null,
    @ColumnInfo(name = "suggestion_responded_at") val suggestionRespondedAt: Long? = null
) {
    init {
        if (quality == "INSUFFICIENT") {
            require(rmssdMillis == null && lnRmssd == null && sdnnMillis == null)
            require(currentLoadScore == null)
        }
    }
}
