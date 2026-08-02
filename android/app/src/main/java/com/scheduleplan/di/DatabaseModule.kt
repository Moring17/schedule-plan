package com.scheduleplan.di

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.local.dao.PlanDao
import com.scheduleplan.data.local.dao.TagDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(
            context,
            AppDatabase::class.java,
            "schedule_plan.db"
        )
            .addMigrations(MIGRATION_1_2)
            .build()

    @Provides
    fun providePlanDao(database: AppDatabase): PlanDao = database.planDao()

    @Provides
    fun provideTagDao(database: AppDatabase): TagDao = database.tagDao()

    private val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE plans ADD COLUMN server_id INTEGER")
            db.execSQL("ALTER TABLE tags ADD COLUMN server_id INTEGER")
        }
    }
}
