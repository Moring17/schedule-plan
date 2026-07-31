package com.scheduleplan.data.local.entity

import androidx.room.Embedded
import androidx.room.Junction
import androidx.room.Relation

data class PlanWithTags(
    @Embedded val plan: PlanEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "id",
        associateBy = Junction(
            value = PlanTagCrossRef::class,
            parentColumn = "plan_id",
            entityColumn = "tag_id"
        )
    )
    val tags: List<TagEntity>
)
