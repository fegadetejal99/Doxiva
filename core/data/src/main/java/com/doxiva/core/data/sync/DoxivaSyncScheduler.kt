package com.doxiva.core.data.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.service.SyncService
import java.util.concurrent.TimeUnit

/**
 * Optional background sync worker, disabled by default and constrained to
 * connected network + non-low battery.
 */
class DoxivaSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val provider = applicationContext as? SyncServiceProvider ?: return Result.success()
        val syncService = provider.provideSyncService()
        return when (syncService.syncNow()) {
            is AppResult.Success -> Result.success()
            is AppResult.Error -> Result.retry()
        }
    }

    interface SyncServiceProvider {
        fun provideSyncService(): SyncService
    }
}

object DoxivaSyncScheduler {
    private const val UNIQUE_WORK_NAME = "doxiva_optional_periodic_sync"

    fun setAutoSyncEnabled(context: Context, enabled: Boolean) {
        val workManager = WorkManager.getInstance(context.applicationContext)
        if (!enabled) {
            workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
            return
        }

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()

        val request = PeriodicWorkRequestBuilder<DoxivaSyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()

        workManager.enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }
}
