package com.scheduleplan.data.repository

import com.scheduleplan.BuildConfig

import com.scheduleplan.data.local.dao.PendingSyncDao
import com.scheduleplan.data.local.dao.TagDao
import com.scheduleplan.data.local.entity.PendingSyncEntity
import com.scheduleplan.data.local.entity.TagEntity
import com.scheduleplan.domain.model.Tag
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TagRepository @Inject constructor(
    private val tagDao: TagDao,
    private val pendingSyncDao: PendingSyncDao,
    private val planRepository: PlanRepository
) {

    fun getAllTags(): Flow<List<Tag>> =
        tagDao.getAllTags().map { list -> list.map { it.toDomain() } }

    suspend fun getTagsByPlanId(planId: Long): List<Tag> =
        tagDao.getTagsByPlanId(planId).map { it.toDomain() }

    suspend fun createTag(tag: Tag): Long {
        val entity = TagEntity(
            name = tag.name,
            color = tag.color,
            sortOrder = tag.sortOrder
        )
        val localId = tagDao.insertTag(entity)
        if (BuildConfig.BACKEND_ENABLED) {
            enqueueTagSync("create", localId, null)
            planRepository.pushPendingChanges()
        }
        return localId
    }

    suspend fun updateTag(tag: Tag) {
        val existing = tagDao.getTagById(tag.id)
        val entity = TagEntity(
            id = tag.id,
            name = tag.name,
            color = tag.color,
            sortOrder = tag.sortOrder,
            isSynced = false,
            serverId = existing?.serverId
        )
        tagDao.updateTag(entity)
        if (BuildConfig.BACKEND_ENABLED) {
            enqueueTagSync("update", tag.id, existing?.serverId)
            planRepository.pushPendingChanges()
        }
    }

    suspend fun deleteTag(tag: Tag) {
        val existing = tagDao.getTagById(tag.id)
        val entity = TagEntity(
            id = tag.id,
            name = tag.name,
            color = tag.color,
            sortOrder = tag.sortOrder
        )
        // 先清理本地计划-标签关联，避免残留
        tagDao.deleteCrossRefsByTagId(tag.id)
        tagDao.deleteTag(entity)
        if (BuildConfig.BACKEND_ENABLED) {
            enqueueTagSync("delete", tag.id, existing?.serverId)
            planRepository.pushPendingChanges()
        }
    }

    private suspend fun enqueueTagSync(action: String, tagId: Long, serverId: Long?) {
        listOf("create", "update", "delete").forEach { existingAction ->
            pendingSyncDao.deleteByEntity("tag", existingAction, tagId)
        }
        pendingSyncDao.insert(
            PendingSyncEntity(
                entityType = "tag",
                action = action,
                entityId = tagId,
                serverId = serverId
            )
        )
    }

    private fun TagEntity.toDomain(): Tag = Tag(
        id = id,
        name = name,
        color = color,
        sortOrder = sortOrder,
        isSynced = isSynced
    )
}
