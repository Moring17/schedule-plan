package com.scheduleplan.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.scheduleplan.data.notification.NotificationHelper
import com.scheduleplan.data.repository.PlanRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.time.LocalDateTime

/** 周期检查到点未完成的计划并发送催办通知。 */
@HiltWorker
class ReminderWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val planRepository: PlanRepository
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        NotificationHelper.ensureChannel(applicationContext)
        val now = LocalDateTime.now()
        val overdue = planRepository.getPlansNeedingReminder(now)
        overdue.forEach { plan ->
            NotificationHelper.notifyOverdue(applicationContext, plan, now)
        }
        return Result.success()
    }
}
