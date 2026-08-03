package com.scheduleplan.data.repository

import com.scheduleplan.data.local.dao.PlanDao
import com.scheduleplan.data.local.dao.SyncMetadataDao
import com.scheduleplan.data.local.dao.TagDao
import com.scheduleplan.data.local.entity.PlanEntity
import com.scheduleplan.data.local.entity.PlanTagCrossRef
import com.scheduleplan.data.local.entity.PlanWithTags
import com.scheduleplan.data.local.entity.SyncMetadataEntity
import com.scheduleplan.data.local.entity.TagEntity
import com.scheduleplan.data.remote.ApiService
import com.scheduleplan.data.remote.dto.PlanDto
import com.scheduleplan.data.sync.SyncResult
import com.scheduleplan.data.sync.SyncState
import com.scheduleplan.data.sync.SyncStatus
import com.scheduleplan.domain.model.Plan
import com.scheduleplan.domain.model.PlanStatus
import com.scheduleplan.domain.model.Priority
import com.scheduleplan.domain.model.Tag
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlanRepository @Inject constructor(
    private val planDao: PlanDao,
    private val tagDao: TagDao,
    private val syncMetadataDao: SyncMetadataDao,
    private val apiService: ApiService
) {

    private val syncMutex = Mutex()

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
        pushCreateToServer(plan, planId)
        return planId
    }

    suspend fun updatePlan(plan: Plan) {
        val existing = planDao.getPlanEntityById(plan.id)
        val entity = PlanEntity(
            id = plan.id,
            title = plan.title,
            description = plan.description,
            startTime = plan.startTime?.toEpochMillis(),
            endTime = plan.endTime?.toEpochMillis(),
            priority = plan.priority.value,
            status = plan.status.label,
            isSynced = false,
            serverId = existing?.serverId,
            createdAt = existing?.createdAt ?: plan.createdAt.toEpochMillis(),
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
        val serverId = existing?.serverId
        if (serverId != null) {
            pushUpdateToServer(plan, serverId)
        } else {
            pushCreateToServer(plan, plan.id)
        }
    }

    suspend fun deletePlan(id: Long) {
        val entity = planDao.getPlanEntityById(id)
        val now = System.currentTimeMillis()
        planDao.softDeletePlan(id, now, now)
        entity?.serverId?.let { serverId ->
            runCatching {
                val response = apiService.deletePlan(serverId)
                if (!response.isSuccessful) {
                    throw IOException("删除失败: HTTP ${response.code()}")
                }
            }
        }
    }

    /**
     * 从后端全量拉取计划与标签并合并进本地 Room。
     * 本地已同步行按 server_id 更新，未同步的离线数据保留。
     */
    suspend fun syncFromServer(): SyncResult = syncMutex.withLock {
        try {
            val planResponse = apiService.getPlans(page = 1, pageSize = 100)
            if (!planResponse.isSuccessful) {
                throw IOException("拉取计划失败: HTTP ${planResponse.code()}")
            }
            val planList = planResponse.body()?.data.orEmpty()

            val tagResponse = apiService.getTags()
            val tagList = if (tagResponse.isSuccessful) {
                tagResponse.body()?.data.orEmpty()
            } else {
                emptyList()
            }

            val serverToLocalTagIds = mutableMapOf<Long, Long>()
            tagList.forEach { dto ->
                val serverId = dto.id ?: return@forEach
                val existing = tagDao.getTagByServerId(serverId)
                if (existing != null) {
                    val updated = existing.copy(
                        name = dto.name,
                        color = dto.color ?: existing.color,
                        sortOrder = dto.sortOrder ?: existing.sortOrder,
                        isSynced = true,
                        serverId = serverId
                    )
                    tagDao.updateTag(updated)
                    serverToLocalTagIds[serverId] = existing.id
                } else {
                    val localId = tagDao.insertTag(
                        TagEntity(
                            name = dto.name,
                            color = dto.color ?: "#6366F1",
                            sortOrder = dto.sortOrder ?: 0,
                            isSynced = true,
                            serverId = serverId
                        )
                    )
                    serverToLocalTagIds[serverId] = localId
                }
            }

            planList.forEach { dto ->
                val serverId = dto.id ?: return@forEach
                val remote = dto.toEntity(serverId)
                val existing = planDao.getPlanByServerId(serverId)
                val localId = if (existing != null) {
                    planDao.updatePlan(
                        existing.copy(
                            title = remote.title,
                            description = remote.description,
                            startTime = remote.startTime,
                            endTime = remote.endTime,
                            priority = remote.priority,
                            status = remote.status,
                            isSynced = true,
                            serverId = serverId,
                            createdAt = remote.createdAt,
                            updatedAt = remote.updatedAt
                        )
                    )
                    existing.id
                } else {
                    planDao.insertPlan(remote.copy(id = 0, serverId = serverId))
                }

                tagDao.deleteCrossRefsByPlanId(localId)
                dto.tagIds.orEmpty().forEach { tagServerId ->
                    serverToLocalTagIds[tagServerId]?.let { tagLocalId ->
                        tagDao.insertCrossRef(PlanTagCrossRef(planId = localId, tagId = tagLocalId))
                    }
                }
            }

            syncMetadataDao.upsert(
                SyncMetadataEntity(
                    lastSyncAt = System.currentTimeMillis(),
                    status = SyncStatus.SUCCESS.name,
                    message = "同步成功"
                )
            )
            SyncResult(success = true, message = "同步成功")
        } catch (e: Exception) {
            syncMetadataDao.upsert(
                SyncMetadataEntity(
                    lastSyncAt = syncMetadataDao.get()?.lastSyncAt,
                    status = SyncStatus.OFFLINE.name,
                    message = e.message
                )
            )
            SyncResult(success = false, message = e.message)
        }
    }

    suspend fun getSyncState(): SyncState {
        val meta = syncMetadataDao.get() ?: return SyncState()
        return SyncState(
            status = runCatching { SyncStatus.valueOf(meta.status.uppercase()) }
                .getOrDefault(SyncStatus.OFFLINE),
            lastSyncAt = meta.lastSyncAt?.toLocalDateTime(),
            message = meta.message
        )
    }

    private suspend fun pushCreateToServer(plan: Plan, localId: Long) {
        runCatching {
            val response = apiService.createPlan(plan.toCreateDto())
            if (response.isSuccessful) {
                response.body()?.data?.id?.let { serverId ->
                    planDao.bindServerId(localId, serverId)
                }
            }
        }
    }

    private suspend fun pushUpdateToServer(plan: Plan, serverId: Long) {
        runCatching {
            val response = apiService.updatePlan(serverId, plan.toCreateDto())
            if (response.isSuccessful) {
                planDao.markAsSynced(listOf(plan.id))
            } else {
                throw IOException("更新失败: HTTP ${response.code()}")
            }
        }
    }

    private suspend fun Plan.toCreateDto(): PlanDto {
        val tagServerIds = tags.mapNotNull { tag ->
            tagDao.getTagById(tag.id)?.serverId
        }
        return PlanDto(
            title = title,
            description = description.ifBlank { null },
            startTime = startTime?.toIsoString(),
            endTime = endTime?.toIsoString(),
            priority = priority.serverValue,
            status = status.serverValue,
            tagIds = tagServerIds
        )
    }

    private fun PlanDto.toEntity(serverId: Long): PlanEntity = PlanEntity(
        title = title,
        description = description ?: "",
        startTime = startTime?.parseIsoTime()?.toEpochMillis(),
        endTime = endTime?.parseIsoTime()?.toEpochMillis(),
        priority = priority.toPriorityValue(),
        status = status.toStatusLabel(),
        isSynced = true,
        serverId = serverId,
        createdAt = createdAt?.parseIsoTime()?.toEpochMillis() ?: System.currentTimeMillis(),
        updatedAt = updatedAt?.parseIsoTime()?.toEpochMillis() ?: System.currentTimeMillis()
    )

    private val Priority.serverValue: String
        get() = when (this) {
            Priority.HIGH -> "high"
            Priority.MEDIUM -> "medium"
            Priority.LOW -> "low"
        }

    private fun String?.toPriorityValue(): Int = when (this) {
        "high" -> Priority.HIGH.value
        "low" -> Priority.LOW.value
        else -> Priority.MEDIUM.value
    }

    private val PlanStatus.serverValue: String
        get() = when (this) {
            PlanStatus.PENDING -> "todo"
            PlanStatus.IN_PROGRESS -> "in_progress"
            PlanStatus.COMPLETED -> "done"
            PlanStatus.CANCELLED -> "cancelled"
        }

    private fun String?.toStatusLabel(): String = when (this) {
        "in_progress" -> PlanStatus.IN_PROGRESS.label
        "done" -> PlanStatus.COMPLETED.label
        "cancelled" -> PlanStatus.CANCELLED.label
        else -> PlanStatus.PENDING.label
    }

    private fun String.parseIsoTime(): LocalDateTime =
        runCatching { LocalDateTime.parse(this) }
            .getOrElse {
                OffsetDateTime.parse(this)
                    .atZoneSameInstant(ZoneId.systemDefault())
                    .toLocalDateTime()
            }

    private fun LocalDateTime.toIsoString(): String =
        format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)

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
