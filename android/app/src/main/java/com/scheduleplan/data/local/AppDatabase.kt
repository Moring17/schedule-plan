package com.scheduleplan.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.scheduleplan.data.local.dao.PlanDao
import com.scheduleplan.data.local.dao.PendingSyncDao
import com.scheduleplan.data.local.dao.SyncMetadataDao
import com.scheduleplan.data.local.dao.TagDao
import com.scheduleplan.data.local.entity.PlanEntity
import com.scheduleplan.data.local.entity.PlanTagCrossRef
import com.scheduleplan.data.local.entity.PendingSyncEntity
import com.scheduleplan.data.local.entity.SyncMetadataEntity
import com.scheduleplan.data.local.entity.TagEntity

@Database(
    entities = [
        PlanEntity::class,
        TagEntity::class,
        PlanTagCrossRef::class,
        SyncMetadataEntity::class,
        PendingSyncEntity::class
    ],
    version = 6,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun planDao(): PlanDao
    abstract fun tagDao(): TagDao
    abstract fun syncMetadataDao(): SyncMetadataDao
    abstract fun pendingSyncDao(): PendingSyncDao
}
