package com.doxiva.core.data.service

import com.doxiva.core.common.AppResult
import com.doxiva.core.model.ConflictResolutionChoice
import com.doxiva.core.model.DocumentMetadata
import com.doxiva.core.model.PdfAnnotationSpec
import com.doxiva.core.model.PdfCreationOptions
import com.doxiva.core.model.PdfQualityPreset
import com.doxiva.core.model.PdfSignatureSpec
import com.doxiva.core.model.PdfSplitRange
import com.doxiva.core.model.SyncConflict
import com.doxiva.core.model.SyncLogEntry
import com.doxiva.core.model.SyncSummary
import kotlinx.coroutines.flow.Flow

/**
 * Future-phase contract for camera/gallery document capture.
 */
interface DocumentScannerService {
    val isAvailable: Boolean
}

/**
 * Contract for on-device OCR extraction and metadata analysis.
 */
interface OcrService {
    val isAvailable: Boolean
    suspend fun extractText(documentId: String): AppResult<String>
    suspend fun extractTextFromPdf(pdfBytes: ByteArray): AppResult<String>
    suspend fun analyzeAndSaveMetadata(documentId: String): AppResult<DocumentMetadata>
}

/**
 * Contract for PDF creation, editing, compression, annotation, signing, and protection.
 */
interface PdfService {
    val isAvailable: Boolean

    suspend fun createPdfFromImages(
        imageByteList: List<ByteArray>,
        options: PdfCreationOptions = PdfCreationOptions(),
        onProgress: (Float) -> Unit = {}
    ): AppResult<ByteArray>

    suspend fun getPageCount(pdfBytes: ByteArray, password: String? = null): AppResult<Int>

    suspend fun mergePdfs(
        pdfByteList: List<ByteArray>,
        passwords: List<String?> = emptyList(),
        onProgress: (Float) -> Unit = {}
    ): AppResult<ByteArray>

    suspend fun splitPdf(
        pdfBytes: ByteArray,
        range: PdfSplitRange,
        password: String? = null
    ): AppResult<ByteArray>

    suspend fun editPdfPages(
        pdfBytes: ByteArray,
        pageOrder0Based: List<Int>,
        rotationsDegrees: Map<Int, Int> = emptyMap(),
        password: String? = null
    ): AppResult<ByteArray>

    suspend fun compressPdf(
        pdfBytes: ByteArray,
        quality: PdfQualityPreset = PdfQualityPreset.MEDIUM,
        password: String? = null,
        onProgress: (Float) -> Unit = {}
    ): AppResult<ByteArray>

    suspend fun addAnnotationsAndSignature(
        pdfBytes: ByteArray,
        annotations: List<PdfAnnotationSpec> = emptyList(),
        signature: PdfSignatureSpec? = null,
        password: String? = null
    ): AppResult<ByteArray>

    suspend fun protectPdf(
        pdfBytes: ByteArray,
        userPassword: String,
        ownerPassword: String = userPassword,
        currentPassword: String? = null
    ): AppResult<ByteArray>

    suspend fun exportPagesAsImages(
        pdfBytes: ByteArray,
        asPng: Boolean = false,
        quality: Int = 90,
        password: String? = null
    ): AppResult<List<ByteArray>>
}

/**
 * Contract for manual and optional background synchronization between local storage and Google Drive.
 */
interface SyncService {
    val isAvailable: Boolean
    fun observeLogs(limit: Int = 50): Flow<List<SyncLogEntry>>
    suspend fun clearLogs(): AppResult<Unit>
    suspend fun restoreMissing(): AppResult<Int>
    suspend fun syncNow(): AppResult<SyncSummary>
    suspend fun getConflicts(): AppResult<List<SyncConflict>>
    suspend fun resolveConflict(documentId: String, choice: ConflictResolutionChoice): AppResult<Unit>
    suspend fun syncPending(): AppResult<Int>
}
