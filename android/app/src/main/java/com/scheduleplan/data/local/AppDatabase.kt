package com.scheduleplan.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.scheduleplan.data.local.dao.PlanDao
import com.scheduleplan.data.local.dao.TagDao
import com.scheduleplan.data.local.entity.PlanEntity
import com.scheduleplan.data.local.entity.PlanTagCrossRef
import com.scheduleplan.data.local.entity.TagEntity

@Database(
    entities = [
        PlanEntity::class,
        TagEntity::class,
        PlanTagCrossRef::class
    ],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun planDao(): PlanDao
    abstract fun tagDao(): TagDao
}
