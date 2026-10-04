package com.scheduleplan.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.scheduleplan.data.local.dao.AiCacheDao
import com.scheduleplan.data.local.dao.AiMessageDao
import com.scheduleplan.data.local.dao.AiPendingWriteDao
import com.scheduleplan.data.local.dao.GbHealthDailyDao
import com.scheduleplan.data.local.dao.FocusSessionDao
import com.scheduleplan.data.local.dao.FocusPhysiologyDao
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
import com.scheduleplan.data.local.entity.FocusSensorSampleEntity
import com.scheduleplan.data.local.entity.FocusSensorGapEntity
import com.scheduleplan.data.local.entity.FocusHrvWindowEntity
import com.scheduleplan.data.local.entity.PlanTagCrossRef
import com.scheduleplan.data.local.entity.PendingSyncEntity
import com.scheduleplan.data.local.entity.SyncMetadataEntity
import com.scheduleplan.data.local.entity.TagEntity

@Database(
    entities = [
        com.scheduleplan.data.local.entity.FocusAdviceEntity::class,
        com.scheduleplan.data.local.entity.FocusAdviceActionEntity::class,
        com.scheduleplan.data.local.entity.FocusAdviceApplicationEntity::class,
        com.scheduleplan.data.local.entity.FocusPlanOutcomeEntity::class,
        com.scheduleplan.data.local.entity.FocusCaptureFinalizationEntity::class,
        com.scheduleplan.data.local.entity.FocusSessionSyncStateEntity::class,
        com.scheduleplan.data.local.entity.FocusSyncChunkEntity::class,
        AiCacheEntity::class,
        AiMessageEntity::class,
        AiPendingWriteEntity::class,
        GbHealthDailyEntity::class,
        FocusSessionEntity::class,
        FocusEventEntity::class,
        FocusSensorSampleEntity::class,
        FocusSensorGapEntity::class,
        FocusHrvWindowEntity::class,
        PlanEntity::class,
        TagEntity::class,
        PlanTagCrossRef::class,
        SyncMetadataEntity::class,
        PendingSyncEntity::class
    ],
    version = 17,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun focusAdviceDao(): com.scheduleplan.data.local.dao.FocusAdviceDao
    abstract fun focusPlanOutcomeDao(): com.scheduleplan.data.local.dao.FocusPlanOutcomeDao
    abstract fun focusSyncDao(): com.scheduleplan.data.local.dao.FocusSyncDao
    abstract fun aiCacheDao(): AiCacheDao
    abstract fun aiMessageDao(): AiMessageDao
    abstract fun aiPendingWriteDao(): AiPendingWriteDao
    abstract fun gbHealthDailyDao(): GbHealthDailyDao
    abstract fun focusSessionDao(): FocusSessionDao
    abstract fun focusPhysiologyDao(): FocusPhysiologyDao
    abstract fun planDao(): PlanDao
    abstract fun tagDao(): TagDao
    abstract fun syncMetadataDao(): SyncMetadataDao
    abstract fun pendingSyncDao(): PendingSyncDao
}
