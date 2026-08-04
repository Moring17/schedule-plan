package com.scheduleplan.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "plan_tag_cross",
    primaryKeys = ["plan_id", "tag_id"],
    indices = [Index(value = ["tag_id"])]
)
data class PlanTagCrossRef(
    @ColumnInfo(name = "plan_id")
    val planId: Long,

    @ColumnInfo(name = "tag_id")
    val tagId: Long
)
