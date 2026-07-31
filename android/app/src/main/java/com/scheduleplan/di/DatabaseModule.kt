package com.scheduleplan.di

import android.content.Context
import androidx.room.Room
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
        ).build()

    @Provides
    fun providePlanDao(database: AppDatabase): PlanDao = database.planDao()

    @Provides
    fun provideTagDao(database: AppDatabase): TagDao = database.tagDao()
}
