package com.doxiva.core.data.reminder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.database.dao.DocumentReminderDao
import com.doxiva.core.database.entity.DocumentReminderEntity
import kotlinx.coroutines.flow.Flow
import java.util.UUID
import java.util.concurrent.TimeUnit

class DocumentReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val title = inputData.getString(KEY_DOC_TITLE) ?: "Document Reminder"
        val docId = inputData.getString(KEY_DOC_ID) ?: return Result.success()

        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Document Reminders",
                NotificationManager.IMPORTANCE_DEFAULT
            )
            manager.createNotificationChannel(channel)
        }

        val launchIntent = applicationContext.packageManager
            .getLaunchIntentForPackage(applicationContext.packageName)
        val contentIntent = launchIntent?.let {
            PendingIntent.getActivity(
                applicationContext,
                docId.hashCode(),
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Document Renewal / Expiry Reminder")
            .setContentText("Review \"$title\"")
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()

        runCatching { manager.notify(docId.hashCode(), notification) }
        return Result.success()
    }

    companion object {
        const val CHANNEL_ID = "doxiva_document_reminders"
        const val KEY_DOC_ID = "doc_id"
        const val KEY_DOC_TITLE = "doc_title"
    }
}

class DocumentReminderService(
    private val context: Context,
    private val reminderDao: DocumentReminderDao
) {
    fun observeReminder(documentId: String): Flow<DocumentReminderEntity?> =
        reminderDao.observeByDocument(documentId)

    suspend fun scheduleReminder(
        documentId: String,
        documentTitle: String,
        delayDays: Long
    ): AppResult<Long> {
        if (delayDays <= 0L) {
            return AppResult.Error(AppError.Validation("Reminder delay must be positive"))
        }
        return scheduleAt(documentId, documentTitle, System.currentTimeMillis() + TimeUnit.DAYS.toMillis(delayDays))
    }

    suspend fun scheduleAt(documentId: String, documentTitle: String, triggerAt: Long): AppResult<Long> {
        val now = System.currentTimeMillis()
        if (triggerAt <= now) return AppResult.Error(AppError.Validation("Choose a future date"))
        return runCatching {
            reminderDao.upsert(
                DocumentReminderEntity(
                    id = UUID.randomUUID().toString(),
                    documentId = documentId,
                    title = documentTitle,
                    triggerAt = triggerAt,
                    createdAt = now
                )
            )
            val data = Data.Builder()
                .putString(DocumentReminderWorker.KEY_DOC_ID, documentId)
                .putString(DocumentReminderWorker.KEY_DOC_TITLE, documentTitle)
                .build()
            val request = OneTimeWorkRequestBuilder<DocumentReminderWorker>()
                .setInitialDelay(triggerAt - now, TimeUnit.MILLISECONDS)
                .setInputData(data)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork("reminder_$documentId", ExistingWorkPolicy.REPLACE, request)
            triggerAt
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(AppError.Database("Failed to schedule reminder", it)) }
        )
    }

    suspend fun cancelReminder(documentId: String): AppResult<Unit> = runCatching {
        reminderDao.deleteByDocument(documentId)
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork("reminder_$documentId")
    }.fold(
        onSuccess = { AppResult.Success(Unit) },
        onFailure = { AppResult.Error(AppError.Database("Failed to cancel reminder", it)) }
    )
}
