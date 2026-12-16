package com.doxiva.core.model

import java.util.UUID

/**
 * Core document domain entity. Metadata and binary content are stored independently.
 */
data class Document(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val documentType: String = "scan",
    val category: String? = null,
    val description: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val scannedAt: Long? = null,
    val documentDate: Long? = null,
    val folderId: String? = null,
    val isFavorite: Boolean = false,
    val isArchived: Boolean = false,
    val isDeleted: Boolean = false,
    val deletedAt: Long? = null,
    val pageCount: Int = 0,
    val tags: List<String> = emptyList(),
    val ocrStatus: OcrStatus = OcrStatus.NOT_STARTED,
    val storageProvider: StorageProvider = StorageProvider.LOCAL,
    val storageReference: String? = null,
    val contentHash: String? = null,
    val syncStatus: SyncStatus = SyncStatus.LOCAL_ONLY,
    val lastSyncedAt: Long? = null
)

/**
 * Represents a single page belonging to a [Document], keeping original and processed paths separate.
 */
data class DocumentPage(
    val id: String = UUID.randomUUID().toString(),
    val documentId: String,
    val pageOrder: Int,
    val storageProvider: StorageProvider = StorageProvider.LOCAL,
    val originalImagePath: String? = null,
    val processedImagePath: String? = null,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val rotationDegrees: Int = 0,
    val processingSettingsJson: String? = null,
    val createdAt: Long
)

/**
 * Hierarchical folder supporting unlimited nesting via [parentId].
 */
data class Folder(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val parentId: String? = null,
    val createdAt: Long,
    val updatedAt: Long
)

/**
 * Structured and custom extensible metadata for a [Document].
 */
data class DocumentMetadata(
    val documentId: String,
    val title: String? = null,
    val category: String? = null,
    val documentDate: Long? = null,
    val issuer: String? = null,
    val recipient: String? = null,
    val referenceNumber: String? = null,
    val accountOrPolicyNumber: String? = null,
    val expiryDate: Long? = null,
    val tags: List<String> = emptyList(),
    val ocrText: String? = null,
    val customFields: Map<String, String> = emptyMap(),
    val confidenceScore: Float? = null,
    val metadataSource: MetadataSource = MetadataSource.AUTO_GENERATED,
    val isUserVerified: Boolean = false,
    val updatedAt: Long
)

/**
 * Custom key-value metadata entry attached to a [Document].
 */
data class CustomMetadataField(
    val id: String = UUID.randomUUID().toString(),
    val documentId: String,
    val key: String,
    val value: String,
    val valueType: String = "TEXT",
    val updatedAt: Long
)

/**
 * Logical grouping or collection of documents.
 */
data class DocumentGroup(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String? = null,
    val createdAt: Long
)

/**
 * Many-to-many join between [DocumentGroup] and [Document].
 */
data class DocumentGroupMapping(
    val groupId: String,
    val documentId: String,
    val addedAt: Long
)

/**
 * [DocumentGroup] paired with its active (non-deleted) document count.
 */
data class DocumentGroupWithCount(
    val group: DocumentGroup,
    val documentCount: Int
)

/**
 * Registered storage provider configuration.
 */
data class StorageProviderConfig(
    val id: String,
    val providerType: StorageProvider,
    val displayName: String,
    val isEnabled: Boolean = true,
    val isDefault: Boolean = false,
    val createdAt: Long
)

/**
 * Synchronization state and remote identifiers for a [Document].
 */
data class DocumentSyncRecord(
    val id: String = UUID.randomUUID().toString(),
    val documentId: String,
    val providerType: StorageProvider,
    val status: SyncStatus,
    val remoteFileId: String? = null,
    val remoteRevision: String? = null,
    val checksum: String? = null,
    val lastAttemptAt: Long? = null,
    val lastSyncedAt: Long? = null,
    val errorMessage: String? = null
)
