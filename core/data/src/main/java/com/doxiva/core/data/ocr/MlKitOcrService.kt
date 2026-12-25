package com.doxiva.core.data.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.common.DefaultDispatcherProvider
import com.doxiva.core.common.DispatcherProvider
import com.doxiva.core.data.repository.DocumentMetadataRepository
import com.doxiva.core.data.repository.DocumentPageRepository
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.data.service.OcrService
import com.doxiva.core.model.DocumentMetadata
import com.doxiva.core.model.OcrStatus
import com.doxiva.core.storage.StorageAdapter
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Offline-capable [OcrService] backed by ML Kit on-device Text Recognition,
 * PDFBox text stripping, and [RuleBasedDocumentAnalyzer].
 */
class MlKitOcrService(
    private val context: Context,
    private val storageAdapter: StorageAdapter,
    private val documentRepository: DocumentRepository,
    private val pageRepository: DocumentPageRepository,
    private val metadataRepository: DocumentMetadataRepository,
    private val analyzer: RuleBasedDocumentAnalyzer = RuleBasedDocumentAnalyzer(),
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider()
) : OcrService {

    override val isAvailable: Boolean = true

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    override suspend fun extractText(documentId: String): AppResult<String> =
        withContext(dispatchers.io) {
            val pagesRes = pageRepository.getByDocument(documentId)
            if (pagesRes is AppResult.Error) return@withContext pagesRes
            val pages = (pagesRes as AppResult.Success).data
            if (pages.isEmpty()) {
                return@withContext AppResult.Error(AppError.Validation("Document has no pages for OCR"))
            }

            val builder = StringBuilder()
            for ((idx, page) in pages.withIndex()) {
                val ref = page.processedImagePath ?: page.originalImagePath ?: continue
                val bytesRes = storageAdapter.read(ref)
                if (bytesRes is AppResult.Success) {
                    val textRes = recognizeBitmapBytes(bytesRes.data)
                    if (textRes is AppResult.Success && textRes.data.isNotBlank()) {
                        if (builder.isNotEmpty()) builder.append("\n\n")
                        builder.append("--- Page ${idx + 1} ---\n")
                        builder.append(textRes.data.trim())
                    }
                }
            }
            AppResult.Success(builder.toString())
        }

    override suspend fun extractTextFromPdf(pdfBytes: ByteArray): AppResult<String> =
        withContext(dispatchers.io) {
            if (pdfBytes.isEmpty()) {
                return@withContext AppResult.Error(AppError.Validation("Empty PDF data"))
            }
            runCatching {
                PDFBoxResourceLoader.init(context.applicationContext)
                val strippedPages = mutableListOf<String>()
                PDDocument.load(ByteArrayInputStream(pdfBytes)).use { doc ->
                    val stripper = PDFTextStripper()
                    for (pageNum in 1..doc.numberOfPages) {
                        stripper.startPage = pageNum
                        stripper.endPage = pageNum
                        strippedPages.add(stripper.getText(doc).trim())
                    }
                }

                // Fallback to on-device OCR for scanned PDF pages with little/no embedded text
                val tempFile = File.createTempFile("doxiva_ocr_pdf_", ".pdf", context.cacheDir)
                try {
                    tempFile.writeBytes(pdfBytes)
                    ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            val result = StringBuilder()
                            for (i in 0 until renderer.pageCount) {
                                val embedded = strippedPages.getOrNull(i).orEmpty()
                                val pageText = if (embedded.length >= 20) {
                                    embedded
                                } else {
                                    renderer.openPage(i).use { page ->
                                        val bmp = Bitmap.createBitmap(
                                            page.width * 2,
                                            page.height * 2,
                                            Bitmap.Config.ARGB_8888
                                        )
                                        bmp.eraseColor(android.graphics.Color.WHITE)
                                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        try {
                                            recognizeBitmap(bmp).getOrDefault("")
                                        } finally {
                                            bmp.recycle()
                                        }
                                    }
                                }
                                if (pageText.isNotBlank()) {
                                    if (result.isNotEmpty()) result.append("\n\n")
                                    result.append("--- Page ${i + 1} ---\n").append(pageText.trim())
                                }
                            }
                            result.toString()
                        }
                    }
                } finally {
                    tempFile.delete()
                }
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(AppError.Storage("Failed to extract text from PDF", it)) }
            )
        }

    override suspend fun analyzeAndSaveMetadata(documentId: String): AppResult<DocumentMetadata> {
        val docRes = documentRepository.getById(documentId)
        if (docRes is AppResult.Error) return docRes
        val doc = (docRes as AppResult.Success).data

        documentRepository.save(doc.copy(ocrStatus = OcrStatus.PROCESSING))

        val ocrRes = extractText(documentId)
        if (ocrRes is AppResult.Error) {
            documentRepository.save(doc.copy(ocrStatus = OcrStatus.FAILED))
            return ocrRes
        }

        val ocrText = (ocrRes as AppResult.Success).data
        val extracted = analyzer.extractMetadata(documentId, ocrText)
        val savedMetaRes = metadataRepository.saveAutoExtractedMetadata(extracted)

        return when (savedMetaRes) {
            is AppResult.Success -> {
                val merged = savedMetaRes.data
                documentRepository.save(
                    doc.copy(
                        ocrStatus = OcrStatus.COMPLETED,
                        category = merged.category ?: doc.category,
                        tags = if (doc.tags.isEmpty()) merged.tags else doc.tags,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                AppResult.Success(merged)
            }
            is AppResult.Error -> {
                documentRepository.save(doc.copy(ocrStatus = OcrStatus.FAILED))
                savedMetaRes
            }
        }
    }

    private suspend fun recognizeBitmapBytes(bytes: ByteArray): AppResult<String> {
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            ?: return AppResult.Error(AppError.Validation("Failed to decode page image"))
        return try {
            recognizeBitmap(bitmap).fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(AppError.Storage("OCR failed", it)) }
            )
        } finally {
            bitmap.recycle()
        }
    }

    private suspend fun recognizeBitmap(bitmap: Bitmap): Result<String> = runCatching {
        val image = InputImage.fromBitmap(bitmap, 0)
        suspendCancellableCoroutine { cont ->
            recognizer.process(image)
                .addOnSuccessListener { visionText ->
                    cont.resume(visionText.text)
                }
                .addOnFailureListener { exc ->
                    cont.resumeWithException(exc)
                }
        }
    }
}
