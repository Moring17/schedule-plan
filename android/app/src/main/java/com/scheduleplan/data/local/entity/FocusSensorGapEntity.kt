package com.scheduleplan.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "focus_sensor_gaps",
    foreignKeys = [
        ForeignKey(
            entity = FocusSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["session_id", "open_marker"], unique = true),
        Index(value = ["session_id", "started_at"])
    ]
)
data class FocusSensorGapEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "session_id") val sessionId: Long,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "ended_at") val endedAt: Long?,
    @ColumnInfo(name = "reason") val reason: String,
    @ColumnInfo(name = "open_marker") val openMarker: Int?
) {
    init {
        require(openMarker == null || openMarker == 1)
        require((endedAt == null) == (openMarker == 1))
        require(endedAt == null || endedAt >= startedAt)
    }
}
