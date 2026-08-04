package com.scheduleplan.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.scheduleplan.data.local.entity.PlanTagCrossRef
import com.scheduleplan.data.local.entity.TagEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TagDao {

    @Query("SELECT * FROM tags ORDER BY sort_order ASC, id ASC")
    fun getAllTags(): Flow<List<TagEntity>>

    @Query("SELECT * FROM tags WHERE id = :id")
    suspend fun getTagById(id: Long): TagEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTag(tag: TagEntity): Long

    @Update
    suspend fun updateTag(tag: TagEntity)

    @Delete
    suspend fun deleteTag(tag: TagEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCrossRef(crossRef: PlanTagCrossRef)

    @Query("DELETE FROM plan_tag_cross WHERE plan_id = :planId")
    suspend fun deleteCrossRefsByPlanId(planId: Long)

    @Query("DELETE FROM plan_tag_cross WHERE tag_id = :tagId")
    suspend fun deleteCrossRefsByTagId(tagId: Long)

    @Transaction
    @Query(
        "SELECT tags.id, tags.name, tags.color, tags.sort_order, tags.is_synced, tags.server_id " +
            "FROM tags INNER JOIN plan_tag_cross ON tags.id = plan_tag_cross.tag_id " +
            "WHERE plan_tag_cross.plan_id = :planId"
    )
    suspend fun getTagsByPlanId(planId: Long): List<TagEntity>

    @Query("SELECT * FROM tags WHERE is_synced = 0")
    suspend fun getUnsyncedTags(): List<TagEntity>

    @Query("UPDATE tags SET is_synced = 1 WHERE id IN (:ids)")
    suspend fun markAsSynced(ids: List<Long>)

    @Query("SELECT * FROM tags WHERE server_id = :serverId LIMIT 1")
    suspend fun getTagByServerId(serverId: Long): TagEntity?

    @Query("UPDATE tags SET server_id = :serverId, is_synced = 1 WHERE id = :id")
    suspend fun bindServerId(id: Long, serverId: Long)
}
