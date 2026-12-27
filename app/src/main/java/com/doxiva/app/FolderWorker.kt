package com.doxiva.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.*
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

class FolderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as DoxivaApplication
        val dao = app.container.database.folderSyncDao()
        val active = dao.active() ?: return Result.success()
        if (active.status == "Paused") return Result.success()
        if (!app.container.folderSync.sync(inputData.getBoolean("verify", false))) {
            return if (runAttemptCount < 4) Result.retry() else Result.failure()
        }
        if (dao.active()?.tree != active.tree) return Result.success()
        val reviews = dao.reviews(active.tree).first().filterNot { it.ignored }
        val manager = app.getSystemService(NotificationManager::class.java)
        if (reviews.isEmpty()) {
            manager.cancel(984)
            app.getSharedPreferences("folder_alert", Context.MODE_PRIVATE).edit().remove("signature").apply()
        }
        else if (manager.areNotificationsEnabled()) {
            val signature = reviews.map { it.uri to it.checksum }.hashCode()
            val prefs = app.getSharedPreferences("folder_alert", Context.MODE_PRIVATE)
            if (signature != prefs.getInt("signature", 0)) {
                manager.createNotificationChannel(NotificationChannel("folder_sync", "Folder sync", NotificationManager.IMPORTANCE_DEFAULT))
                val intent = Intent(app, MainActivity::class.java).setAction(REVIEW)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                val pending = PendingIntent.getActivity(app, 984, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                val notification = Notification.Builder(app, "folder_sync")
                    .setSmallIcon(android.R.drawable.stat_notify_sync)
                    .setContentTitle("Folder changes detected")
                    .setContentText("${reviews.size} items to review in Doxiva")
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setAutoCancel(true).setContentIntent(pending)
                    .addAction(Notification.Action.Builder(null, "Review files", pending).build()).build()
                try {
                    manager.notify(984, notification)
                    prefs.edit().putInt("signature", signature).apply()
                } catch (_: SecurityException) { /* The in-app queue remains available. */ }
            }
        }
        return Result.success()
    }

    companion object {
        const val REVIEW = "com.doxiva.app.REVIEW_FOLDER"
        fun schedule(context: Context, enabled: Boolean) {
            val work = WorkManager.getInstance(context)
            if (!enabled) {
                work.cancelUniqueWork("folder-periodic")
                work.cancelUniqueWork("folder-changes")
                context.getSystemService(NotificationManager::class.java).cancel(984)
                return
            }
            work.enqueueUniquePeriodicWork("folder-periodic", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<FolderWorker>(6, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build())
        }

        fun enqueue(context: Context, verify: Boolean = false) {
            WorkManager.getInstance(context).enqueueUniqueWork("folder-changes", ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<FolderWorker>()
                    .setInputData(workDataOf("verify" to verify))
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build())
        }
    }
}
