package com.doxiva.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.scan.CapturedPageDraft
import com.doxiva.core.model.Document
import com.doxiva.core.model.ExportFileNaming
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object IncomingShareHelper {

    fun extractSharedUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = getStreamUri(intent)
                if (uri != null) listOf(uri) else emptyList()
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                getStreamUriList(intent)
            }
            else -> emptyList()
        }
    }

    private fun getStreamUri(intent: Intent): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
        }
    }

    private fun getStreamUriList(intent: Intent): List<Uri> {
        val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
        }
        return list?.filterNotNull().orEmpty()
    }

    fun resolveDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else null
                }
        }.getOrNull()
            ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    suspend fun importUrisAsDocument(
        context: Context,
        container: AppContainer,
        uris: List<Uri>,
        folderId: String? = null,
        defaultTitlePrefix: String = "Imported",
        titleOverride: String? = null
    ): AppResult<Document> = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) {
            return@withContext AppResult.Error(AppError.Validation("No files selected"))
        }

        val cacheDir = File(context.cacheDir, "shared_import_${System.currentTimeMillis()}").apply { mkdirs() }
        val sessionManager = container.createScanSessionManager()
        val drafts = mutableListOf<CapturedPageDraft>()
        val errors = mutableListOf<String>()
        var suggestedTitle: String? = null

        try {
            for (uri in uris) {
                val displayName = resolveDisplayName(context, uri)
                val mime = context.contentResolver.getType(uri)
                if (suggestedTitle == null && !displayName.isNullOrBlank()) {
                    val cleaned = displayName.substringBeforeLast('.').replace('_', ' ').trim()
                    if (cleaned.isNotBlank()) suggestedTitle = cleaned
                }

                if (ExportFileNaming.isPdfMimeType(mime, displayName ?: uri.lastPathSegment)) {
                    when (val pdfRes = container.pdfPageImporter.importPdfPages(uri, cacheDir)) {
                        is AppResult.Success -> {
                            pdfRes.data.forEach { pageFile ->
                                drafts.add(
                                    CapturedPageDraft(
                                        sourceUri = Uri.fromFile(pageFile).toString(),
                                        extension = "jpg",
                                        processingSettings = if (titleOverride == null) com.doxiva.core.model.ImageProcessingSettings()
                                            else com.doxiva.core.model.ImageProcessingSettings.original()
                                    )
                                )
                            }
                        }
                        is AppResult.Error -> errors.add(pdfRes.error.message)
                    }
                } else {
                    drafts.add(CapturedPageDraft(sourceUri = uri.toString()))
                }
            }

            if (drafts.isEmpty() || errors.isNotEmpty()) {
                return@withContext AppResult.Error(
                    AppError.Validation(errors.firstOrNull() ?: "Unable to import selected files")
                )
            }

            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            val title = titleOverride ?: suggestedTitle ?: "$defaultTitlePrefix $stamp"
            sessionManager.setTitle(title)
            sessionManager.addPages(drafts)
            sessionManager.saveSession(defaultTitle = title, folderId = folderId)
        } finally {
            cacheDir.deleteRecursively()
        }
    }
}
