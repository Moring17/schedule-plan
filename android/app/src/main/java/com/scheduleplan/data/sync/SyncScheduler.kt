package com.scheduleplan.data.sync

import android.content.Context
import com.scheduleplan.BuildConfig
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import java.time.Duration
import java.time.LocalDateTime
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SyncScheduler @Inject constructor(
    @ApplicationContext private val context: Context
) : PlanSyncScheduler {

    fun schedulePeriodicSync() {
        if (!BuildConfig.BACKEND_ENABLED) return
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<SyncWorker>(30, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            SYNC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    /** 周期催办：每 20 分钟检查已到结束时间且未完成的计划。 */
    fun schedulePeriodicReminder() {
        val request = PeriodicWorkRequestBuilder<ReminderWorker>(20, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            REMINDER_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    /** 启动即时催办：App 启动时检查一次到点未完成计划。 */
    fun runReminderOnce() {
        val request = OneTimeWorkRequestBuilder<ReminderWorker>()
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            REMINDER_ONCE_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    /** 每日 23:00 提醒设定明日计划：调度到下一个 23:00 的一次性任务。 */
    fun scheduleDailyPlanReminder() {
        val now = LocalDateTime.now()
        var target = now.toLocalDate().atTime(23, 0)
        if (!target.isAfter(now)) {
            target = target.plusDays(1)
        }
        val delayMs = Duration.between(now, target).toMillis()
        val request = OneTimeWorkRequestBuilder<DailyPlanReminderWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            DAILY_REMINDER_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    /** 离线改动补推：有积压时挂一个带网络约束的一次性同步，网络恢复立刻跑。 */
    override fun requestSyncOnce() {
        if (!BuildConfig.BACKEND_ENABLED) return
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            SYNC_ONCE_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    companion object {
        const val SYNC_WORK_NAME = "schedule_plan_periodic_sync"
        const val SYNC_ONCE_WORK_NAME = "schedule_plan_sync_once"
        const val REMINDER_WORK_NAME = "schedule_plan_periodic_reminder"
        const val REMINDER_ONCE_WORK_NAME = "schedule_plan_reminder_once"
        const val DAILY_REMINDER_WORK_NAME = "schedule_plan_daily_reminder"
    }
}
