package com.doxiva.core.database.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.doxiva.core.database.entity.DocumentEntity
import com.doxiva.core.database.entity.DocumentGroupEntity
import com.doxiva.core.database.entity.DocumentGroupMappingEntity
import com.doxiva.core.database.entity.DocumentMetadataEntity
import com.doxiva.core.database.entity.DocumentPageEntity
import com.doxiva.core.database.entity.DocumentReminderEntity
import com.doxiva.core.database.entity.DocumentStructuredMetadataEntity
import com.doxiva.core.database.entity.FolderEntity
import com.doxiva.core.database.entity.RemoteFileMappingEntity
import com.doxiva.core.database.entity.StorageProviderEntity
import com.doxiva.core.database.entity.SyncLogEntity
import com.doxiva.core.database.entity.SyncStatusRecordEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DocumentDao {
    @Query("SELECT * FROM documents WHERE is_deleted = 0 ORDER BY updated_at DESC")
    suspend fun getAllActive(): List<DocumentEntity>

    @Query("SELECT * FROM documents WHERE is_deleted = 0 ORDER BY updated_at DESC")
    fun observeAll(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE is_deleted = 0 ORDER BY updated_at DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE is_deleted = 0 AND folder_id = :folderId ORDER BY updated_at DESC")
    fun observeByFolder(folderId: String): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE is_deleted = 0 AND folder_id IS NULL ORDER BY updated_at DESC")
    fun observeRootDocuments(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE is_deleted = 1 ORDER BY deleted_at DESC")
    fun observeDeleted(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE is_deleted = 0 AND is_favorite = 1 ORDER BY updated_at DESC")
    fun observeFavorites(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE id = :id")
    suspend fun getById(id: String): DocumentEntity?

    @Query("SELECT * FROM documents WHERE is_deleted = 0 AND content_hash = :contentHash")
    suspend fun findByContentHash(contentHash: String): List<DocumentEntity>

    @Query("SELECT COUNT(*) FROM documents WHERE is_deleted = 0")
    fun observeCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(document: DocumentEntity)

    @Query("UPDATE documents SET is_favorite = :isFavorite, updated_at = :updatedAt WHERE id = :id")
    suspend fun setFavorite(id: String, isFavorite: Boolean, updatedAt: Long)

    @Query("UPDATE documents SET name = :title, updated_at = :updatedAt WHERE id = :id")
    suspend fun rename(id: String, title: String, updatedAt: Long)

    @Query("UPDATE documents SET folder_id = :folderId, updated_at = :updatedAt WHERE id = :id")
    suspend fun moveToFolder(id: String, folderId: String?, updatedAt: Long)

    @Query("UPDATE documents SET folder_id = :newFolderId, updated_at = :updatedAt WHERE folder_id = :oldFolderId")
    suspend fun reassignFolder(oldFolderId: String, newFolderId: String?, updatedAt: Long)

    @Query("UPDATE documents SET is_archived = :isArchived, updated_at = :updatedAt WHERE id = :id")
    suspend fun setArchived(id: String, isArchived: Boolean, updatedAt: Long)

    @Query("UPDATE documents SET is_deleted = 1, deleted_at = :deletedAt, updated_at = :deletedAt WHERE id = :id")
    suspend fun softDelete(id: String, deletedAt: Long)

    @Query("UPDATE documents SET is_deleted = 0, deleted_at = NULL, updated_at = :updatedAt WHERE id = :id")
    suspend fun restore(id: String, updatedAt: Long)

    @Query("DELETE FROM documents WHERE id = :id")
    suspend fun hardDelete(id: String)
}

@Dao
interface DocumentPageDao {
    @Query("SELECT * FROM document_pages WHERE document_id = :documentId ORDER BY page_number ASC")
    fun observeByDocument(documentId: String): Flow<List<DocumentPageEntity>>

    @Query("SELECT * FROM document_pages WHERE document_id = :documentId ORDER BY page_number ASC")
    suspend fun getByDocument(documentId: String): List<DocumentPageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(pages: List<DocumentPageEntity>)

    @Query("DELETE FROM document_pages WHERE id = :pageId")
    suspend fun deleteById(pageId: String)

    @Query("DELETE FROM document_pages WHERE document_id = :documentId")
    suspend fun deleteByDocument(documentId: String)
}

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY name ASC")
    fun observeAll(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders WHERE parent_id IS NULL ORDER BY name ASC")
    fun observeRootFolders(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders WHERE parent_id = :parentId ORDER BY name ASC")
    fun observeChildren(parentId: String): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders WHERE id = :id")
    suspend fun getById(id: String): FolderEntity?

    @Query("SELECT COUNT(*) FROM folders")
    fun observeCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(folder: FolderEntity)

    @Query("UPDATE folders SET name = :name, updated_at = :updatedAt WHERE id = :id")
    suspend fun rename(id: String, name: String, updatedAt: Long)

    @Query("UPDATE folders SET parent_id = :newParentId, updated_at = :updatedAt WHERE parent_id = :oldParentId")
    suspend fun reassignParent(oldParentId: String, newParentId: String?, updatedAt: Long)

    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface DocumentMetadataDao {
    @Query("SELECT * FROM document_structured_metadata WHERE document_id = :documentId")
    suspend fun getStructured(documentId: String): DocumentStructuredMetadataEntity?

    @Query("SELECT * FROM document_structured_metadata WHERE document_id = :documentId")
    fun observeStructured(documentId: String): Flow<DocumentStructuredMetadataEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStructured(metadata: DocumentStructuredMetadataEntity)

    @Query("SELECT * FROM document_metadata WHERE document_id = :documentId ORDER BY key ASC")
    suspend fun getCustomFields(documentId: String): List<DocumentMetadataEntity>

    @Query("SELECT * FROM document_metadata WHERE document_id = :documentId ORDER BY key ASC")
    fun observeCustomFields(documentId: String): Flow<List<DocumentMetadataEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCustomFields(fields: List<DocumentMetadataEntity>)

    @Query("DELETE FROM document_metadata WHERE document_id = :documentId AND key = :key")
    suspend fun deleteCustomField(documentId: String, key: String)

    @Transaction
    suspend fun saveFullMetadata(
        structured: DocumentStructuredMetadataEntity,
        customFields: List<DocumentMetadataEntity>
    ) {
        upsertStructured(structured)
        if (customFields.isNotEmpty()) {
            upsertCustomFields(customFields)
        }
    }
}

data class DocumentGroupCountTuple(
    @Embedded val group: DocumentGroupEntity,
    val documentCount: Int
)

@Dao
interface DocumentGroupDao {
    @Query("SELECT * FROM document_groups ORDER BY name ASC")
    fun observeAllGroups(): Flow<List<DocumentGroupEntity>>

    @Query(
        """
        SELECT g.*, COUNT(d.id) AS documentCount
        FROM document_groups g
        LEFT JOIN document_group_mappings m ON g.id = m.group_id
        LEFT JOIN documents d ON m.document_id = d.id AND d.is_deleted = 0
        GROUP BY g.id
        ORDER BY g.name ASC
        """
    )
    fun observeGroupsWithCount(): Flow<List<DocumentGroupCountTuple>>

    @Query("SELECT * FROM document_groups WHERE id = :id")
    suspend fun getGroupById(id: String): DocumentGroupEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGroup(group: DocumentGroupEntity)

    @Query("UPDATE document_groups SET name = :name WHERE id = :id")
    suspend fun renameGroup(id: String, name: String)

    @Query("DELETE FROM document_groups WHERE id = :id")
    suspend fun deleteGroup(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addDocumentToGroup(mapping: DocumentGroupMappingEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addDocumentsToGroup(mappings: List<DocumentGroupMappingEntity>)

    @Query("DELETE FROM document_group_mappings WHERE group_id = :groupId AND document_id = :documentId")
    suspend fun removeDocumentFromGroup(groupId: String, documentId: String)

    @Query("DELETE FROM document_group_mappings WHERE document_id = :documentId")
    suspend fun removeAllGroupsForDocument(documentId: String)

    @Query(
        """
        SELECT d.* FROM documents d
        INNER JOIN document_group_mappings m ON d.id = m.document_id
        WHERE m.group_id = :groupId AND d.is_deleted = 0
        ORDER BY d.updated_at DESC
        """
    )
    fun observeDocumentsInGroup(groupId: String): Flow<List<DocumentEntity>>

    @Query(
        """
        SELECT g.* FROM document_groups g
        INNER JOIN document_group_mappings m ON g.id = m.group_id
        WHERE m.document_id = :documentId
        ORDER BY g.name ASC
        """
    )
    fun observeGroupsForDocument(documentId: String): Flow<List<DocumentGroupEntity>>

    @Query(
        """
        SELECT g.* FROM document_groups g
        INNER JOIN document_group_mappings m ON g.id = m.group_id
        WHERE m.document_id = :documentId
        ORDER BY g.name ASC
        """
    )
    suspend fun getGroupsForDocument(documentId: String): List<DocumentGroupEntity>

    @Query("SELECT document_id FROM document_group_mappings WHERE group_id = :groupId")
    suspend fun getDocumentIdsInGroup(groupId: String): List<String>
}

@Dao
interface StorageProviderDao {
    @Query("SELECT * FROM storage_providers ORDER BY is_default DESC, display_name ASC")
    fun observeAll(): Flow<List<StorageProviderEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(provider: StorageProviderEntity)
}

@Dao
interface SyncStatusDao {
    @Query("SELECT * FROM sync_status_records WHERE document_id = :documentId")
    suspend fun getByDocument(documentId: String): SyncStatusRecordEntity?

    @Query("SELECT * FROM sync_status_records ORDER BY last_attempt_at DESC")
    fun observeAll(): Flow<List<SyncStatusRecordEntity>>

    @Query("SELECT * FROM sync_status_records WHERE status = :status")
    suspend fun getByStatus(status: String): List<SyncStatusRecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: SyncStatusRecordEntity)
}

@Dao
interface SyncLogDao {
    @Query("SELECT * FROM sync_logs ORDER BY timestamp DESC LIMIT :limit")
    fun observeRecent(limit: Int = 50): Flow<List<SyncLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: SyncLogEntity)

    @Query("DELETE FROM sync_logs")
    suspend fun clear()
}

@Dao
interface SearchIndexDao {
    @Query("DELETE FROM document_search_index WHERE document_id = :documentId")
    suspend fun deleteByDocumentId(documentId: String)

    @Query("DELETE FROM document_search_index")
    suspend fun clearAll()

    @Query(
        """
        INSERT INTO document_search_index (
            document_id, title, filename, ocr_text, metadata_text,
            category, document_type, tags, reference_numbers,
            issuer_recipient, folder_name, group_names
        ) VALUES (
            :documentId, :title, :filename, :ocrText, :metadataText,
            :category, :documentType, :tags, :referenceNumbers,
            :issuerRecipient, :folderName, :groupNames
        )
        """
    )
    suspend fun insertRaw(
        documentId: String,
        title: String,
        filename: String,
        ocrText: String,
        metadataText: String,
        category: String,
        documentType: String,
        tags: String,
        referenceNumbers: String,
        issuerRecipient: String,
        folderName: String,
        groupNames: String
    )

    @Transaction
    suspend fun upsertIndexEntry(
        documentId: String,
        title: String,
        filename: String,
        ocrText: String,
        metadataText: String,
        category: String,
        documentType: String,
        tags: String,
        referenceNumbers: String,
        issuerRecipient: String,
        folderName: String,
        groupNames: String
    ) {
        deleteByDocumentId(documentId)
        insertRaw(
            documentId = documentId,
            title = title,
            filename = filename,
            ocrText = ocrText,
            metadataText = metadataText,
            category = category,
            documentType = documentType,
            tags = tags,
            referenceNumbers = referenceNumbers,
            issuerRecipient = issuerRecipient,
            folderName = folderName,
            groupNames = groupNames
        )
    }

    @Query("SELECT document_id FROM document_search_index WHERE document_search_index MATCH :ftsQuery")
    suspend fun matchDocumentIds(ftsQuery: String): List<String>
}

@Dao
interface DocumentReminderDao {
    @Query("SELECT * FROM document_reminders WHERE document_id = :documentId")
    fun observeByDocument(documentId: String): Flow<DocumentReminderEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(reminder: DocumentReminderEntity)

    @Query("DELETE FROM document_reminders WHERE document_id = :documentId")
    suspend fun deleteByDocument(documentId: String)
}

@Dao
interface RemoteFileMappingDao {
    @Query("SELECT * FROM remote_file_mappings WHERE local_reference = :localReference")
    suspend fun getByLocalReference(localReference: String): RemoteFileMappingEntity?

    @Query("SELECT * FROM remote_file_mappings WHERE document_id = :documentId")
    suspend fun getByDocumentId(documentId: String): List<RemoteFileMappingEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(mapping: RemoteFileMappingEntity)

    @Query("DELETE FROM remote_file_mappings WHERE local_reference = :localReference")
    suspend fun deleteByLocalReference(localReference: String)
}
