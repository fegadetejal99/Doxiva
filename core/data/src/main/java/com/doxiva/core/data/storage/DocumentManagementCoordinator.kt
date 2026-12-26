package com.doxiva.core.data.storage

import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.repository.DocumentPageRepository
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.database.dao.DocumentDao
import com.doxiva.core.database.dao.FolderDao
import com.doxiva.core.model.DocumentPage
import com.doxiva.core.model.SyncStatus
import com.doxiva.core.storage.DocumentStorageLayout
import com.doxiva.core.storage.StorageAdapter
import com.doxiva.core.model.Document
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Coordinates cross-entity document & folder management operations:
 * - Safe folder deletion (re-parenting subfolders and documents to parent/root)
 * - Document duplication (copying physical files via [StorageAdapter] + DB records)
 * - Bulk move & soft-delete operations
 */
class DocumentManagementCoordinator(
    private val storageAdapter: StorageAdapter,
    private val documentRepository: DocumentRepository,
    private val pageRepository: DocumentPageRepository,
    private val documentDao: DocumentDao,
    private val folderDao: FolderDao,
    private val storageCoordinator: DocumentStorageCoordinator,
    private val transaction: suspend (suspend () -> Unit) -> Unit
) {

    // Room rolls back only when an exception escapes the transaction.
    private class TransferFailure(val error: AppError) : Exception(error.message)

    private fun <T> AppResult<T>.checked(): T = when (this) {
        is AppResult.Success -> data
        is AppResult.Error -> throw TransferFailure(error)
    }

    /** Merge in selection order, or extract specific pages in their original order. */
    suspend fun combinePages(
        sourceIds: List<String>,
        title: String,
        folderId: String?,
        pageIds: Set<String>? = null,
        removeFromOriginal: Boolean = false,
        trashOriginals: Boolean = false
    ): AppResult<String> {
        if (sourceIds.distinct().size != sourceIds.size ||
            (pageIds == null && (sourceIds.size < 2 || removeFromOriginal)) ||
            (pageIds != null && (sourceIds.size != 1 || pageIds.isEmpty() || trashOriginals))
        ) return AppResult.Error(AppError.Validation("Invalid document or page selection"))

        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        var committed = false
        try {
            val sources = sourceIds.associateWith { sourceId ->
                val pages = pageRepository.getByDocument(sourceId).checked().sortedBy { it.pageOrder }
                if (pages.isEmpty()) return AppResult.Error(AppError.NotFound("Source document has no pages"))
                pages
            }
            val all = sources.values.flatten()
            val selected = all.filter { pageIds == null || it.id in pageIds }
            if (pageIds != null && selected.size != pageIds.size) {
                return AppResult.Error(AppError.Validation("Page selection changed. Select pages again."))
            }
            val remaining = all.filterNot { pageIds != null && it.id in pageIds }
            if (removeFromOriginal && remaining.isEmpty()) {
                return AppResult.Error(AppError.Validation("Keep at least one page in the original"))
            }

            // Stage files before publishing any rows. Keep the original and edit settings intact.
            val copies = selected.mapIndexed { index, page ->
                val newId = UUID.randomUUID().toString()
                val original = page.originalImagePath?.let { ref ->
                    val dest = DocumentStorageLayout.originalPageRef(id, newId, ref.substringAfterLast('.', "jpg"))
                    storageAdapter.copy(ref, dest, overwrite = false).checked()
                    dest
                }
                val processed = page.processedImagePath?.let { ref ->
                    val dest = DocumentStorageLayout.processedPageRef(id, newId, ref.substringAfterLast('.', "jpg"))
                    storageAdapter.copy(ref, dest, overwrite = false).checked()
                    dest
                }
                if (original == null && processed == null) {
                    throw TransferFailure(AppError.NotFound("Missing page image"))
                }
                val thumb = DocumentStorageLayout.pageThumbnailRef(page.documentId, page.id)
                if ((storageAdapter.exists(thumb) as? AppResult.Success)?.data == true) {
                    storageAdapter.copy(thumb, DocumentStorageLayout.pageThumbnailRef(id, newId), overwrite = false)
                }
                page.copy(id = newId, documentId = id, pageOrder = index + 1,
                    originalImagePath = original, processedImagePath = processed,
                    storageProvider = storageAdapter.provider, createdAt = now)
            }
            val destination = Document(
                id = id, title = title, documentType = "scan", folderId = folderId,
                createdAt = now, updatedAt = now, pageCount = copies.size,
                storageReference = DocumentStorageLayout.documentRoot(id)
            )
            // Cancellation between commit and cleanup must never remove committed files.
            withContext(NonCancellable) {
                transaction {
                    documentRepository.save(destination).checked()
                    pageRepository.savePages(id, copies).checked()
                    if (trashOriginals) {
                        for ((sourceId, snapshot) in sources) {
                            val current = pageRepository.getByDocument(sourceId).checked().sortedBy { it.pageOrder }
                            if (current != snapshot) {
                                throw TransferFailure(AppError.Validation("Source pages changed. Please retry."))
                            }
                        }
                        trashDocuments(sourceIds)
                    }
                    if (removeFromOriginal) {
                        val sourceId = sourceIds.single()
                        val doc = documentRepository.getById(sourceId).checked()
                        if (pageRepository.getByDocument(sourceId).checked().sortedBy { it.pageOrder } != all) {
                            throw TransferFailure(AppError.Validation("Source pages changed. Please retry."))
                        }
                        selected.forEach { pageRepository.deletePage(it.id).checked() }
                        val reordered = remaining.mapIndexed { i, page -> page.copy(pageOrder = i + 1) }
                        pageRepository.savePages(sourceId, reordered).checked()
                        documentRepository.save(doc.copy(pageCount = reordered.size, updatedAt = now)).checked()
                    }
                }
                committed = true
                if (removeFromOriginal) {
                    val retained = remaining.flatMap { listOfNotNull(it.originalImagePath, it.processedImagePath) }.toSet()
                    for (page in selected) {
                        val root = DocumentStorageLayout.documentRoot(page.documentId) + "/"
                        val refs = listOfNotNull(page.originalImagePath, page.processedImagePath,
                            DocumentStorageLayout.pageThumbnailRef(page.documentId, page.id))
                        refs.filter { it.startsWith(root) && it !in retained }.forEach { storageCoordinator.cleanupTransferFile(it) }
                    }
                }
            }
            return AppResult.Success(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: TransferFailure) {
            return AppResult.Error(e.error)
        } catch (e: Exception) {
            return AppResult.Error(AppError.Unknown("Cannot combine pages", e))
        } finally {
            if (!committed) withContext(NonCancellable) {
                storageCoordinator.cleanupTransferFile(DocumentStorageLayout.documentRoot(id))
            }
        }
    }

    suspend fun copyDocument(
        sourceDocumentId: String,
        targetFolderId: String? = null,
        useSourceFolder: Boolean = targetFolderId == null
    ): AppResult<String> {
        val docRes = documentRepository.getById(sourceDocumentId)
        if (docRes is AppResult.Error) return docRes
        val sourceDoc = (docRes as AppResult.Success).data

        val pagesRes = pageRepository.getByDocument(sourceDocumentId)
        if (pagesRes is AppResult.Error) return pagesRes
        val sourcePages = (pagesRes as AppResult.Success).data

        val now = System.currentTimeMillis()
        val newDocId = UUID.randomUUID().toString()
        val newDoc = sourceDoc.copy(
            id = newDocId,
            title = "${sourceDoc.title} (Copy)",
            folderId = if (useSourceFolder) sourceDoc.folderId else targetFolderId,
            createdAt = now,
            updatedAt = now,
            storageReference = DocumentStorageLayout.documentRoot(newDocId),
            syncStatus = SyncStatus.LOCAL_ONLY,
            lastSyncedAt = null
        )

        val saveDoc = documentRepository.save(newDoc)
        if (saveDoc is AppResult.Error) return saveDoc

        val copiedPages = mutableListOf<DocumentPage>()
        for (page in sourcePages) {
            val newPageId = UUID.randomUUID().toString()
            var newOrigRef: String? = null
            var newProcRef: String? = null

            val origRef = page.originalImagePath
            if (origRef != null) {
                val ext = origRef.substringAfterLast('.', "jpg")
                val destRef = DocumentStorageLayout.originalPageRef(newDocId, newPageId, ext)
                val copyRes = storageAdapter.copy(origRef, destRef, overwrite = false)
                if (copyRes is AppResult.Error) {
                    storageCoordinator.permanentlyDeleteDocument(newDocId)
                    return copyRes
                }
                newOrigRef = destRef
            }

            val procRef = page.processedImagePath
            if (procRef != null) {
                val ext = procRef.substringAfterLast('.', "jpg")
                val destRef = DocumentStorageLayout.processedPageRef(newDocId, newPageId, ext)
                val copyRes = storageAdapter.copy(procRef, destRef, overwrite = true)
                if (copyRes is AppResult.Error) {
                    storageCoordinator.permanentlyDeleteDocument(newDocId)
                    return copyRes
                }
                newProcRef = destRef
            }

            copiedPages.add(
                page.copy(
                    id = newPageId,
                    documentId = newDocId,
                    originalImagePath = newOrigRef,
                    processedImagePath = newProcRef,
                    createdAt = now
                )
            )
        }

        if (copiedPages.isNotEmpty()) {
            val savePages = pageRepository.savePages(newDocId, copiedPages)
            if (savePages is AppResult.Error) {
                storageCoordinator.permanentlyDeleteDocument(newDocId)
                return savePages
            }
        }

        return AppResult.Success(newDocId)
    }

    suspend fun bulkMoveDocuments(documentIds: Set<String>, targetFolderId: String?): AppResult<Unit> =
        updateDocuments {
            documentIds.forEach { documentRepository.moveToFolder(it, targetFolderId).checked() }
        }

    private suspend fun trashDocuments(ids: Collection<String>) {
        ids.forEach { documentRepository.softDelete(it).checked() }
    }

    suspend fun bulkSoftDeleteDocuments(documentIds: Set<String>): AppResult<Unit> =
        updateDocuments { trashDocuments(documentIds) }

    private suspend fun updateDocuments(block: suspend () -> Unit): AppResult<Unit> = try {
        transaction(block)
        AppResult.Success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: TransferFailure) {
        AppResult.Error(e.error)
    } catch (e: Exception) {
        AppResult.Error(AppError.Database("Could not update documents", e))
    }

    /**
     * Deletes [folderId] safely by re-parenting any child folders and documents
     * to the deleted folder's parent (or root), preventing orphaned records.
     */
    suspend fun deleteFolderSafely(folderId: String): AppResult<Unit> {
        val existing = folderDao.getById(folderId)
            ?: return AppResult.Error(AppError.NotFound("Folder $folderId not found"))

        return runCatching {
            val now = System.currentTimeMillis()
            folderDao.reassignParent(folderId, existing.parentId, now)
            documentDao.reassignFolder(folderId, existing.parentId, now)
            folderDao.deleteById(folderId)
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { AppResult.Error(AppError.Database("Failed to delete folder safely", it)) }
        )
    }
}
