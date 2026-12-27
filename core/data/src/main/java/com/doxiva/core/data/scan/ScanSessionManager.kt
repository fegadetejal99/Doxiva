package com.doxiva.core.data.scan

import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.processing.DocumentImageProcessor
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.data.storage.DocumentStorageCoordinator
import com.doxiva.core.model.Document
import com.doxiva.core.model.ImageProcessingSettings
import com.doxiva.core.model.StorageProvider
import com.doxiva.core.model.SyncStatus
import com.doxiva.core.storage.DocumentStorageLayout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.security.MessageDigest
import java.util.UUID

/**
 * Draft of a single captured or imported page before final document persistence.
 */
data class CapturedPageDraft(
    val id: String = UUID.randomUUID().toString(),
    val sourceUri: String,
    val extension: String = "jpg",
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val processingSettings: ImageProcessingSettings = ImageProcessingSettings(),
    val createdAt: Long = System.currentTimeMillis()
)

data class ScanSessionState(
    val title: String = "",
    val pages: List<CapturedPageDraft> = emptyList(),
    val isSaving: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Decoupled reader for loading original image bytes and dimensions from a URI or file path.
 */
interface ImageSourceReader {
    suspend fun readOriginalBytes(sourceUri: String): AppResult<ImagePayload>
}

data class ImagePayload(
    val bytes: ByteArray,
    val extension: String,
    val widthPx: Int?,
    val heightPx: Int?
)

/**
 * Manages a multi-page document capture or gallery import session independently from UI.
 */
class ScanSessionManager(
    private val imageReader: ImageSourceReader,
    private val documentRepository: DocumentRepository,
    private val storageCoordinator: DocumentStorageCoordinator,
    private val imageProcessor: DocumentImageProcessor? = null
) {
    private val _state = MutableStateFlow(ScanSessionState())
    val state: StateFlow<ScanSessionState> = _state.asStateFlow()

    fun setTitle(title: String) {
        _state.update { it.copy(title = title, errorMessage = null) }
    }

    fun addPage(page: CapturedPageDraft) {
        _state.update { it.copy(pages = it.pages + page, errorMessage = null) }
    }

    fun addPages(pages: List<CapturedPageDraft>) {
        if (pages.isEmpty()) return
        _state.update { it.copy(pages = it.pages + pages, errorMessage = null) }
    }

    fun replacePage(pageId: String, newSourceUri: String, extension: String = "jpg") {
        _state.update { current ->
            val updated = current.pages.map { page ->
                if (page.id == pageId) {
                    page.copy(
                        sourceUri = newSourceUri,
                        extension = extension,
                        processingSettings = ImageProcessingSettings(),
                        createdAt = System.currentTimeMillis()
                    )
                } else {
                    page
                }
            }
            current.copy(pages = updated, errorMessage = null)
        }
    }

    fun removePage(pageId: String) {
        _state.update { current ->
            current.copy(
                pages = current.pages.filterNot { it.id == pageId },
                errorMessage = null
            )
        }
    }

    fun rotatePage(pageId: String) {
        _state.update { current ->
            current.copy(
                pages = current.pages.map { page ->
                    if (page.id == pageId) {
                        val nextRot = (page.processingSettings.rotationDegrees + 90) % 360
                        page.copy(
                            processingSettings = page.processingSettings.copy(rotationDegrees = nextRot)
                        )
                    } else {
                        page
                    }
                },
                errorMessage = null
            )
        }
    }

    fun duplicatePage(pageId: String) {
        _state.update { current ->
            val idx = current.pages.indexOfFirst { it.id == pageId }
            if (idx < 0) return@update current
            val source = current.pages[idx]
            val clone = source.copy(
                id = UUID.randomUUID().toString(),
                createdAt = System.currentTimeMillis()
            )
            val updated = current.pages.toMutableList().apply { add(idx + 1, clone) }
            current.copy(pages = updated, errorMessage = null)
        }
    }

    fun movePage(fromIndex: Int, toIndex: Int) {
        _state.update { current ->
            val list = current.pages.toMutableList()
            if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) {
                return@update current
            }
            val item = list.removeAt(fromIndex)
            list.add(toIndex, item)
            current.copy(pages = list, errorMessage = null)
        }
    }

    fun updatePageProcessing(pageId: String, settings: ImageProcessingSettings) {
        _state.update { current ->
            current.copy(
                pages = current.pages.map { page ->
                    if (page.id == pageId) page.copy(processingSettings = settings) else page
                },
                errorMessage = null
            )
        }
    }

    fun applyProcessingToAll(settings: ImageProcessingSettings, sourcePageId: String? = null) {
        _state.update { current ->
            current.copy(
                pages = current.pages.map { page ->
                    val targetQuad = if (page.id == sourcePageId) {
                        settings.cropQuad
                    } else {
                        page.processingSettings.cropQuad
                    }
                    page.copy(
                        processingSettings = settings.copy(cropQuad = targetQuad)
                    )
                },
                errorMessage = null
            )
        }
    }

    fun resetPageToOriginal(pageId: String) {
        updatePageProcessing(pageId, ImageProcessingSettings.original())
    }

    /**
     * Runs automatic boundary detection on [pageId] if an [imageProcessor] is configured.
     */
    suspend fun autoDetectBoundaries(pageId: String) {
        val processor = imageProcessor ?: return
        val draft = _state.value.pages.firstOrNull { it.id == pageId } ?: return
        val payload = imageReader.readOriginalBytes(draft.sourceUri)
        if (payload is AppResult.Success) {
            val quadResult = processor.detectDocumentQuad(payload.data.bytes)
            if (quadResult is AppResult.Success) {
                val latest = _state.value.pages.firstOrNull { it.id == pageId } ?: return
                // Never overwrite a crop quad that the user already adjusted manually.
                if (latest.sourceUri == draft.sourceUri && latest.processingSettings.cropQuad.isFullFrame()) {
                    updatePageProcessing(
                        pageId,
                        latest.processingSettings.copy(cropQuad = quadResult.data)
                    )
                }
            }
        }
    }

    /**
     * Checks if an active document with the same SHA-256 content hash already exists.
     */
    suspend fun findPossibleDuplicates(): List<Document> {
        val pages = _state.value.pages
        if (pages.isEmpty()) return emptyList()
        val digest = MessageDigest.getInstance("SHA-256")
        for (draft in pages) {
            val payload = imageReader.readOriginalBytes(draft.sourceUri)
            if (payload is AppResult.Success) {
                digest.update(payload.data.bytes)
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        return (documentRepository.findByContentHash(hash) as? AppResult.Success)?.data.orEmpty()
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun reset() {
        _state.value = ScanSessionState()
    }

    /**
     * Persists all captured pages (keeping originals untouched and saving enhanced versions
     * separately when non-identity processing is configured) and creates the [Document] record.
     */
    suspend fun saveSession(
        defaultTitle: String,
        folderId: String? = null
    ): AppResult<Document> {
        val snapshot = _state.value
        if (snapshot.pages.isEmpty()) {
            val err = AppError.Validation("Capture or import at least one page before saving")
            _state.update { it.copy(errorMessage = err.message) }
            return AppResult.Error(err)
        }

        val resolvedTitle = snapshot.title.trim().ifEmpty { defaultTitle }
        _state.update { it.copy(isSaving = true, errorMessage = null) }

        val now = System.currentTimeMillis()
        val documentId = UUID.randomUUID().toString()
        val digest = MessageDigest.getInstance("SHA-256")
        val loadedPayloads = mutableListOf<ImagePayload>()
        for (draft in snapshot.pages) {
            val payloadResult = imageReader.readOriginalBytes(draft.sourceUri)
            if (payloadResult is AppResult.Error) {
                _state.update { it.copy(isSaving = false, errorMessage = payloadResult.error.message) }
                return payloadResult
            }
            val payload = (payloadResult as AppResult.Success).data
            digest.update(payload.bytes)
            loadedPayloads.add(payload)
        }
        val contentHash = digest.digest().joinToString("") { "%02x".format(it) }

        val document = Document(
            id = documentId,
            title = resolvedTitle,
            documentType = "scan",
            createdAt = now,
            updatedAt = now,
            scannedAt = now,
            folderId = folderId,
            pageCount = snapshot.pages.size,
            storageProvider = StorageProvider.LOCAL,
            storageReference = DocumentStorageLayout.documentRoot(documentId),
            contentHash = contentHash,
            syncStatus = SyncStatus.LOCAL_ONLY
        )

        val docSave = documentRepository.save(document)
        if (docSave is AppResult.Error) {
            _state.update { it.copy(isSaving = false, errorMessage = docSave.error.message) }
            return docSave
        }

        for ((index, draft) in snapshot.pages.withIndex()) {
            val payload = loadedPayloads[index]

            var processedBytes: ByteArray? = null
            var outWidth = payload.widthPx ?: draft.widthPx
            var outHeight = payload.heightPx ?: draft.heightPx
            if (imageProcessor != null && !draft.processingSettings.isIdentity) {
                val processedResult = imageProcessor.processImage(
                    imageBytes = payload.bytes,
                    settings = draft.processingSettings
                )
                if (processedResult is AppResult.Error) {
                    storageCoordinator.permanentlyDeleteDocument(documentId)
                    _state.update { it.copy(isSaving = false, errorMessage = processedResult.error.message) }
                    return processedResult
                }
                if (processedResult is AppResult.Success) {
                    processedBytes = processedResult.data.bytes
                    outWidth = processedResult.data.widthPx
                    outHeight = processedResult.data.heightPx
                }
            }

            val pageResult = storageCoordinator.savePageOriginal(
                documentId = documentId,
                pageId = draft.id,
                pageOrder = index + 1,
                imageBytes = payload.bytes,
                extension = payload.extension,
                widthPx = outWidth,
                heightPx = outHeight,
                processedBytes = processedBytes,
                processingSettings = draft.processingSettings
            )
            if (pageResult is AppResult.Error) {
                storageCoordinator.permanentlyDeleteDocument(documentId)
                _state.update { it.copy(isSaving = false, errorMessage = pageResult.error.message) }
                return pageResult
            }
        }

        _state.value = ScanSessionState()
        return AppResult.Success(document)
    }
}
