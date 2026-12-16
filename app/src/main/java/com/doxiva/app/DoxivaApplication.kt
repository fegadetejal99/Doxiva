package com.doxiva.app

import android.app.Application
import com.doxiva.core.data.service.SyncService
import com.doxiva.core.data.sync.DoxivaSyncWorker

class DoxivaApplication : Application(), DoxivaSyncWorker.SyncServiceProvider {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.logger.i("DoxivaApp", "Application initialized")
    }

    override fun provideSyncService(): SyncService = container.syncService
}
