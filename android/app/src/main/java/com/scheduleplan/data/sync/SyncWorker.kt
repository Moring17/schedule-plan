package com.scheduleplan.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.scheduleplan.data.repository.PlanRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val planRepository: PlanRepository
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val result = planRepository.syncFromServer()
        return if (result.success) {
            Result.success()
        } else {
            Result.retry()
        }
    }
}
