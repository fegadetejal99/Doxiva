package com.doxiva.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey
import com.doxiva.core.model.OcrStatus
import com.doxiva.core.model.StorageProvider
import com.doxiva.core.model.SyncStatus

@Entity(
    tableName = "folders",
    foreignKeys = [
        ForeignKey(
            entity = FolderEntity::class,
            parentColumns = ["id"],
            childColumns = ["parent_id"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["parent_id"]),
        Index(value = ["name"])
    ]
)
data class FolderEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    @ColumnInfo(name = "parent_id")
    val parentId: String? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)

@Entity(
    tableName = "documents",
    foreignKeys = [
        ForeignKey(
            entity = FolderEntity::class,
            parentColumns = ["id"],
            childColumns = ["folder_id"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["folder_id"]),
        Index(value = ["updated_at"]),
        Index(value = ["created_at"]),
        Index(value = ["sync_status"]),
        Index(value = ["is_deleted"]),
        Index(value = ["is_favorite"]),
        Index(value = ["content_hash"])
    ]
)
data class DocumentEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "name")
    val title: String,
    @ColumnInfo(name = "document_type")
    val documentType: String = "scan",
    val category: String? = null,
    val description: String? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
    @ColumnInfo(name = "scanned_at")
    val scannedAt: Long? = null,
    @ColumnInfo(name = "document_date")
    val documentDate: Long? = null,
    @ColumnInfo(name = "folder_id")
    val folderId: String? = null,
    @ColumnInfo(name = "is_favorite", defaultValue = "0")
    val isFavorite: Boolean = false,
    @ColumnInfo(name = "is_archived", defaultValue = "0")
    val isArchived: Boolean = false,
    @ColumnInfo(name = "is_deleted", defaultValue = "0")
    val isDeleted: Boolean = false,
    @ColumnInfo(name = "deleted_at")
    val deletedAt: Long? = null,
    @ColumnInfo(name = "page_count")
    val pageCount: Int = 0,
    val tags: List<String> = emptyList(),
    @ColumnInfo(name = "ocr_status")
    val ocrStatus: OcrStatus = OcrStatus.NOT_STARTED,
    @ColumnInfo(name = "storage_provider")
    val storageProvider: StorageProvider = StorageProvider.LOCAL,
    @ColumnInfo(name = "storage_reference")
    val storageReference: String? = null,
    @ColumnInfo(name = "content_hash")
    val contentHash: String? = null,
    @ColumnInfo(name = "sync_status")
    val syncStatus: SyncStatus = SyncStatus.LOCAL_ONLY,
    @ColumnInfo(name = "last_synced_at")
    val lastSyncedAt: Long? = null
)

@Entity(
    tableName = "document_pages",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["document_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["document_id"]),
        Index(value = ["document_id", "page_number"], unique = true)
    ]
)
data class DocumentPageEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "document_id")
    val documentId: String,
    @ColumnInfo(name = "page_number")
    val pageOrder: Int,
    @ColumnInfo(name = "storage_provider")
    val storageProvider: StorageProvider = StorageProvider.LOCAL,
    @ColumnInfo(name = "original_storage_reference")
    val originalImagePath: String? = null,
    @ColumnInfo(name = "enhanced_storage_reference")
    val processedImagePath: String? = null,
    @ColumnInfo(name = "width_px")
    val widthPx: Int? = null,
    @ColumnInfo(name = "height_px")
    val heightPx: Int? = null,
    @ColumnInfo(name = "rotation_degrees", defaultValue = "0")
    val rotationDegrees: Int = 0,
    @ColumnInfo(name = "processing_settings_json")
    val processingSettingsJson: String? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long
)

@Entity(
    tableName = "document_structured_metadata",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["document_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["expiry_date"]),
        Index(value = ["issuer"]),
        Index(value = ["document_date"])
    ]
)
data class DocumentStructuredMetadataEntity(
    @PrimaryKey
    @ColumnInfo(name = "document_id")
    val documentId: String,
    val title: String? = null,
    val category: String? = null,
    @ColumnInfo(name = "document_date")
    val documentDate: Long? = null,
    val issuer: String? = null,
    val recipient: String? = null,
    @ColumnInfo(name = "reference_number")
    val referenceNumber: String? = null,
    @ColumnInfo(name = "account_or_policy_number")
    val accountOrPolicyNumber: String? = null,
    @ColumnInfo(name = "expiry_date")
    val expiryDate: Long? = null,
    val tags: List<String> = emptyList(),
    @ColumnInfo(name = "ocr_text")
    val ocrText: String? = null,
    @ColumnInfo(name = "confidence_score")
    val confidenceScore: Float? = null,
    @ColumnInfo(name = "metadata_source", defaultValue = "AUTO_GENERATED")
    val metadataSource: String = "AUTO_GENERATED",
    @ColumnInfo(name = "is_user_verified", defaultValue = "0")
    val isUserVerified: Boolean = false,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)

@Entity(
    tableName = "document_metadata",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["document_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["document_id"]),
        Index(value = ["document_id", "key"], unique = true)
    ]
)
data class DocumentMetadataEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "document_id")
    val documentId: String,
    val key: String,
    val value: String,
    @ColumnInfo(name = "value_type")
    val valueType: String = "TEXT",
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)

@Entity(
    tableName = "document_groups",
    indices = [
        Index(value = ["name"], unique = true)
    ]
)
data class DocumentGroupEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val description: String? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long
)

@Entity(
    tableName = "document_group_mappings",
    primaryKeys = ["group_id", "document_id"],
    foreignKeys = [
        ForeignKey(
            entity = DocumentGroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["group_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["document_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["document_id"])
    ]
)
data class DocumentGroupMappingEntity(
    @ColumnInfo(name = "group_id")
    val groupId: String,
    @ColumnInfo(name = "document_id")
    val documentId: String,
    @ColumnInfo(name = "added_at")
    val addedAt: Long
)

@Entity(tableName = "storage_providers")
data class StorageProviderEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "provider_type")
    val providerType: StorageProvider,
    @ColumnInfo(name = "display_name")
    val displayName: String,
    @ColumnInfo(name = "is_enabled")
    val isEnabled: Boolean = true,
    @ColumnInfo(name = "is_default")
    val isDefault: Boolean = false,
    @ColumnInfo(name = "created_at")
    val createdAt: Long
)

@Entity(
    tableName = "sync_status_records",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["document_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["document_id"], unique = true),
        Index(value = ["status"])
    ]
)
data class SyncStatusRecordEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "document_id")
    val documentId: String,
    @ColumnInfo(name = "provider_type")
    val providerType: StorageProvider,
    val status: SyncStatus,
    @ColumnInfo(name = "remote_file_id")
    val remoteFileId: String? = null,
    @ColumnInfo(name = "remote_revision")
    val remoteRevision: String? = null,
    val checksum: String? = null,
    @ColumnInfo(name = "last_attempt_at")
    val lastAttemptAt: Long? = null,
    @ColumnInfo(name = "last_synced_at")
    val lastSyncedAt: Long? = null,
    @ColumnInfo(name = "error_message")
    val errorMessage: String? = null
)

@Entity(
    tableName = "remote_file_mappings",
    indices = [
        Index(value = ["document_id"]),
        Index(value = ["remote_file_id"])
    ]
)
data class RemoteFileMappingEntity(
    @PrimaryKey
    @ColumnInfo(name = "local_reference")
    val localReference: String,
    @ColumnInfo(name = "document_id")
    val documentId: String? = null,
    @ColumnInfo(name = "page_id")
    val pageId: String? = null,
    @ColumnInfo(name = "provider_type")
    val providerType: StorageProvider,
    @ColumnInfo(name = "remote_file_id")
    val remoteFileId: String,
    @ColumnInfo(name = "remote_parent_id")
    val remoteParentId: String? = null,
    @ColumnInfo(name = "remote_revision")
    val remoteRevision: String? = null,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)

@Entity(
    tableName = "sync_logs",
    indices = [Index(value = ["timestamp"])]
)
data class SyncLogEntity(
    @PrimaryKey
    val id: String,
    val timestamp: Long,
    @ColumnInfo(name = "document_id")
    val documentId: String? = null,
    val action: String,
    val status: String,
    val message: String
)

@Fts4
@Entity(tableName = "document_search_index")
data class DocumentSearchIndexEntity(
    @ColumnInfo(name = "document_id")
    val documentId: String,
    val title: String,
    val filename: String,
    @ColumnInfo(name = "ocr_text")
    val ocrText: String,
    @ColumnInfo(name = "metadata_text")
    val metadataText: String,
    val category: String,
    @ColumnInfo(name = "document_type")
    val documentType: String,
    val tags: String,
    @ColumnInfo(name = "reference_numbers")
    val referenceNumbers: String,
    @ColumnInfo(name = "issuer_recipient")
    val issuerRecipient: String,
    @ColumnInfo(name = "folder_name")
    val folderName: String,
    @ColumnInfo(name = "group_names")
    val groupNames: String
)

@Entity(
    tableName = "document_reminders",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["document_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["document_id"], unique = true),
        Index(value = ["trigger_at"])
    ]
)
data class DocumentReminderEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "document_id")
    val documentId: String,
    val title: String,
    @ColumnInfo(name = "trigger_at")
    val triggerAt: Long,
    @ColumnInfo(name = "created_at")
    val createdAt: Long
)
