package com.doxiva.core.data.repository

import com.doxiva.core.database.entity.DocumentEntity
import com.doxiva.core.database.entity.DocumentGroupEntity
import com.doxiva.core.database.entity.DocumentMetadataEntity
import com.doxiva.core.database.entity.DocumentPageEntity
import com.doxiva.core.database.entity.DocumentStructuredMetadataEntity
import com.doxiva.core.database.entity.FolderEntity
import com.doxiva.core.database.entity.SyncStatusRecordEntity
import com.doxiva.core.model.Document
import com.doxiva.core.model.DocumentGroup
import com.doxiva.core.model.DocumentMetadata
import com.doxiva.core.model.DocumentPage
import com.doxiva.core.model.DocumentSyncRecord
import com.doxiva.core.model.Folder
import com.doxiva.core.model.MetadataSource

internal fun DocumentEntity.toDomain(): Document = Document(
    id = id,
    title = title,
    documentType = documentType,
    category = category,
    description = description,
    createdAt = createdAt,
    updatedAt = updatedAt,
    scannedAt = scannedAt,
    documentDate = documentDate,
    folderId = folderId,
    isFavorite = isFavorite,
    isArchived = isArchived,
    isDeleted = isDeleted,
    deletedAt = deletedAt,
    pageCount = pageCount,
    tags = tags,
    ocrStatus = ocrStatus,
    storageProvider = storageProvider,
    storageReference = storageReference,
    contentHash = contentHash,
    syncStatus = syncStatus,
    lastSyncedAt = lastSyncedAt
)

internal fun Document.toEntity(): DocumentEntity = DocumentEntity(
    id = id,
    title = title,
    documentType = documentType,
    category = category,
    description = description,
    createdAt = createdAt,
    updatedAt = updatedAt,
    scannedAt = scannedAt,
    documentDate = documentDate,
    folderId = folderId,
    isFavorite = isFavorite,
    isArchived = isArchived,
    isDeleted = isDeleted,
    deletedAt = deletedAt,
    pageCount = pageCount,
    tags = tags,
    ocrStatus = ocrStatus,
    storageProvider = storageProvider,
    storageReference = storageReference,
    contentHash = contentHash,
    syncStatus = syncStatus,
    lastSyncedAt = lastSyncedAt
)

internal fun DocumentPageEntity.toDomain(): DocumentPage = DocumentPage(
    id = id,
    documentId = documentId,
    pageOrder = pageOrder,
    storageProvider = storageProvider,
    originalImagePath = originalImagePath,
    processedImagePath = processedImagePath,
    widthPx = widthPx,
    heightPx = heightPx,
    rotationDegrees = rotationDegrees,
    processingSettingsJson = processingSettingsJson,
    createdAt = createdAt
)

internal fun DocumentPage.toEntity(): DocumentPageEntity = DocumentPageEntity(
    id = id,
    documentId = documentId,
    pageOrder = pageOrder,
    storageProvider = storageProvider,
    originalImagePath = originalImagePath,
    processedImagePath = processedImagePath,
    widthPx = widthPx,
    heightPx = heightPx,
    rotationDegrees = rotationDegrees,
    processingSettingsJson = processingSettingsJson,
    createdAt = createdAt
)

internal fun FolderEntity.toDomain(): Folder = Folder(
    id = id,
    name = name,
    parentId = parentId,
    createdAt = createdAt,
    updatedAt = updatedAt
)

internal fun Folder.toEntity(): FolderEntity = FolderEntity(
    id = id,
    name = name,
    parentId = parentId,
    createdAt = createdAt,
    updatedAt = updatedAt
)

internal fun DocumentGroupEntity.toDomain(): DocumentGroup = DocumentGroup(
    id = id,
    name = name,
    description = description,
    createdAt = createdAt
)

internal fun DocumentGroup.toEntity(): DocumentGroupEntity = DocumentGroupEntity(
    id = id,
    name = name,
    description = description,
    createdAt = createdAt
)

internal fun toDomainMetadata(
    structured: DocumentStructuredMetadataEntity?,
    customFields: List<DocumentMetadataEntity>,
    documentId: String
): DocumentMetadata? {
    if (structured == null && customFields.isEmpty()) return null
    val latestCustomUpdate = customFields.maxOfOrNull { it.updatedAt } ?: 0L
    val source = runCatching {
        structured?.metadataSource?.let { MetadataSource.valueOf(it) } ?: MetadataSource.AUTO_GENERATED
    }.getOrDefault(MetadataSource.AUTO_GENERATED)

    return DocumentMetadata(
        documentId = documentId,
        title = structured?.title,
        category = structured?.category,
        documentDate = structured?.documentDate,
        issuer = structured?.issuer,
        recipient = structured?.recipient,
        referenceNumber = structured?.referenceNumber,
        accountOrPolicyNumber = structured?.accountOrPolicyNumber,
        expiryDate = structured?.expiryDate,
        tags = structured?.tags ?: emptyList(),
        ocrText = structured?.ocrText,
        customFields = customFields.associate { it.key to it.value },
        confidenceScore = structured?.confidenceScore,
        metadataSource = source,
        isUserVerified = structured?.isUserVerified ?: false,
        updatedAt = maxOf(structured?.updatedAt ?: 0L, latestCustomUpdate)
    )
}

internal fun SyncStatusRecordEntity.toDomain(): DocumentSyncRecord = DocumentSyncRecord(
    id = id,
    documentId = documentId,
    providerType = providerType,
    status = status,
    remoteFileId = remoteFileId,
    remoteRevision = remoteRevision,
    checksum = checksum,
    lastAttemptAt = lastAttemptAt,
    lastSyncedAt = lastSyncedAt,
    errorMessage = errorMessage
)

internal fun DocumentSyncRecord.toEntity(): SyncStatusRecordEntity = SyncStatusRecordEntity(
    id = id,
    documentId = documentId,
    providerType = providerType,
    status = status,
    remoteFileId = remoteFileId,
    remoteRevision = remoteRevision,
    checksum = checksum,
    lastAttemptAt = lastAttemptAt,
    lastSyncedAt = lastSyncedAt,
    errorMessage = errorMessage
)
