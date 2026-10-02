package com.scheduleplan.data.sync

import android.content.Context
import androidx.work.*
import com.scheduleplan.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FocusSyncScheduler @Inject constructor(@ApplicationContext private val context: Context) {
    private val enabled get() = BuildConfig.BACKEND_ENABLED && BuildConfig.FOCUS_SYNC_ENABLED
    private fun constraints() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    fun start() {
        if (!enabled) return
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<FocusSyncWorker>(30, TimeUnit.MINUTES).setConstraints(constraints()).build())
        requestOnce()
    }
    fun requestOnce(authenticationRecovered: Boolean = false) {
        if (!enabled) return
        val request = OneTimeWorkRequestBuilder<FocusSyncWorker>().setConstraints(constraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setInputData(workDataOf(AUTH_RECOVERED to authenticationRecovered)).build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            if (authenticationRecovered) AUTH else ONCE, ExistingWorkPolicy.KEEP, request)
    }
    companion object {
        const val PERIODIC = "schedule_plan_focus_sync_periodic"
        const val ONCE = "schedule_plan_focus_sync_once"
        const val AUTH = "schedule_plan_focus_sync_auth"
        const val AUTH_RECOVERED = "focus_auth_recovered"
    }
}
