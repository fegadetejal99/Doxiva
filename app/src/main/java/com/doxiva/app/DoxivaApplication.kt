package com.doxiva.app

import android.app.Application
import kotlinx.coroutines.flow.*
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
            cacheDir.listFiles()?.filter { file ->
                file.lastModified() < cutoff && listOf("restore_", "restore-", "folder-preview-", "folder-import-").any { file.name.startsWith(it) }
            }?.forEach { it.deleteRecursively() }
            java.io.File(cacheDir, "pdf_exports").listFiles()?.filter { it.lastModified() < cutoff }
                ?.forEach { it.deleteRecursively() }
        }
        CoroutineScope(Dispatchers.IO).launch {
            val db = container.database
            db.folderSyncDao().observe().map { it?.tree }.distinctUntilChanged().collectLatest { tree ->
                FolderWorker.schedule(this@DoxivaApplication, tree != null)
                if (tree != null) {
                    db.invalidationTracker.createFlow("documents", "document_pages", "folders", emitInitialState = false)
                        .collectLatest {
                            kotlinx.coroutines.delay(3000)
                            FolderWorker.enqueue(this@DoxivaApplication)
                        }
                }
            }
        }
        container.logger.i("DoxivaApp", "Application initialized")
    }

    override fun provideSyncService(): SyncService = container.syncService
}
