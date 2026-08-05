package com.scheduleplan.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.scheduleplan.data.notification.NotificationHelper
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/** 每晚 23:00 提醒设定明日计划；执行后自动重排下一天。 */
@HiltWorker
class DailyPlanReminderWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val syncScheduler: SyncScheduler
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        NotificationHelper.ensureChannel(applicationContext)
        NotificationHelper.notifyDailyPlan(applicationContext)
        // 重排下一天 23:00
        syncScheduler.scheduleDailyPlanReminder()
        return Result.success()
    }
}
