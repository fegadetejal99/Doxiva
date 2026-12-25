package com.doxiva.core.data.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.common.DefaultDispatcherProvider
import com.doxiva.core.common.DispatcherProvider
import com.doxiva.core.data.repository.DocumentPageRepository
import com.doxiva.core.data.service.PdfService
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
            ExportScope.SINGLE_PAGE -> exportSinglePage(request, pages.mapNotNull { it.processedImagePath ?: it.originalImagePath })
            ExportScope.WHOLE_DOCUMENT -> exportWholeDocument(request, pages.mapNotNull { it.processedImagePath ?: it.originalImagePath })
        }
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

        val outBytes: ByteArray = when (request.singlePageFormat) {
            SinglePageExportFormat.JPG -> transcodeImage(rawBytes, Bitmap.CompressFormat.JPEG, 88)
                ?: return AppResult.Error(AppError.Storage("Failed to encode JPG image"))
            SinglePageExportFormat.PNG -> transcodeImage(rawBytes, Bitmap.CompressFormat.PNG, 100)
                ?: return AppResult.Error(AppError.Storage("Failed to encode PNG image"))
            SinglePageExportFormat.PDF -> {
                val pdfRes = pdfService.createPdfFromImages(
                    imageByteList = listOf(rawBytes),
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
        for ((idx, ref) in refs.withIndex()) {
            when (val readRes = storageAdapter.read(ref)) {
                is AppResult.Success -> imageBytesList.add(readRes.data)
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
