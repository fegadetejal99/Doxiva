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
    private val storageCoordinator: DocumentStorageCoordinator
) {

    suspend fun copyDocument(
        sourceDocumentId: String,
        targetFolderId: String? = null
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
            folderId = targetFolderId ?: sourceDoc.folderId,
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

    suspend fun bulkMoveDocuments(documentIds: Set<String>, targetFolderId: String?): AppResult<Unit> {
        for (id in documentIds) {
            val res = documentRepository.moveToFolder(id, targetFolderId)
            if (res is AppResult.Error) return res
        }
        return AppResult.Success(Unit)
    }

    suspend fun bulkSoftDeleteDocuments(documentIds: Set<String>): AppResult<Unit> {
        for (id in documentIds) {
            val res = documentRepository.softDelete(id)
            if (res is AppResult.Error) return res
        }
        return AppResult.Success(Unit)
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
