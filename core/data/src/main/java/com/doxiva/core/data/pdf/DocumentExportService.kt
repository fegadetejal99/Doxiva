package com.doxiva.core.data.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.common.DefaultDispatcherProvider
import com.doxiva.core.common.DispatcherProvider
import com.doxiva.core.data.repository.DocumentPageRepository
import com.doxiva.core.data.service.PdfService
import com.doxiva.core.model.DocumentPdfExportPreset
import com.doxiva.core.model.ExportRequest
import com.doxiva.core.model.ExportScope
import com.doxiva.core.model.PdfCreationOptions
import com.doxiva.core.model.PdfPageSize
import com.doxiva.core.model.PdfQualityPreset
import com.doxiva.core.model.SinglePageExportFormat
import com.doxiva.core.storage.StorageAdapter
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

data class ExportPayload(
    val bytes: ByteArray,
    val fileName: String,
    val mimeType: String
)

/**
 * Exports a single page (JPG/PNG/PDF) or whole document (Normal/Compressed PDF)
 * through existing [StorageAdapter] and [PdfService] abstractions.
 */
class DocumentExportService(
    private val pageRepository: DocumentPageRepository,
    private val storageAdapter: StorageAdapter,
    private val pdfService: PdfService,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider()
) {
    suspend fun export(request: ExportRequest): AppResult<ExportPayload> = withContext(dispatchers.io) {
        val pagesRes = pageRepository.getByDocument(request.documentId)
        val pages = when (pagesRes) {
            is AppResult.Success -> pagesRes.data.sortedBy { it.pageOrder }
            is AppResult.Error -> return@withContext pagesRes
        }
        if (pages.isEmpty()) {
            return@withContext AppResult.Error(AppError.NotFound("Document has no pages to export"))
        }

        return@withContext when (request.scope) {
            ExportScope.SINGLE_PAGE -> {
                val page = pages.getOrNull(request.pageIndex)
                val ref = page?.processedImagePath ?: page?.originalImagePath
                    ?: return@withContext AppResult.Error(AppError.NotFound("Selected page is missing"))
                exportSinglePage(request, listOf(ref))
            }
            ExportScope.WHOLE_DOCUMENT -> exportWholeDocument(request, pages.map {
                it.processedImagePath ?: it.originalImagePath
                    ?: return@withContext AppResult.Error(AppError.NotFound("Missing page image"))
            })
        }
    }

    /** Render in the chosen order without creating a document or changing the originals. */
    suspend fun exportCombined(request: ExportRequest, ids: List<String>, range: String = ""): AppResult<ExportPayload> =
        withContext(dispatchers.io) {
            val refs = mutableListOf<String>()
            for (id in ids) {
                val pages = when (val result = pageRepository.getByDocument(id)) {
                    is AppResult.Error -> return@withContext result
                    is AppResult.Success -> result.data.sortedBy { it.pageOrder }
                }
                if (pages.isEmpty()) return@withContext AppResult.Error(AppError.NotFound("Document has no pages"))
                for (page in pages) {
                    refs += page.processedImagePath ?: page.originalImagePath
                        ?: return@withContext AppResult.Error(AppError.NotFound("Missing page image"))
                }
            }
            val indexes = parsePageRange(range, refs.size)
                ?: return@withContext AppResult.Error(AppError.Validation("Check the page range"))
            exportWholeDocument(request.copy(scope = ExportScope.WHOLE_DOCUMENT), indexes.map { refs[it] })
        }

    private suspend fun exportSinglePage(
        request: ExportRequest,
        refs: List<String>
    ): AppResult<ExportPayload> {
        val safeIndex = request.pageIndex.coerceIn(0, (refs.size - 1).coerceAtLeast(0))
        val ref = refs.getOrNull(safeIndex)
            ?: return AppResult.Error(AppError.NotFound("Selected page is missing"))
        val readRes = storageAdapter.read(ref)
        val rawBytes = when (readRes) {
            is AppResult.Success -> readRes.data
            is AppResult.Error -> return readRes
        }
        val watermark = request.watermarkText?.trim()?.takeIf { it.isNotEmpty() }
        val pageBytes = if (watermark != null) {
            applyDiagonalWatermark(rawBytes, watermark)
                ?: return AppResult.Error(AppError.Storage("Cannot apply the requested watermark"))
        } else {
            rawBytes
        }

        val outBytes: ByteArray = when (request.singlePageFormat) {
            SinglePageExportFormat.JPG -> transcodeImage(pageBytes, Bitmap.CompressFormat.JPEG, 88)
                ?: return AppResult.Error(AppError.Storage("Failed to encode JPG image"))
            SinglePageExportFormat.PNG -> transcodeImage(pageBytes, Bitmap.CompressFormat.PNG, 100)
                ?: return AppResult.Error(AppError.Storage("Failed to encode PNG image"))
            SinglePageExportFormat.PDF -> {
                val pdfRes = pdfService.createPdfFromImages(
                    imageByteList = listOf(pageBytes),
                    options = PdfCreationOptions(pageSize = PdfPageSize.A4, quality = PdfQualityPreset.HIGH)
                )
                when (pdfRes) {
                    is AppResult.Success -> pdfRes.data
                    is AppResult.Error -> return pdfRes
                }
            }
        }
        return AppResult.Success(ExportPayload(outBytes, request.fileName, request.mimeType))
    }

    private suspend fun exportWholeDocument(
        request: ExportRequest,
        refs: List<String>
    ): AppResult<ExportPayload> {
        val imageBytesList = mutableListOf<ByteArray>()
        val isCompressed = request.pdfPreset == DocumentPdfExportPreset.COMPRESSED
        val level = request.compressionPercent.coerceIn(10, 90)
        // Map compression % inversely to JPEG quality & max dimension
        val targetQuality = (92 - (level * 0.72f)).toInt().coerceIn(22, 86)
        val targetMaxDim = (2200 - (level * 13)).coerceIn(960, 2100)

        val watermark = request.watermarkText?.trim()?.takeIf { it.isNotEmpty() }
        for ((idx, ref) in refs.withIndex()) {
            when (val readRes = storageAdapter.read(ref)) {
                is AppResult.Success -> {
                    val watermarked = if (watermark != null) {
                        applyDiagonalWatermark(readRes.data, watermark)
                            ?: return AppResult.Error(AppError.Storage("Cannot watermark page ${idx + 1}"))
                    } else {
                        readRes.data
                    }
                    val pageBytes = if (isCompressed) {
                        compressImageForPdf(watermarked, targetQuality, targetMaxDim) ?: watermarked
                    } else {
                        watermarked
                    }
                    imageBytesList.add(pageBytes)
                }
                is AppResult.Error -> return AppResult.Error(
                    AppError.NotFound("Page ${idx + 1} file is missing or unreadable")
                )
            }
        }
        if (imageBytesList.isEmpty()) {
            return AppResult.Error(AppError.NotFound("No readable page files found"))
        }
        val pdfRes = pdfService.createPdfFromImages(
            imageByteList = imageBytesList,
            options = PdfCreationOptions(
                pageSize = PdfPageSize.A4,
                quality = request.pdfPreset.qualityPreset
            )
        )
        return when (pdfRes) {
            is AppResult.Success -> AppResult.Success(ExportPayload(pdfRes.data, request.fileName, request.mimeType))
            is AppResult.Error -> pdfRes
        }
    }

    private fun compressImageForPdf(
        input: ByteArray,
        quality: Int,
        maxDim: Int
    ): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(input, 0, input.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDim * 2) {
            sample *= 2
        }
        val decoded = BitmapFactory.decodeByteArray(
            input,
            0,
            input.size,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return null
        val largest = maxOf(decoded.width, decoded.height)
        val scaled = if (largest > maxDim) {
            val scale = maxDim.toFloat() / largest.toFloat()
            val w = (decoded.width * scale).toInt().coerceAtLeast(1)
            val h = (decoded.height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(decoded, w, h, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }
        return try {
            ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                out.toByteArray()
            }
        } finally {
            scaled.recycle()
        }
    }

    private fun applyDiagonalWatermark(input: ByteArray, text: String): ByteArray? {
        val decoded = BitmapFactory.decodeByteArray(input, 0, input.size) ?: return null
        val mutable = decoded.copy(Bitmap.Config.ARGB_8888, true)
        if (mutable !== decoded) decoded.recycle()
        return try {
            val canvas = Canvas(mutable)
            val w = mutable.width.toFloat()
            val h = mutable.height.toFloat()
            val textSizePx = (minOf(w, h) * 0.055f).coerceIn(22f, 96f)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(58, 45, 55, 72)
                textSize = textSizePx
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val label = text.trim()
            val stepX = (paint.measureText(label) * 1.45f).coerceAtLeast(w * 0.45f)
            val stepY = (textSizePx * 4.8f).coerceAtLeast(h * 0.22f)

            canvas.save()
            canvas.rotate(-32f, w / 2f, h / 2f)
            var y = -h * 0.5f
            var row = 0
            while (y < h * 1.6f) {
                var x = if (row % 2 == 0) -w * 0.5f else -w * 0.5f + stepX * 0.5f
                while (x < w * 1.6f) {
                    canvas.drawText(label, x, y, paint)
                    x += stepX
                }
                y += stepY
                row++
            }
            canvas.restore()

            ByteArrayOutputStream().use { out ->
                if (mutable.compress(Bitmap.CompressFormat.JPEG, 94, out)) out.toByteArray() else null
            }
        } finally {
            mutable.recycle()
        }
    }

    private fun transcodeImage(
        input: ByteArray,
        format: Bitmap.CompressFormat,
        quality: Int
    ): ByteArray? {
        val bmp = BitmapFactory.decodeByteArray(input, 0, input.size) ?: return null
        return try {
            ByteArrayOutputStream().use { out ->
                bmp.compress(format, quality, out)
                out.toByteArray()
            }
        } finally {
            bmp.recycle()
        }
    }
}

/** Accept one-based page numbers and inclusive ranges. Preserve the first occurrence of each page. */
fun parsePageRange(input: String, count: Int): List<Int>? {
    if (count < 1) return null
    if (input.isBlank()) return (0 until count).toList()
    val indexes = linkedSetOf<Int>()
    for (group in input.replace('–', '-').split(',')) {
        val terms = group.split('-')
        if (terms.size !in 1..2) return null
        val first = terms.first().trim().toIntOrNull() ?: return null
        val last = terms.last().trim().toIntOrNull() ?: return null
        if (first !in 1..count || last !in first..count) return null
        for (page in first..last) indexes.add(page - 1)
    }
    return indexes.toList()
}
