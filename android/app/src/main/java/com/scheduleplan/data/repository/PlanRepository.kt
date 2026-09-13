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
import kotlinx.coroutines.CancellationException
import java.util.logging.Logger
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
    private val localWriteMutex = Mutex()
    private val logger = Logger.getLogger(PlanRepository::class.java.name)

    // Local rows and their queue entries are serialized without holding the lock over network IO.
    internal suspend fun <T> withLocalWrite(block: suspend () -> T): T =
        localWriteMutex.withLock { block() }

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
        val planId = withLocalWrite {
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
            }
            planId
        }
        if (BuildConfig.BACKEND_ENABLED) pushPendingChanges()
        return planId
    }

    suspend fun updatePlan(plan: Plan) {
        withLocalWrite {
            val existing = planDao.getPlanEntityById(plan.id) ?: return@withLocalWrite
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
                serverId = existing.serverId,
                createdAt = existing.createdAt,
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
            }
        }
        if (BuildConfig.BACKEND_ENABLED) pushPendingChanges()
    }

    suspend fun deletePlan(id: Long) {
        withLocalWrite {
            val existing = planDao.getPlanEntityById(id) ?: return@withLocalWrite
            // 清理标签关联，避免硬删后残留
            tagDao.deleteCrossRefsByPlanId(id)
            // 先入队（携带 serverId）并本地硬删，再尝试网络补推；
            // 离线时 pending 保留 serverId，联网后仍可补推后端删除
            if (BuildConfig.BACKEND_ENABLED) {
                enqueuePlanSync("delete", id, existing.serverId)
            }
            planDao.hardDeletePlan(existing)
        }
        if (BuildConfig.BACKEND_ENABLED) pushPendingChanges()
    }

    /** 完成/取消完成：只改状态字段，其余保持不变；进入待同步队列。 */
    suspend fun setCompleted(id: Long, completed: Boolean) {
        withLocalWrite {
            val existing = planDao.getPlanEntityById(id) ?: return@withLocalWrite
            planDao.updatePlan(
                existing.copy(
                    status = if (completed) PlanStatus.COMPLETED.label else PlanStatus.PENDING.label,
                    isSynced = false,
                    updatedAt = System.currentTimeMillis()
                )
            )
            if (BuildConfig.BACKEND_ENABLED) {
                enqueuePlanSync("update", id)
            }
        }
        if (BuildConfig.BACKEND_ENABLED) pushPendingChanges()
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
            pushPendingChangesLocked()
            val planList = fetchAllPlans()

            val tagResponse = apiService.getTags()
            if (!tagResponse.isSuccessful) throw IOException("拉取标签失败")
            val tagList = tagResponse.body()?.data ?: throw IOException("标签响应为空")

            withLocalWrite {
                val pendingPlans = pendingSyncDao.getAll().filter { it.entityType == "plan" }
                val pendingLocalIds = pendingPlans.map { it.entityId }.toSet()
                val pendingRemoteDeletes = pendingPlans.filter { it.action == "delete" }.mapNotNull { it.serverId }.toSet()
                val serverToLocalTagIds = mutableMapOf<Long, Long>()
                tagList.forEach { dto ->
                    val serverId = dto.id ?: return@forEach
                    val existing = tagDao.getTagByServerId(serverId)
                    if (existing != null && !existing.isSynced) {
                        serverToLocalTagIds[serverId] = existing.id
                        return@forEach
                    }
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
                    if (serverId in pendingRemoteDeletes) return@forEach
                    val remote = dto.toEntity(serverId)
                    val existing = planDao.getPlanByServerId(serverId)
                    if (existing != null && (!existing.isSynced || existing.id in pendingLocalIds)) return@forEach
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

            }
            val now = System.currentTimeMillis()
            val remoteServerIds = planList.mapNotNull { it.id }.toSet()
            val absent = withLocalWrite {
                planDao.getActiveSyncedPlans().filter { it.isSynced && it.serverId !in remoteServerIds }
            }
            absent.forEach { candidate ->
                val detail = apiService.getPlan(candidate.serverId!!)
                if (detail.code() == 404) withLocalWrite {
                    val current = planDao.getPlanEntityById(candidate.id)
                    val pending = pendingSyncDao.getAll().any { it.entityType == "plan" && it.entityId == candidate.id }
                    if (current == candidate && current.isSynced && !pending) {
                        planDao.hardDeletePlan(current)
                    }
                } else if (!detail.isSuccessful) throw IOException("核对计划失败")
            }
            val hasPending = pendingSyncDao.getAll().isNotEmpty()
            val message = if (hasPending) "已拉取远端，仍有本地修改待补推" else "同步成功"
            syncMetadataDao.upsert(
                SyncMetadataEntity(
                    lastSyncAt = now,
                    status = if (hasPending) SyncStatus.OFFLINE.name else SyncStatus.SUCCESS.name,
                    message = message
                )
            )
            SyncResult(success = !hasPending, message = message)
        } catch (e: CancellationException) {
            throw e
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

    private suspend fun fetchAllPlans(): List<PlanDto> {
        val plans = linkedMapOf<Long, PlanDto>()
        var page = 1
        var expectedTotal: Int? = null
        do {
            val response = apiService.getPlans(page = page, pageSize = 100)
            if (!response.isSuccessful) throw IOException("拉取计划失败: HTTP ${response.code()}")
            val body = response.body() ?: throw IOException("计划响应为空")
            val meta = body.meta ?: throw IOException("计划分页信息缺失")
            if (meta.page != page || meta.pageSize != 100 || meta.total < 0 ||
                (expectedTotal != null && meta.total != expectedTotal)) {
                throw IOException("计划列表在分页期间发生变化，请重试")
            }
            expectedTotal = meta.total
            if (body.data.size != minOf(100, meta.total - plans.size)) {
                throw IOException("计划分页不完整，请重试")
            }
            body.data.forEach { dto ->
                val id = dto.id ?: throw IOException("计划缺少远端标识")
                if (plans.put(id, dto) != null) throw IOException("计划分页重复，请重试")
            }
            page++
        } while (plans.size < expectedTotal!!)
        return plans.values.toList()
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

    suspend fun pushPendingChanges() = syncMutex.withLock { pushPendingChangesLocked() }

    private suspend fun pushPendingChangesLocked() {
        if (!BuildConfig.BACKEND_ENABLED) return
        pendingSyncDao.getAll().forEach { pending ->
            try {
                when (pending.entityType) {
                    "plan" -> pushPlanPending(pending)
                    "tag" -> pushTagPending(pending)
                    else -> logger.warning("Unknown queued entity type")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warning("Pending sync failed: " + e.javaClass.simpleName)
            }
        }
        // 还有积压说明刚才没推完（离线/断网）：挂网络约束的一次性任务，联网即补推
        if (pendingSyncDao.getAll().isNotEmpty()) {
            syncScheduler.requestSyncOnce()
        }
    }

    private suspend fun pushPlanPending(pending: PendingSyncEntity) {
        val snapshot = withLocalWrite {
            if (pendingSyncDao.getAll().none { it.id == pending.id }) return@withLocalWrite null
            val entity = planDao.getPlanEntityById(pending.entityId)
            entity to entity?.toCreateDto()
        } ?: return
        val entity = snapshot.first
        when (pending.action) {
            "delete" -> {
                // 本地行可能已硬删，优先使用 pending 中保存的 serverId
                val serverId = pending.serverId ?: entity?.serverId
                if (serverId != null) {
                    val response = apiService.deletePlan(serverId)
                    if (!response.isSuccessful && response.code() != 404) {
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
                val dto = snapshot.second!!
                val serverId = target.serverId
                if (serverId == null) {
                    val response = apiService.createPlan(dto)
                    val createdId = response.body()?.data?.id
                    if (!response.isSuccessful || createdId == null) {
                        throw IOException("创建计划失败: HTTP ${response.code()}")
                    }
                    acknowledgePlan(pending, target, createdId)
                } else {
                    val response = apiService.updatePlan(serverId, dto)
                    if (!response.isSuccessful) {
                        throw IOException("更新计划失败: HTTP ${response.code()}")
                    }
                    acknowledgePlan(pending, target, serverId)
                }
                pendingSyncDao.deleteById(pending.id)
            }
        }
    }

    private suspend fun acknowledgePlan(pending: PendingSyncEntity, sent: PlanEntity, serverId: Long) {
        withLocalWrite {
            val latest = planDao.getPlanEntityById(sent.id)
            if (latest == null) {
                // A local deletion while POST was in flight must also delete the new remote row.
                enqueuePlanSync("delete", sent.id, serverId)
            } else {
                val sameOperation = pendingSyncDao.getAll().any { it.id == pending.id }
                planDao.updatePlan(latest.copy(serverId = serverId, isSynced = sameOperation && latest == sent))
            }
        }
    }

    private suspend fun pushTagPending(pending: PendingSyncEntity) {
        when (pending.action) {
            "delete" -> {
                val serverId = pending.serverId
                if (serverId != null) {
                    val response = apiService.deleteTag(serverId)
                    if (!response.isSuccessful && response.code() != 404) {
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

    private suspend fun PlanEntity.toCreateDto(): PlanDto =
        toDomain().copy(tags = tagDao.getTagsByPlanId(id).map { it.toDomain() }).toCreateDto()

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
