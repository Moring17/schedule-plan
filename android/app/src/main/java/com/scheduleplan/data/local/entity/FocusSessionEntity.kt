package com.scheduleplan.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

@Entity(
    tableName = "focus_sessions",
    foreignKeys = [
        ForeignKey(
            entity = PlanEntity::class,
            parentColumns = ["id"],
            childColumns = ["plan_id"],
            onDelete = ForeignKey.SET_NULL
        ),
        ForeignKey(
            entity = TagEntity::class,
            parentColumns = ["id"],
            childColumns = ["main_tag_id"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["plan_id"]),
        Index(value = ["main_tag_id"]),
        Index(value = ["status"]),
        Index(value = ["active_slot"], unique = true)
    ]
)
data class FocusSessionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    @ColumnInfo(name = "plan_id")
    val planId: Long?,

    @ColumnInfo(name = "plan_title_snapshot")
    val planTitleSnapshot: String,

    @ColumnInfo(name = "main_tag_id")
    val mainTagId: Long?,

    @ColumnInfo(name = "main_tag_name_snapshot")
    val mainTagNameSnapshot: String,

    @ColumnInfo(name = "planned_start_at")
    val plannedStartAt: Long?,

    @ColumnInfo(name = "target_duration_sec")
    val targetDurationSec: Long,

    @ColumnInfo(name = "started_at")
    val startedAt: Long,

    @ColumnInfo(name = "ended_at")
    val endedAt: Long?,

    @ColumnInfo(name = "status")
    val status: String,

    @ColumnInfo(name = "result")
    val result: String?,

    @ColumnInfo(name = "active_slot")
    val activeSlot: Int?,

    @ColumnInfo(name = "created_at")
    val createdAt: Long,

    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)

data class FocusSessionWithEvents(
    @Embedded
    val session: FocusSessionEntity,

    @Relation(
        parentColumn = "id",
        entityColumn = "session_id"
    )
    val events: List<FocusEventEntity>
)
