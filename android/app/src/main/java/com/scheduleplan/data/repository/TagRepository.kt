package com.scheduleplan.data.repository

import com.scheduleplan.data.local.dao.TagDao
import com.scheduleplan.data.local.entity.TagEntity
import com.scheduleplan.domain.model.Tag
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TagRepository @Inject constructor(
    private val tagDao: TagDao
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
        return tagDao.insertTag(entity)
    }

    suspend fun updateTag(tag: Tag) {
        val entity = TagEntity(
            id = tag.id,
            name = tag.name,
            color = tag.color,
            sortOrder = tag.sortOrder,
            isSynced = false
        )
        tagDao.updateTag(entity)
    }

    suspend fun deleteTag(tag: Tag) {
        val entity = TagEntity(
            id = tag.id,
            name = tag.name,
            color = tag.color,
            sortOrder = tag.sortOrder
        )
        tagDao.deleteTag(entity)
    }

    private fun TagEntity.toDomain(): Tag = Tag(
        id = id,
        name = name,
        color = color,
        sortOrder = sortOrder,
        isSynced = isSynced
    )
}
