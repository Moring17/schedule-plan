package com.scheduleplan.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.scheduleplan.data.local.dao.AiCacheDao
import com.scheduleplan.data.local.dao.AiMessageDao
import com.scheduleplan.data.local.dao.AiPendingWriteDao
import com.scheduleplan.data.local.dao.GbHealthDailyDao
import com.scheduleplan.data.local.dao.FocusSessionDao
import com.scheduleplan.data.local.dao.PlanDao
import com.scheduleplan.data.local.dao.PendingSyncDao
import com.scheduleplan.data.local.dao.SyncMetadataDao
import com.scheduleplan.data.local.dao.TagDao
import com.scheduleplan.data.local.entity.PlanEntity
import com.scheduleplan.data.local.entity.AiCacheEntity
import com.scheduleplan.data.local.entity.AiMessageEntity
import com.scheduleplan.data.local.entity.AiPendingWriteEntity
import com.scheduleplan.data.local.entity.GbHealthDailyEntity
import com.scheduleplan.data.local.entity.FocusEventEntity
import com.scheduleplan.data.local.entity.FocusSessionEntity
import com.scheduleplan.data.local.entity.PlanTagCrossRef
import com.scheduleplan.data.local.entity.PendingSyncEntity
import com.scheduleplan.data.local.entity.SyncMetadataEntity
import com.scheduleplan.data.local.entity.TagEntity

@Database(
    entities = [
        AiCacheEntity::class,
        AiMessageEntity::class,
        AiPendingWriteEntity::class,
        GbHealthDailyEntity::class,
        FocusSessionEntity::class,
        FocusEventEntity::class,
        PlanEntity::class,
        TagEntity::class,
        PlanTagCrossRef::class,
        SyncMetadataEntity::class,
        PendingSyncEntity::class
    ],
    version = 12,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun aiCacheDao(): AiCacheDao
    abstract fun aiMessageDao(): AiMessageDao
    abstract fun aiPendingWriteDao(): AiPendingWriteDao
    abstract fun gbHealthDailyDao(): GbHealthDailyDao
    abstract fun focusSessionDao(): FocusSessionDao
    abstract fun planDao(): PlanDao
    abstract fun tagDao(): TagDao
    abstract fun syncMetadataDao(): SyncMetadataDao
    abstract fun pendingSyncDao(): PendingSyncDao
}
