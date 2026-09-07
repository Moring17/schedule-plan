package com.scheduleplan.data.repository

import com.scheduleplan.BuildConfig

import com.scheduleplan.data.local.dao.PlanDao
import com.scheduleplan.data.local.dao.PendingSyncDao
import com.scheduleplan.data.local.dao.SyncMetadataDao
import com.scheduleplan.data.local.dao.TagDao
import com.scheduleplan.data.local.entity.PendingSyncEntity
import com.scheduleplan.data.local.entity.PlanEntity
import com.scheduleplan.data.local.entity.PlanTagCrossRef
import com.scheduleplan.data.local.entity.PlanWithTags
import com.scheduleplan.data.local.entity.SyncMetadataEntity
import com.scheduleplan.data.local.entity.TagEntity
import com.scheduleplan.data.remote.ApiService
import com.scheduleplan.data.remote.dto.PlanDto
import com.scheduleplan.data.remote.dto.TagDto
import com.scheduleplan.data.sync.parseIsoTime
import com.scheduleplan.data.sync.priorityToServer
import com.scheduleplan.data.sync.priorityValueFromServer
import com.scheduleplan.data.sync.SyncResult
import com.scheduleplan.data.sync.SyncState
import com.scheduleplan.data.sync.SyncStatus
import com.scheduleplan.data.sync.statusLabelFromServer
import com.scheduleplan.data.sync.statusToServer
import com.scheduleplan.data.sync.toIsoString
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
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlanRepository @Inject constructor(
    private val planDao: PlanDao,
    private val tagDao: TagDao,
    private val syncMetadataDao: SyncMetadataDao,
    private val pendingSyncDao: PendingSyncDao,
    private val apiService: ApiService,
    private val syncScheduler: com.scheduleplan.data.sync.SyncScheduler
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

    /** Plan 同步页使用：只暴露离线创建、尚未补推的计划。 */
    fun observePendingPlanCreates(): Flow<List<Plan>> =
        pendingSyncDao.observePendingPlanCreates().map { list -> list.map { it.toDomain() } }

    suspend fun createPlan(plan: Plan): Long {
        val now = System.currentTimeMillis()
        val entity = PlanEntity(
            title = plan.title,
            description = plan.description,
            startTime = plan.startTime?.toEpochMillis(),
            endTime = plan.endTime?.toEpochMillis(),
            priority = plan.priority.value,
            status = plan.status.label,
            source = plan.source,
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
        if (BuildConfig.BACKEND_ENABLED) {
            enqueuePlanSync("create", planId)
            pushPendingChanges()
        }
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
            source = plan.source,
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
        if (BuildConfig.BACKEND_ENABLED) {
            enqueuePlanSync("update", plan.id)
            pushPendingChanges()
        }
    }

    suspend fun deletePlan(id: Long) {
        val existing = planDao.getPlanEntityById(id) ?: return
        // 清理标签关联，避免硬删后残留
        tagDao.deleteCrossRefsByPlanId(id)
        // 先入队（携带 serverId）并推送删除，再本地硬删；
        // 离线时 pending 保留 serverId，联网后仍可补推后端删除
        if (BuildConfig.BACKEND_ENABLED) {
            enqueuePlanSync("delete", id, existing.serverId)
            pushPendingChanges()
        }
        planDao.hardDeletePlan(existing)
    }

    /** 完成/取消完成：只改状态字段，其余保持不变；进入待同步队列。 */
    suspend fun setCompleted(id: Long, completed: Boolean) {
        val existing = planDao.getPlanEntityById(id) ?: return
        planDao.updatePlan(
            existing.copy(
                status = if (completed) PlanStatus.COMPLETED.label else PlanStatus.PENDING.label,
                isSynced = false,
                updatedAt = System.currentTimeMillis()
            )
        )
        if (BuildConfig.BACKEND_ENABLED) {
            enqueuePlanSync("update", id)
            pushPendingChanges()
        }
    }

    /**
     * 从后端全量拉取计划与标签并合并进本地 Room。
     * 本地已同步行按 server_id 更新，未同步的离线数据保留。
     */
    suspend fun syncFromServer(): SyncResult = syncMutex.withLock {
        if (!BuildConfig.BACKEND_ENABLED) {
            syncMetadataDao.upsert(
                SyncMetadataEntity(
                    lastSyncAt = null,
                    status = SyncStatus.OFFLINE.name,
                    message = "体验版仅使用本机数据"
                )
            )
            return@withLock SyncResult(success = true, message = "体验版仅使用本机数据")
        }
        try {
            pushPendingChanges()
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

            val now = System.currentTimeMillis()
            val remoteServerIds = planList.mapNotNull { it.id }.toSet()
            planDao.getActiveSyncedPlans()
                .filter { it.serverId !in remoteServerIds }
                .forEach { planDao.softDeletePlan(it.id, now, now) }

            syncMetadataDao.upsert(
                SyncMetadataEntity(
                    lastSyncAt = now,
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

    /** 已到结束时间未完成（待提醒）的计划：排除已完成与已取消。 */
    suspend fun getPlansNeedingReminder(now: LocalDateTime): List<Plan> =
        planDao.getPlansPastEndAtOrBefore(
            now = now.toEpochMillis(),
            completedLabel = PlanStatus.COMPLETED.label,
            cancelledLabel = PlanStatus.CANCELLED.label
        ).map { it.toDomain() }

    private suspend fun enqueuePlanSync(action: String, planId: Long, serverId: Long? = null) {
        listOf("create", "update", "delete").forEach { existingAction ->
            pendingSyncDao.deleteByEntity("plan", existingAction, planId)
        }
        pendingSyncDao.insert(
            PendingSyncEntity(
                entityType = "plan",
                action = action,
                entityId = planId,
                serverId = serverId
            )
        )
    }

    suspend fun pushPendingChanges() {
        pendingSyncDao.getAll().forEach { pending ->
            runCatching {
                when (pending.entityType) {
                    "plan" -> pushPlanPending(pending)
                    "tag" -> pushTagPending(pending)
                    else -> pendingSyncDao.deleteById(pending.id)
                }
            }
        }
        // 还有积压说明刚才没推完（离线/断网）：挂网络约束的一次性任务，联网即补推
        if (pendingSyncDao.getAll().isNotEmpty()) {
            syncScheduler.requestSyncOnce()
        }
    }

    private suspend fun pushPlanPending(pending: PendingSyncEntity) {
        val entity = planDao.getPlanEntityById(pending.entityId)
        when (pending.action) {
            "delete" -> {
                // 本地行可能已硬删，优先使用 pending 中保存的 serverId
                val serverId = pending.serverId ?: entity?.serverId
                if (serverId != null) {
                    val response = apiService.deletePlan(serverId)
                    if (!response.isSuccessful) {
                        throw IOException("删除失败: HTTP ${response.code()}")
                    }
                }
                pendingSyncDao.deleteById(pending.id)
            }
            "create", "update" -> {
                val target = entity ?: run {
                    pendingSyncDao.deleteById(pending.id)
                    return
                }
                val dto = target.toCreateDto()
                val serverId = target.serverId
                if (serverId == null) {
                    val response = apiService.createPlan(dto)
                    val createdId = response.body()?.data?.id
                    if (!response.isSuccessful || createdId == null) {
                        throw IOException("创建计划失败: HTTP ${response.code()}")
                    }
                    planDao.bindServerId(target.id, createdId)
                    planDao.markAsSynced(listOf(target.id))
                } else {
                    val response = apiService.updatePlan(serverId, dto)
                    if (!response.isSuccessful) {
                        throw IOException("更新计划失败: HTTP ${response.code()}")
                    }
                    planDao.markAsSynced(listOf(target.id))
                }
                pendingSyncDao.deleteById(pending.id)
            }
        }
    }

    private suspend fun pushTagPending(pending: PendingSyncEntity) {
        when (pending.action) {
            "delete" -> {
                val serverId = pending.serverId
                if (serverId != null) {
                    val response = apiService.deleteTag(serverId)
                    if (!response.isSuccessful) {
                        throw IOException("删除标签失败: HTTP ${response.code()}")
                    }
                }
                pendingSyncDao.deleteById(pending.id)
            }
            "create", "update" -> {
                val entity = tagDao.getTagById(pending.entityId) ?: run {
                    pendingSyncDao.deleteById(pending.id)
                    return
                }
                val dto = TagDto(
                    name = entity.name,
                    color = entity.color,
                    sortOrder = entity.sortOrder
                )
                val serverId = entity.serverId
                if (serverId == null) {
                    val response = apiService.createTag(dto)
                    val createdId = response.body()?.data?.id
                    if (!response.isSuccessful || createdId == null) {
                        throw IOException("创建标签失败: HTTP ${response.code()}")
                    }
                    tagDao.bindServerId(entity.id, createdId)
                    tagDao.markAsSynced(listOf(entity.id))
                } else {
                    val response = apiService.updateTag(serverId, dto)
                    if (!response.isSuccessful) {
                        throw IOException("更新标签失败: HTTP ${response.code()}")
                    }
                    tagDao.markAsSynced(listOf(entity.id))
                }
                pendingSyncDao.deleteById(pending.id)
            }
        }
    }

    private suspend fun PlanEntity.toCreateDto(): PlanDto = toDomain().toCreateDto()

    private suspend fun Plan.toCreateDto(): PlanDto {
        val tagServerIds = tags.mapNotNull { tag ->
            tagDao.getTagById(tag.id)?.serverId
        }
        return PlanDto(
            title = title,
            description = description.ifBlank { null },
            startTime = startTime?.let { toIsoString(it) },
            endTime = endTime?.let { toIsoString(it) },
            priority = priorityToServer(priority),
            status = statusToServer(status),
            tagIds = tagServerIds,
            source = source
        )
    }

    private fun PlanDto.toEntity(serverId: Long): PlanEntity = PlanEntity(
        title = title,
        description = description ?: "",
        startTime = startTime?.let { parseIsoTime(it) }?.toEpochMillis(),
        endTime = endTime?.let { parseIsoTime(it) }?.toEpochMillis(),
        priority = priorityValueFromServer(priority),
        status = statusLabelFromServer(status),
        isSynced = true,
        serverId = serverId,
        source = source ?: "user",
        createdAt = createdAt?.let { parseIsoTime(it) }?.toEpochMillis() ?: System.currentTimeMillis(),
        updatedAt = updatedAt?.let { parseIsoTime(it) }?.toEpochMillis() ?: System.currentTimeMillis()
    )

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
        tags = tags.map { it.toDomain() },
        source = plan.source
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
        deletedAt = deletedAt?.toLocalDateTime(),
        source = source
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
