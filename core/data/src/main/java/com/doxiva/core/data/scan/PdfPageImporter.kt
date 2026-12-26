package com.doxiva.core.data.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.common.DefaultDispatcherProvider
import com.doxiva.core.common.DispatcherProvider
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Renders pages from an imported PDF URI into bounded local JPEG files inside [outputDir].
 */
interface PdfPageImporter {
    suspend fun importPdfPages(
        pdfUri: Uri,
        outputDir: File,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): AppResult<List<File>>
}

class AndroidPdfPageImporter(
    private val context: Context,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider(),
    private val maxDimensionPx: Int = 1600
) : PdfPageImporter {

    override suspend fun importPdfPages(
        pdfUri: Uri,
        outputDir: File,
        onProgress: (current: Int, total: Int) -> Unit
    ): AppResult<List<File>> =
        withContext(dispatchers.io) {
            outputDir.mkdirs()
            var tempPdf: File? = null
            try {
                // Fast path: open a seekable ParcelFileDescriptor directly without copying the whole PDF.
                val directPfd = runCatching {
                    context.contentResolver.openFileDescriptor(pdfUri, "r")
                }.getOrNull()

                val pfd: ParcelFileDescriptor = if (directPfd != null) {
                    directPfd
                } else {
                    val copied = File.createTempFile("doxiva_import_", ".pdf", outputDir)
                    tempPdf = copied
                    val inputStream = context.contentResolver.openInputStream(pdfUri)
                        ?: return@withContext AppResult.Error(AppError.NotFound("Unable to open selected PDF"))
                    val bytesCopied = inputStream.use { input ->
                        FileOutputStream(copied).use { out -> input.copyTo(out) }
                    }
                    if (bytesCopied <= 0L || copied.length() <= 0L) {
                        return@withContext AppResult.Error(AppError.Validation("Selected PDF is empty"))
                    }
                    ParcelFileDescriptor.open(copied, ParcelFileDescriptor.MODE_READ_ONLY)
                }

                // If direct PFD fails to open in PdfRenderer (e.g. non-seekable pipe), fall back to temp copy.
                val rendererResult = runCatching {
                    pfd.use { fd ->
                        renderPagesFromPfd(fd, outputDir, maxDimensionPx, onProgress)
                    }
                }
                if (rendererResult.isSuccess) {
                    rendererResult.getOrThrow()
                } else if (tempPdf == null) {
                    val copied = File.createTempFile("doxiva_import_", ".pdf", outputDir)
                    tempPdf = copied
                    val inputStream = context.contentResolver.openInputStream(pdfUri)
                        ?: return@withContext AppResult.Error(AppError.NotFound("Unable to open selected PDF"))
                    val bytesCopied = inputStream.use { input ->
                        FileOutputStream(copied).use { out -> input.copyTo(out) }
                    }
                    if (bytesCopied <= 0L || copied.length() <= 0L) {
                        return@withContext AppResult.Error(AppError.Validation("Selected PDF is empty"))
                    }
                    ParcelFileDescriptor.open(copied, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                        renderPagesFromPfd(fd, outputDir, maxDimensionPx, onProgress)
                    }
                } else {
                    throw rendererResult.exceptionOrNull()!!
                }
            } catch (_: SecurityException) {
                AppResult.Error(AppError.Validation("Password-protected PDFs cannot be imported directly"))
            } catch (t: Throwable) {
                AppResult.Error(AppError.Storage("Unable to read PDF (file may be corrupted)", t))
            } finally {
                tempPdf?.delete()
            }
        }

    private fun renderPagesFromPfd(
        pfd: ParcelFileDescriptor,
        outputDir: File,
        maxDimPx: Int,
        onProgress: (current: Int, total: Int) -> Unit
    ): AppResult<List<File>> {
        PdfRenderer(pfd).use { renderer ->
            val total = renderer.pageCount
            if (total <= 0) {
                return AppResult.Error(AppError.Validation("PDF contains no pages"))
            }
            val outputFiles = ArrayList<File>(total)
            for (index in 0 until total) {
                onProgress(index + 1, total)
                renderer.openPage(index).use { page ->
                    val (targetW, targetH) = computeBoundedDimensions(
                        page.width,
                        page.height,
                        maxDimPx
                    )
                    val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val pageFile = File(outputDir, "pdf_${UUID.randomUUID()}_p$index.jpg")
                        FileOutputStream(pageFile).use { out ->
                            bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
                        }
                        outputFiles.add(pageFile)
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
            return AppResult.Success(outputFiles)
        }
    }
}

internal fun computeBoundedDimensions(width: Int, height: Int, maxDimPx: Int): Pair<Int, Int> {
    val safeW = width.coerceAtLeast(1)
    val safeH = height.coerceAtLeast(1)
    val largest = maxOf(safeW, safeH)
    // Default PDF pages are 72dpi points; scale up moderately for crisp reading up to maxDimPx.
    val desiredScale = (maxDimPx.toFloat() / largest.toFloat()).coerceAtMost(2.5f)
    val targetW = (safeW * desiredScale).toInt().coerceAtLeast(1)
    val targetH = (safeH * desiredScale).toInt().coerceAtLeast(1)
    return targetW to targetH
}
