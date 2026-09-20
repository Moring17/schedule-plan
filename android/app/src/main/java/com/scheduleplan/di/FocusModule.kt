package com.scheduleplan.di

import com.scheduleplan.data.repository.RoomFocusSessionController
import com.scheduleplan.data.sync.PlanSyncScheduler
import com.scheduleplan.data.sync.SyncScheduler
import com.scheduleplan.domain.focus.FocusClock
import com.scheduleplan.domain.focus.FocusSessionController
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class FocusModule {
    @Binds
    @Singleton
    abstract fun bindFocusSessionController(
        implementation: RoomFocusSessionController
    ): FocusSessionController

    @Binds
    @Singleton
    abstract fun bindPlanSyncScheduler(
        implementation: SyncScheduler
    ): PlanSyncScheduler

    companion object {
        @Provides
        @Singleton
        fun provideFocusClock(): FocusClock = FocusClock(System::currentTimeMillis)
    }
}
