package com.scheduleplan.data.repository

import com.scheduleplan.data.local.dao.PlanDao
import com.scheduleplan.data.local.dao.TagDao
import com.scheduleplan.data.local.entity.PlanEntity
import com.scheduleplan.data.local.entity.PlanTagCrossRef
import com.scheduleplan.data.local.entity.PlanWithTags
import com.scheduleplan.data.local.entity.TagEntity
import com.scheduleplan.domain.model.Plan
import com.scheduleplan.domain.model.PlanStatus
import com.scheduleplan.domain.model.Priority
import com.scheduleplan.domain.model.Tag
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlanRepository @Inject constructor(
    private val planDao: PlanDao,
    private val tagDao: TagDao
) {

    fun getAllPlans(): Flow<List<Plan>> =
        planDao.getAllPlansWithTags().map { list -> list.map { it.toDomain() } }

    suspend fun getPlanById(id: Long): Plan? =
        planDao.getPlanWithTagsById(id)?.toDomain()

    fun getPlansByDay(startOfDay: Long, endOfDay: Long): Flow<List<Plan>> =
        planDao.getPlansByDay(startOfDay, endOfDay).map { list -> list.map { it.toDomain() } }

    fun getPlansByMonth(startOfMonth: Long, endOfMonth: Long): Flow<List<Plan>> =
        planDao.getPlansByMonth(startOfMonth, endOfMonth).map { list -> list.map { it.toDomain() } }

    fun searchPlans(keyword: String): Flow<List<Plan>> =
        planDao.searchPlans(keyword).map { list -> list.map { it.toDomain() } }

    suspend fun createPlan(plan: Plan): Long {
        val now = System.currentTimeMillis()
        val entity = PlanEntity(
            title = plan.title,
            description = plan.description,
            startTime = plan.startTime?.toEpochMillis(),
            endTime = plan.endTime?.toEpochMillis(),
            priority = plan.priority.value,
            status = plan.status.label,
            createdAt = now,
            updatedAt = now
        )
        val planId = planDao.insertPlan(entity)
        // 关联标签
        plan.tags.forEach { tag ->
            if (tag.id > 0) {
                tagDao.insertCrossRef(PlanTagCrossRef(planId = planId, tagId = tag.id))
            }
        }
        return planId
    }

    suspend fun updatePlan(plan: Plan) {
        val entity = PlanEntity(
            id = plan.id,
            title = plan.title,
            description = plan.description,
            startTime = plan.startTime?.toEpochMillis(),
            endTime = plan.endTime?.toEpochMillis(),
            priority = plan.priority.value,
            status = plan.status.label,
            isSynced = false,
            createdAt = plan.createdAt.toEpochMillis(),
            updatedAt = System.currentTimeMillis(),
            deletedAt = plan.deletedAt?.toEpochMillis()
        )
        planDao.updatePlan(entity)
        // 更新标签关联：先删后插
        tagDao.deleteCrossRefsByPlanId(plan.id)
        plan.tags.forEach { tag ->
            if (tag.id > 0) {
                tagDao.insertCrossRef(PlanTagCrossRef(planId = plan.id, tagId = tag.id))
            }
        }
    }

    suspend fun deletePlan(id: Long) {
        val now = System.currentTimeMillis()
        planDao.softDeletePlan(id, now, now)
    }

    // --- 映射 ---

    private fun PlanWithTags.toDomain(): Plan = Plan(
        id = plan.id,
        title = plan.title,
        description = plan.description,
        startTime = plan.startTime?.toLocalDateTime(),
        endTime = plan.endTime?.toLocalDateTime(),
        priority = Priority.fromValue(plan.priority),
        status = PlanStatus.fromLabel(plan.status),
        isSynced = plan.isSynced,
        createdAt = plan.createdAt.toLocalDateTime(),
        updatedAt = plan.updatedAt.toLocalDateTime(),
        deletedAt = plan.deletedAt?.toLocalDateTime(),
        tags = tags.map { it.toDomain() }
    )

    private fun PlanEntity.toDomain(): Plan = Plan(
        id = id,
        title = title,
        description = description,
        startTime = startTime?.toLocalDateTime(),
        endTime = endTime?.toLocalDateTime(),
        priority = Priority.fromValue(priority),
        status = PlanStatus.fromLabel(status),
        isSynced = isSynced,
        createdAt = createdAt.toLocalDateTime(),
        updatedAt = updatedAt.toLocalDateTime(),
        deletedAt = deletedAt?.toLocalDateTime()
    )

    private fun TagEntity.toDomain(): Tag = Tag(
        id = id,
        name = name,
        color = color,
        sortOrder = sortOrder,
        isSynced = isSynced
    )

    private fun Long.toLocalDateTime(): LocalDateTime =
        Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDateTime()

    private fun LocalDateTime.toEpochMillis(): Long =
        this.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
}
