package com.scheduleplan.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "focus_sensor_samples",
    foreignKeys = [
        ForeignKey(
            entity = FocusSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["session_id", "connection_generation", "sequence_no"], unique = true),
        Index(value = ["session_id", "received_at"])
    ]
)
data class FocusSensorSampleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "session_id") val sessionId: Long,
    @ColumnInfo(name = "connection_generation") val connectionGeneration: Long,
    @ColumnInfo(name = "sequence_no") val sequenceNo: Long,
    @ColumnInfo(name = "received_at") val receivedAt: Long,
    @ColumnInfo(name = "heart_rate_bpm") val heartRateBpm: Int,
    @ColumnInfo(name = "rr_source") val rrSource: String,
    @ColumnInfo(name = "rr_raw_json") val rrRawJson: String,
    @ColumnInfo(name = "energy_expended") val energyExpended: Int?,
    @ColumnInfo(name = "sensor_contact") val sensorContact: String
)
