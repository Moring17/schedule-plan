package com.scheduleplan.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.scheduleplan.BuildConfig
import com.scheduleplan.data.sync.focus.FocusSynchronizer
import com.scheduleplan.data.sync.focus.RoomFocusSyncStore
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException

@HiltWorker
class FocusSyncWorker @AssistedInject constructor(@Assisted context: Context,
    @Assisted parameters: WorkerParameters, private val synchronizer: FocusSynchronizer,
    private val store: RoomFocusSyncStore,
    private val outcomes: com.scheduleplan.data.sync.focus.RoomFocusPlanOutcomeStore,
    private val outcomeSynchronizer: com.scheduleplan.data.sync.focus.FocusPlanOutcomeSynchronizer,
    private val advice: com.scheduleplan.data.focus.FocusAdviceRepository) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (!BuildConfig.BACKEND_ENABLED || !BuildConfig.FOCUS_SYNC_ENABLED) return Result.success()
        return try {
            if (inputData.getBoolean(FocusSyncScheduler.AUTH_RECOVERED, false)) {
                store.wakeAuthentication(BuildConfig.API_BASE_URL)
                if (BuildConfig.FOCUS_PLAN_OUTCOME_ENABLED) outcomes.wakeAuthentication(BuildConfig.API_BASE_URL)
                if (BuildConfig.FOCUS_LONGITUDINAL_ENABLED) advice.wakeAuthentication()
            }
            synchronizer.syncDue()
            outcomeSynchronizer.syncDue()
            val adviceRetry = advice.syncApplications()
            if (adviceRetry || store.hasPending() || (BuildConfig.FOCUS_PLAN_OUTCOME_ENABLED && outcomes.hasPending())) Result.retry() else Result.success()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { Result.retry() }
    }
}
