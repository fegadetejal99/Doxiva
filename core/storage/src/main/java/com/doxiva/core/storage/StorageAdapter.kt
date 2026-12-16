package com.doxiva.core.storage

import com.doxiva.core.common.AppResult
import com.doxiva.core.model.StorageProvider
import java.io.InputStream

/**
 * Metadata describing a stored object or directory without exposing provider-specific paths.
 */
data class StoredObjectInfo(
    val reference: String,
    val provider: StorageProvider,
    val sizeBytes: Long,
    val modifiedAt: Long,
    val isDirectory: Boolean = false
)

/**
 * Storage capacity metrics for a provider.
 */
data class StorageUsage(
    val usedBytes: Long,
    val availableBytes: Long
)

/**
 * Provider-independent storage contract.
 * Implementations (e.g., [LocalStorageAdapter], future GoogleDriveStorageAdapter)
 * keep physical storage details decoupled from document business logic.
 */
interface StorageAdapter {
    val provider: StorageProvider

    suspend fun save(
        reference: String,
        input: InputStream,
        overwrite: Boolean = false
    ): AppResult<StoredObjectInfo>

    suspend fun read(reference: String): AppResult<ByteArray>

    suspend fun update(
        reference: String,
        input: InputStream
    ): AppResult<StoredObjectInfo>

    suspend fun delete(reference: String): AppResult<Unit>

    suspend fun exists(reference: String): AppResult<Boolean>

    suspend fun list(directoryReference: String = ""): AppResult<List<StoredObjectInfo>>

    suspend fun createFolder(folderReference: String): AppResult<StoredObjectInfo>

    suspend fun move(
        sourceReference: String,
        destinationReference: String,
        overwrite: Boolean = false
    ): AppResult<StoredObjectInfo>

    suspend fun copy(
        sourceReference: String,
        destinationReference: String,
        overwrite: Boolean = false
    ): AppResult<StoredObjectInfo>

    suspend fun getInfo(reference: String): AppResult<StoredObjectInfo>

    suspend fun getUsage(): AppResult<StorageUsage>
}

/**
 * Generates deterministic, stable storage references from document and page UUIDs.
 */
object DocumentStorageLayout {
    fun documentRoot(documentId: String): String = "documents/$documentId"

    fun originalPageRef(documentId: String, pageId: String, extension: String = "jpg"): String =
        "documents/$documentId/pages/$pageId/original.$extension"

    fun processedPageRef(documentId: String, pageId: String, extension: String = "jpg"): String =
        "documents/$documentId/pages/$pageId/processed.$extension"

    fun pageThumbnailRef(documentId: String, pageId: String): String =
        "documents/$documentId/pages/$pageId/thumb.jpg"

    fun documentPdfRef(documentId: String, fileName: String = "document.pdf"): String =
        "documents/$documentId/exports/$fileName"
}
