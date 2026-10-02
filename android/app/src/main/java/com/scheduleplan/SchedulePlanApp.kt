package com.scheduleplan

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.scheduleplan.data.notification.NotificationHelper
import com.scheduleplan.data.sync.SyncScheduler
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class SchedulePlanApp : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var syncScheduler: SyncScheduler

    @Inject
    lateinit var focusSyncScheduler: com.scheduleplan.data.sync.FocusSyncScheduler

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        syncScheduler.schedulePeriodicSync()
        focusSyncScheduler.start()
        syncScheduler.schedulePeriodicReminder()
        syncScheduler.runReminderOnce()
        syncScheduler.scheduleDailyPlanReminder()
        NotificationHelper.ensureChannel(this)
    }
}
