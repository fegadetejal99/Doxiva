package com.doxiva.app

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.doxiva.core.data.service.SyncService
import com.doxiva.core.data.sync.DoxivaSyncWorker

class DoxivaApplication : Application(), DoxivaSyncWorker.SyncServiceProvider {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // Give receiving apps time to read their URI, then retire old temporary exports.
        CoroutineScope(Dispatchers.IO).launch {
            val cutoff = System.currentTimeMillis() - java.util.concurrent.TimeUnit.DAYS.toMillis(1)
            java.io.File(cacheDir, "pdf_exports").listFiles()?.filter { it.lastModified() < cutoff }
                ?.forEach { it.deleteRecursively() }
        }
        container.logger.i("DoxivaApp", "Application initialized")
    }

    override fun provideSyncService(): SyncService = container.syncService
}
