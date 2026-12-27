package com.doxiva.core.data.storage

import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppLogger
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.repository.DocumentPageRepository
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.model.DocumentPage
import com.doxiva.core.model.ImageProcessingSettings
import com.doxiva.core.storage.DocumentStorageLayout
import com.doxiva.core.storage.StorageAdapter
import com.doxiva.core.storage.ThumbnailGenerator
import java.io.ByteArrayInputStream

/**
 * Coordinates physical file operations through [StorageAdapter] with database metadata
 * in [DocumentRepository] and [DocumentPageRepository], keeping provider details decoupled.
 */
class DocumentStorageCoordinator(
    private val storageAdapter: StorageAdapter,
    private val documentRepository: DocumentRepository,
    private val pageRepository: DocumentPageRepository,
    private val thumbnailGenerator: ThumbnailGenerator? = null,
    private val logger: AppLogger? = null
) {

    /** Cleanup after a transaction must not turn a committed transfer into a failed one. */
    internal suspend fun cleanupTransferFile(reference: String) {
        try {
            val result = storageAdapter.delete(reference)
            if (result is AppResult.Error && result.error !is AppError.NotFound) {
                logger?.w("DocumentStorage", "Transfer cleanup failed: ${result.error.message}")
            }
        } catch (e: Exception) {
            logger?.w("DocumentStorage", "Transfer cleanup failed", e)
        }
    }

    /**
     * Persists an original page image (and optional processed image + thumbnail) via [StorageAdapter]
     * and records the resulting [DocumentPage] in the database.
     * Original bytes are never overwritten by processed output.
     */
    suspend fun savePageOriginal(
        documentId: String,
        pageId: String,
        pageOrder: Int,
        imageBytes: ByteArray,
        extension: String = "jpg",
        widthPx: Int? = null,
        heightPx: Int? = null,
        processedBytes: ByteArray? = null,
        processingSettings: ImageProcessingSettings? = null
    ): AppResult<DocumentPage> {
        val staged = stagePage(documentId, pageId, pageOrder, imageBytes, extension, widthPx,
            heightPx, processedBytes, processingSettings)
        if (staged is AppResult.Error) return staged
        val page = (staged as AppResult.Success).data
        val dbSave = pageRepository.savePages(documentId, listOf(page))
        if (dbSave is AppResult.Error) {
            cleanupStagedPage(documentId, pageId)
            return dbSave
        }
        return staged
    }

    internal suspend fun cleanupStagedPage(documentId: String, pageId: String) {
        cleanupTransferFile(DocumentStorageLayout.pageThumbnailRef(documentId, pageId).substringBeforeLast('/'))
    }

    internal suspend fun stagePage(
        documentId: String,
        pageId: String,
        pageOrder: Int,
        imageBytes: ByteArray,
        extension: String = "jpg",
        widthPx: Int? = null,
        heightPx: Int? = null,
        processedBytes: ByteArray? = null,
        processingSettings: ImageProcessingSettings? = null
    ): AppResult<DocumentPage> {
        val originalRef = DocumentStorageLayout.originalPageRef(documentId, pageId, extension)
        val saveOriginal = ByteArrayInputStream(imageBytes).use { stream ->
            storageAdapter.save(originalRef, stream, overwrite = false)
        }
        if (saveOriginal is AppResult.Error) {
            return saveOriginal
        }

        var processedRef: String? = null
        if (processedBytes != null) {
            val candidateRef = DocumentStorageLayout.processedPageRef(documentId, pageId, "jpg")
            val saveProcessed = ByteArrayInputStream(processedBytes).use { stream ->
                storageAdapter.save(candidateRef, stream, overwrite = true)
            }
            if (saveProcessed is AppResult.Error) {
                storageAdapter.delete(originalRef)
                return saveProcessed
            }
            processedRef = candidateRef
        }

        // Best-effort thumbnail generation from processed image (or original if unprocessed).
        if (thumbnailGenerator != null) {
            val thumbSource = processedBytes ?: imageBytes
            val thumbResult = thumbnailGenerator.createJpegThumbnail(thumbSource)
            if (thumbResult is AppResult.Success) {
                val thumbRef = DocumentStorageLayout.pageThumbnailRef(documentId, pageId)
                ByteArrayInputStream(thumbResult.data).use { thumbStream ->
                    storageAdapter.save(thumbRef, thumbStream, overwrite = true)
                }
            } else if (thumbResult is AppResult.Error) {
                logger?.w("DocumentStorage", "Thumbnail skipped for page $pageId: ${thumbResult.error.message}")
            }
        }

        val page = DocumentPage(
            id = pageId,
            documentId = documentId,
            pageOrder = pageOrder,
            storageProvider = storageAdapter.provider,
            originalImagePath = originalRef,
            processedImagePath = processedRef,
            widthPx = widthPx,
            heightPx = heightPx,
            rotationDegrees = processingSettings?.rotationDegrees ?: 0,
            processingSettingsJson = processingSettings?.toJson(),
            createdAt = System.currentTimeMillis()
        )

        return AppResult.Success(page)
    }

    /**
     * Re-processes a saved page non-destructively from its original image bytes,
     * saving the updated processed image and thumbnail without modifying the original.
     */
    suspend fun updatePageProcessing(
        page: DocumentPage,
        processedBytes: ByteArray,
        widthPx: Int?,
        heightPx: Int?,
        processingSettings: ImageProcessingSettings
    ): AppResult<DocumentPage> {
        val processedRef = DocumentStorageLayout.processedPageRef(page.documentId, page.id, "jpg")
        val saveProcessed = ByteArrayInputStream(processedBytes).use { stream ->
            storageAdapter.save(processedRef, stream, overwrite = true)
        }
        if (saveProcessed is AppResult.Error) {
            return saveProcessed
        }

        if (thumbnailGenerator != null) {
            val thumbResult = thumbnailGenerator.createJpegThumbnail(processedBytes)
            if (thumbResult is AppResult.Success) {
                val thumbRef = DocumentStorageLayout.pageThumbnailRef(page.documentId, page.id)
                ByteArrayInputStream(thumbResult.data).use { thumbStream ->
                    storageAdapter.save(thumbRef, thumbStream, overwrite = true)
                }
            } else if (thumbResult is AppResult.Error) {
                logger?.w("DocumentStorage", "Thumbnail skipped for page ${page.id}: ${thumbResult.error.message}")
            }
        }

        val updatedPage = page.copy(
            processedImagePath = processedRef,
            widthPx = widthPx ?: page.widthPx,
            heightPx = heightPx ?: page.heightPx,
            rotationDegrees = processingSettings.rotationDegrees,
            processingSettingsJson = processingSettings.toJson()
        )
        val dbSave = pageRepository.savePages(page.documentId, listOf(updatedPage))
        if (dbSave is AppResult.Error) {
            return dbSave
        }
        return AppResult.Success(updatedPage)
    }

    /**
     * Permanently deletes a document's database record and its managed storage folder.
     */
    suspend fun permanentlyDeleteDocument(documentId: String): AppResult<Unit> {
        val docResult = documentRepository.getById(documentId)
        if (docResult is AppResult.Error) {
            return docResult
        }

        val dbDelete = documentRepository.hardDelete(documentId)
        if (dbDelete is AppResult.Error) {
            return dbDelete
        }

        val rootRef = DocumentStorageLayout.documentRoot(documentId)
        val exists = storageAdapter.exists(rootRef)
        if (exists is AppResult.Success && exists.data) {
            val deleteStorage = storageAdapter.delete(rootRef)
            if (deleteStorage is AppResult.Error && deleteStorage.error !is AppError.NotFound) {
                logger?.w("DocumentStorage", "Storage cleanup failed for $documentId: ${deleteStorage.error.message}")
            }
        }

        return AppResult.Success(Unit)
    }
}
