package com.doxiva.core.data.scan

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.webkit.MimeTypeMap
import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.common.DefaultDispatcherProvider
import com.doxiva.core.common.DispatcherProvider
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Android [ImageSourceReader] supporting `content://` gallery URIs and `file://` / local cache paths.
 */
class AndroidImageSourceReader(
    private val context: Context,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider()
) : ImageSourceReader {

    override suspend fun readOriginalBytes(sourceUri: String): AppResult<ImagePayload> =
        withContext(dispatchers.io) {
            runCatching {
                val uri = Uri.parse(sourceUri)
                val bytes = if (uri.scheme == "file" || uri.scheme == null) {
                    val file = File(uri.path ?: sourceUri)
                    if (!file.exists()) {
                        return@withContext AppResult.Error(AppError.NotFound("Captured image not found"))
                    }
                    file.readBytes()
                } else {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: return@withContext AppResult.Error(
                            AppError.Storage("Unable to open selected image")
                        )
                }

                if (bytes.isEmpty()) {
                    return@withContext AppResult.Error(AppError.Validation("Selected image is empty"))
                }

                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                val width = bounds.outWidth.takeIf { it > 0 }
                val height = bounds.outHeight.takeIf { it > 0 }

                val mimeType = if (uri.scheme == "content") {
                    context.contentResolver.getType(uri)
                } else {
                    null
                }
                val ext = MimeTypeMap.getSingleton()
                    .getExtensionFromMimeType(mimeType)
                    ?.lowercase()
                    ?: sourceUri.substringAfterLast('.', "jpg").lowercase().take(5).ifBlank { "jpg" }

                ImagePayload(
                    bytes = bytes,
                    extension = ext,
                    widthPx = width,
                    heightPx = height
                )
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(AppError.Storage("Failed to read image", it)) }
            )
        }
}
