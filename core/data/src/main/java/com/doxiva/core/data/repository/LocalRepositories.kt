package com.doxiva.core.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.search.SearchIndexer
import com.doxiva.core.database.dao.DocumentDao
import com.doxiva.core.database.dao.DocumentGroupDao
import com.doxiva.core.database.dao.DocumentMetadataDao
import com.doxiva.core.database.dao.DocumentPageDao
import com.doxiva.core.database.dao.FolderDao
import com.doxiva.core.database.dao.SyncStatusDao
import com.doxiva.core.database.entity.DocumentGroupMappingEntity
import com.doxiva.core.database.entity.DocumentMetadataEntity
import com.doxiva.core.database.entity.DocumentStructuredMetadataEntity
import com.doxiva.core.model.Document
import com.doxiva.core.model.DocumentGroup
import com.doxiva.core.model.DocumentGroupWithCount
import com.doxiva.core.model.DocumentGroupingMode
import com.doxiva.core.model.DocumentMetadata
import com.doxiva.core.model.DocumentPage
import com.doxiva.core.model.DocumentSyncRecord
import com.doxiva.core.model.Folder
import com.doxiva.core.model.MetadataSource
import com.doxiva.core.model.ThemeMode
import com.doxiva.core.model.ViewDensity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.doxivaPreferences: DataStore<Preferences> by preferencesDataStore(name = "doxiva_preferences")

class LocalDocumentRepository(
    private val documentDao: DocumentDao,
    private val searchIndexer: SearchIndexer? = null
) : DocumentRepository {
    override fun observeAll(): Flow<List<Document>> =
        documentDao.observeAll().map { entities -> entities.map { it.toDomain() } }

    override fun observeRecent(limit: Int): Flow<List<Document>> =
        documentDao.observeRecent(limit).map { entities -> entities.map { it.toDomain() } }

    override fun observeByFolder(folderId: String): Flow<List<Document>> =
        documentDao.observeByFolder(folderId).map { entities -> entities.map { it.toDomain() } }

    override fun observeRootDocuments(): Flow<List<Document>> =
        documentDao.observeRootDocuments().map { entities -> entities.map { it.toDomain() } }

    override fun observeDeleted(): Flow<List<Document>> =
        documentDao.observeDeleted().map { entities -> entities.map { it.toDomain() } }

    override fun observeFavorites(): Flow<List<Document>> =
        documentDao.observeFavorites().map { entities -> entities.map { it.toDomain() } }

    override fun observeCount(): Flow<Int> = documentDao.observeCount()

    override suspend fun getById(id: String): AppResult<Document> = runCatching {
        documentDao.getById(id)?.toDomain()
    }.fold(
        onSuccess = { doc ->
            if (doc != null) AppResult.Success(doc)
            else AppResult.Error(AppError.NotFound("Document $id not found"))
        },
        onFailure = { AppResult.Error(AppError.Database("Failed to load document", it)) }
    )

    override suspend fun findByContentHash(contentHash: String): AppResult<List<Document>> = runCatching {
        documentDao.findByContentHash(contentHash).map { it.toDomain() }
    }.fold(
        onSuccess = { AppResult.Success(it) },
        onFailure = { AppResult.Error(AppError.Database("Duplicate check failed", it)) }
    )

    override suspend fun emptyTrash(): AppResult<Int> = runCatching {
        val trashed = documentDao.observeDeleted().firstOrNull() ?: emptyList()
        trashed.forEach { documentDao.hardDelete(it.id) }
        trashed.size
    }.fold(
        onSuccess = { AppResult.Success(it) },
        onFailure = { AppResult.Error(AppError.Database("Failed to empty trash", it)) }
    )

    override suspend fun save(document: Document): AppResult<Document> = runCatching {
        if (document.title.isBlank()) {
            return AppResult.Error(AppError.Validation("Document title cannot be blank"))
        }
        documentDao.upsert(document.toEntity())
        searchIndexer?.indexDocument(document.id)
        document
    }.fold(
        onSuccess = { AppResult.Success(it) },
        onFailure = { AppResult.Error(AppError.Database("Failed to save document", it)) }
    )

    override suspend fun rename(id: String, newTitle: String): AppResult<Unit> {
        val trimmed = newTitle.trim()
        if (trimmed.isEmpty()) {
            return AppResult.Error(AppError.Validation("Document title cannot be blank"))
        }
        return runCatching {
            documentDao.rename(id, trimmed, System.currentTimeMillis())
            searchIndexer?.indexDocument(id)
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { AppResult.Error(AppError.Database("Failed to rename document", it)) }
        )
    }

    override suspend fun moveToFolder(id: String, folderId: String?): AppResult<Unit> = runCatching {
        documentDao.moveToFolder(id, folderId, System.currentTimeMillis())
        searchIndexer?.indexDocument(id)
    }.fold(
        onSuccess = { AppResult.Success(Unit) },
        onFailure = { AppResult.Error(AppError.Database("Failed to move document", it)) }
    )

    override suspend fun setFavorite(id: String, isFavorite: Boolean): AppResult<Unit> = runCatching {
        documentDao.setFavorite(id, isFavorite, System.currentTimeMillis())
    }.fold(
        onSuccess = { AppResult.Success(Unit) },
        onFailure = { AppResult.Error(AppError.Database("Failed to update favorite status", it)) }
    )

    override suspend fun setArchived(id: String, isArchived: Boolean): AppResult<Unit> = runCatching {
        documentDao.setArchived(id, isArchived, System.currentTimeMillis())
    }.fold(
        onSuccess = { AppResult.Success(Unit) },
        onFailure = { AppResult.Error(AppError.Database("Failed to update archive status", it)) }
    )

    override suspend fun softDelete(id: String): AppResult<Unit> = runCatching {
        documentDao.softDelete(id, System.currentTimeMillis())
        searchIndexer?.removeDocumentFromIndex(id)
    }.fold(
        onSuccess = { AppResult.Success(Unit) },
        onFailure = { AppResult.Error(AppError.Database("Failed to delete document", it)) }
    )

    override suspend fun restore(id: String): AppResult<Unit> = runCatching {
        documentDao.restore(id, System.currentTimeMillis())
        searchIndexer?.indexDocument(id)
    }.fold(
        onSuccess = { AppResult.Success(Unit) },
        onFailure = { AppResult.Error(AppError.Database("Failed to restore document", it)) }
    )

    override suspend fun hardDelete(id: String): AppResult<Unit> = runCatching {
        documentDao.hardDelete(id)
        searchIndexer?.removeDocumentFromIndex(id)
    }.fold(
        onSuccess = { AppResult.Success(Unit) },
        onFailure = { AppResult.Error(AppError.Database("Failed to permanently delete document", it)) }
    )
}

class LocalDocumentPageRepository(
    private val pageDao: DocumentPageDao
) : DocumentPageRepository {
    override fun observeByDocument(documentId: String): Flow<List<DocumentPage>> =
        pageDao.observeByDocument(documentId).map { list -> list.map { it.toDomain() } }

    override suspend fun getByDocument(documentId: String): AppResult<List<DocumentPage>> = runCatching {
        pageDao.getByDocument(documentId).map { it.toDomain() }
    }.fold(
        onSuccess = { AppResult.Success(it) },
        onFailure = { AppResult.Error(AppError.Database("Failed to load document pages", it)) }
    )

    override suspend fun savePages(documentId: String, pages: List<DocumentPage>): AppResult<Unit> = runCatching {
        val entities = pages.map { it.copy(documentId = documentId).toEntity() }
        pageDao.upsertAll(entities)
    }.fold(
        onSuccess = { AppResult.Success(Unit) },
        onFailure = { AppResult.Error(AppError.Database("Failed to save document pages", it)) }
    )

    override suspend fun deletePage(pageId: String): AppResult<Unit> = runCatching {
        pageDao.deleteById(pageId)
    }.fold(
        onSuccess = { AppResult.Success(Unit) },
        onFailure = { AppResult.Error(AppError.Database("Failed to delete page", it)) }
    )
}

class LocalFolderRepository(
    private val folderDao: FolderDao
) : FolderRepository {
    override fun observeAll(): Flow<List<Folder>> =
        folderDao.observeAll().map { entities -> entities.map { it.toDomain() } }

    override fun observeRootFolders(): Flow<List<Folder>> =
        folderDao.observeRootFolders().map { entities -> entities.map { it.toDomain() } }

    override fun observeChildren(parentId: String): Flow<List<Folder>> =
        folderDao.observeChildren(parentId).map { entities -> entities.map { it.toDomain() } }

    override fun observeCount(): Flow<Int> = folderDao.observeCount()

    override suspend fun getById(id: String): AppResult<Folder> = runCatching {
        folderDao.getById(id)?.toDomain()
    }.fold(
        onSuccess = { folder ->
            if (folder != null) AppResult.Success(folder)
            else AppResult.Error(AppError.NotFound("Folder $id not found"))
        },
        onFailure = { AppResult.Error(AppError.Database("Failed to load folder", it)) }
    )

    override suspend fun save(folder: Folder): AppResult<Folder> {
        if (folder.name.isBlank()) {
            return AppResult.Error(AppError.Validation("Folder name cannot be blank"))
        }
        if (folder.parentId == folder.id) {
            return AppResult.Error(AppError.Validation("Folder cannot be its own parent"))
        }
        if (folder.parentId != null && wouldCreateCycle(folder.id, folder.parentId!!)) {
            return AppResult.Error(AppError.Validation("Folder hierarchy cannot contain cycles"))
        }
        return runCatching {
            folderDao.upsert(folder.toEntity())
            folder
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(AppError.Database("Failed to save folder", it)) }
        )
    }

    override suspend fun rename(folderId: String, newName: String): AppResult<Unit> {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) {
            return AppResult.Error(AppError.Validation("Folder name cannot be blank"))
        }
        return runCatching {
            folderDao.rename(folderId, trimmed, System.currentTimeMillis())
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { AppResult.Error(AppError.Database("Failed to rename folder", it)) }
        )
    }

    override suspend fun moveFolder(folderId: String, newParentId: String?): AppResult<Unit> {
        val existing = folderDao.getById(folderId)
            ?: return AppResult.Error(AppError.NotFound("Folder $folderId not found"))
        if (newParentId == folderId) {
            return AppResult.Error(AppError.Validation("Folder cannot be moved into itself"))
        }
        if (newParentId != null && wouldCreateCycle(folderId, newParentId)) {
            return AppResult.Error(AppError.Validation("Move would create a folder cycle"))
        }
        return runCatching {
            folderDao.upsert(
                existing.copy(
                    parentId = newParentId,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { AppResult.Error(AppError.Database("Failed to move folder", it)) }
        )
    }

    override suspend fun delete(folderId: String): AppResult<Unit> = runCatching {
        folderDao.deleteById(folderId)
    }.fold(
        onSuccess = { AppResult.Success(Unit) },
        onFailure = { AppResult.Error(AppError.Database("Failed to delete folder", it)) }
    )

    private suspend fun wouldCreateCycle(folderId: String, candidateParentId: String): Boolean {
        var currentId: String? = candidateParentId
        val visited = mutableSetOf<String>()
        while (currentId != null) {
            if (currentId == folderId) return true
            if (!visited.add(currentId)) return true
            currentId = folderDao.getById(currentId)?.parentId
        }
        return false
    }
}

class LocalDocumentMetadataRepository(
    private val metadataDao: DocumentMetadataDao,
    private val searchIndexer: SearchIndexer? = null
) : DocumentMetadataRepository {
    override fun observeMetadata(documentId: String): Flow<DocumentMetadata?> =
        combine(
            metadataDao.observeStructured(documentId),
            metadataDao.observeCustomFields(documentId)
        ) { structured, custom ->
            toDomainMetadata(structured, custom, documentId)
        }

    override suspend fun getMetadata(documentId: String): AppResult<DocumentMetadata?> = runCatching {
        val structured = metadataDao.getStructured(documentId)
        val custom = metadataDao.getCustomFields(documentId)
        toDomainMetadata(structured, custom, documentId)
    }.fold(
        onSuccess = { AppResult.Success(it) },
        onFailure = { AppResult.Error(AppError.Database("Failed to load metadata", it)) }
    )

    override suspend fun saveMetadata(metadata: DocumentMetadata): AppResult<Unit> = runCatching {
        val now = metadata.updatedAt
        val structured = DocumentStructuredMetadataEntity(
            documentId = metadata.documentId,
            title = metadata.title,
            category = metadata.category,
            documentDate = metadata.documentDate,
            issuer = metadata.issuer,
            recipient = metadata.recipient,
            referenceNumber = metadata.referenceNumber,
            accountOrPolicyNumber = metadata.accountOrPolicyNumber,
            expiryDate = metadata.expiryDate,
            tags = metadata.tags,
            ocrText = metadata.ocrText,
            confidenceScore = metadata.confidenceScore,
            metadataSource = metadata.metadataSource.name,
            isUserVerified = metadata.isUserVerified,
            updatedAt = now
        )
        val existing = metadataDao.getCustomFields(metadata.documentId).associateBy { it.key }
        val customEntities = metadata.customFields.map { (k, v) ->
            DocumentMetadataEntity(
                id = existing[k]?.id ?: UUID.randomUUID().toString(),
                documentId = metadata.documentId,
                key = k,
                value = v,
                valueType = existing[k]?.valueType ?: "TEXT",
                updatedAt = now
            )
        }
        metadataDao.saveFullMetadata(structured, customEntities)
        searchIndexer?.indexDocument(metadata.documentId)
    }.fold(
        onSuccess = { AppResult.Success(Unit) },
        onFailure = { AppResult.Error(AppError.Database("Failed to save metadata", it)) }
    )

    override suspend fun saveAutoExtractedMetadata(extracted: DocumentMetadata): AppResult<DocumentMetadata> {
        val currentResult = getMetadata(extracted.documentId)
        val existing = (currentResult as? AppResult.Success)?.data
        val merged = if (existing != null && existing.isUserVerified) {
            // Never silently overwrite user-confirmed values; only update OCR text and fill blank fields.
            existing.copy(
                title = existing.title?.takeIf { it.isNotBlank() } ?: extracted.title,
                category = existing.category?.takeIf { it.isNotBlank() } ?: extracted.category,
                documentDate = existing.documentDate ?: extracted.documentDate,
                issuer = existing.issuer?.takeIf { it.isNotBlank() } ?: extracted.issuer,
                recipient = existing.recipient?.takeIf { it.isNotBlank() } ?: extracted.recipient,
                referenceNumber = existing.referenceNumber?.takeIf { it.isNotBlank() } ?: extracted.referenceNumber,
                accountOrPolicyNumber = existing.accountOrPolicyNumber?.takeIf { it.isNotBlank() }
                    ?: extracted.accountOrPolicyNumber,
                expiryDate = existing.expiryDate ?: extracted.expiryDate,
                tags = existing.tags.ifEmpty { extracted.tags },
                ocrText = extracted.ocrText ?: existing.ocrText,
                updatedAt = extracted.updatedAt
            )
        } else {
            extracted.copy(
                metadataSource = MetadataSource.AUTO_GENERATED,
                isUserVerified = false
            )
        }

        val saved = saveMetadata(merged)
        return when (saved) {
            is AppResult.Success -> AppResult.Success(merged)
            is AppResult.Error -> saved
        }
    }

    override suspend fun setCustomField(
        documentId: String,
        key: String,
        value: String,
        valueType: String
    ): AppResult<Unit> {
        if (key.isBlank()) {
            return AppResult.Error(AppError.Validation("Metadata key cannot be blank"))
        }
        return runCatching {
            val existing = metadataDao.getCustomFields(documentId).firstOrNull { it.key == key }
            metadataDao.upsertCustomFields(
                listOf(
                    DocumentMetadataEntity(
                        id = existing?.id ?: UUID.randomUUID().toString(),
                        documentId = documentId,
                        key = key,
                        value = value,
                        valueType = valueType,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            )
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { AppResult.Error(AppError.Database("Failed to save custom metadata", it)) }
        )
    }

    override suspend fun removeCustomField(documentId: String, key: String): AppResult<Unit> = runCatching {
        metadataDao.deleteCustomField(documentId, key)
    }.fold(
        onSuccess = { AppResult.Success(Unit) },
        onFailure = { AppResult.Error(AppError.Database("Failed to delete custom metadata", it)) }
    )
}

class LocalDocumentGroupRepository(
    private val groupDao: DocumentGroupDao
) : DocumentGroupRepository {
    override fun observeAllGroups(): Flow<List<DocumentGroup>> =
        groupDao.observeAllGroups().map { list -> list.map { it.toDomain() } }

    override fun observeGroupsWithCount(): Flow<List<DocumentGroupWithCount>> =
        groupDao.observeGroupsWithCount().map { list ->
            list.map { tuple ->
                DocumentGroupWithCount(
                    group = tuple.group.toDomain(),
                    documentCount = tuple.documentCount
                )
            }
        }

    override fun observeDocumentsInGroup(groupId: String): Flow<List<Document>> =
        groupDao.observeDocumentsInGroup(groupId).map { list -> list.map { it.toDomain() } }

    override fun observeGroupsForDocument(documentId: String): Flow<List<DocumentGroup>> =
        groupDao.observeGroupsForDocument(documentId).map { list -> list.map { it.toDomain() } }

    override suspend fun saveGroup(group: DocumentGroup): AppResult<DocumentGroup> {
        val trimmed = group.name.trim()
        if (trimmed.isEmpty()) {
            return AppResult.Error(AppError.Validation("Group name cannot be blank"))
        }
        val normalized = group.copy(name = trimmed)
        return runCatching {
            groupDao.upsertGroup(normalized.toEntity())
            normalized
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(AppError.Database("Failed to save group", it)) }
        )
    }

    override suspend fun renameGroup(groupId: String, newName: String): AppResult<Unit> {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) {
            return AppResult.Error(AppError.Validation("Group name cannot be blank"))
        }
        return runCatching {
            groupDao.renameGroup(groupId, trimmed)
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { AppResult.Error(AppError.Database("Failed to rename group", it)) }
        )
    }

    override suspend fun deleteGroup(groupId: String): AppResult<Unit> = runCatching {
        groupDao.deleteGroup(groupId)
    }.fold(
        onSuccess = { AppResult.Success(Unit) },
        onFailure = { AppResult.Error(AppError.Database("Failed to delete group", it)) }
    )

    override suspend fun addDocumentToGroup(groupId: String, documentId: String): AppResult<Unit> = runCatching {
        groupDao.addDocumentToGroup(
            DocumentGroupMappingEntity(
                groupId = groupId,
                documentId = documentId,
                addedAt = System.currentTimeMillis()
            )
        )
    }.fold(
        onSuccess = { AppResult.Success(Unit) },
        onFailure = { AppResult.Error(AppError.Database("Failed to add document to group", it)) }
    )

    override suspend fun addDocumentsToGroup(groupId: String, documentIds: Set<String>): AppResult<Unit> {
        if (documentIds.isEmpty()) return AppResult.Success(Unit)
        val now = System.currentTimeMillis()
        return runCatching {
            groupDao.addDocumentsToGroup(
                documentIds.map { docId ->
                    DocumentGroupMappingEntity(
                        groupId = groupId,
                        documentId = docId,
                        addedAt = now
                    )
                }
            )
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { AppResult.Error(AppError.Database("Failed to assign documents to group", it)) }
        )
    }

    override suspend fun removeDocumentFromGroup(groupId: String, documentId: String): AppResult<Unit> = runCatching {
        groupDao.removeDocumentFromGroup(groupId, documentId)
    }.fold(
        onSuccess = { AppResult.Success(Unit) },
        onFailure = { AppResult.Error(AppError.Database("Failed to remove document from group", it)) }
    )

    override suspend fun setGroupsForDocument(documentId: String, groupIds: Set<String>): AppResult<Unit> {
        val now = System.currentTimeMillis()
        return runCatching {
            groupDao.removeAllGroupsForDocument(documentId)
            if (groupIds.isNotEmpty()) {
                groupDao.addDocumentsToGroup(
                    groupIds.map { gId ->
                        DocumentGroupMappingEntity(
                            groupId = gId,
                            documentId = documentId,
                            addedAt = now
                        )
                    }
                )
            }
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { AppResult.Error(AppError.Database("Failed to update document groups", it)) }
        )
    }
}

class LocalSyncStatusRepository(
    private val syncStatusDao: SyncStatusDao
) : SyncStatusRepository {
    override suspend fun getByDocument(documentId: String): AppResult<DocumentSyncRecord?> = runCatching {
        syncStatusDao.getByDocument(documentId)?.toDomain()
    }.fold(
        onSuccess = { AppResult.Success(it) },
        onFailure = { AppResult.Error(AppError.Database("Failed to load sync status", it)) }
    )

    override suspend fun save(record: DocumentSyncRecord): AppResult<Unit> = runCatching {
        syncStatusDao.upsert(record.toEntity())
    }.fold(
        onSuccess = { AppResult.Success(Unit) },
        onFailure = { AppResult.Error(AppError.Database("Failed to save sync status", it)) }
    )
}

class DataStoreUserPreferencesRepository(
    private val context: Context
) : UserPreferencesRepository {

    private object Keys {
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val AUTO_SYNC_ENABLED = booleanPreferencesKey("auto_sync_enabled")
        val VIEW_DENSITY = stringPreferencesKey("view_density")
        val GROUPING_MODE = stringPreferencesKey("grouping_mode")
        val WATERMARK_ON_SHARE_ENABLED = booleanPreferencesKey("watermark_on_share_enabled")
        val WATERMARK_TEXT = stringPreferencesKey("watermark_text")
        val BACKUP_FOLDER_URI = stringPreferencesKey("backup_folder_uri")
    }

    override val onboardingCompleted: Flow<Boolean> =
        context.doxivaPreferences.data.map { prefs ->
            prefs[Keys.ONBOARDING_COMPLETED] ?: false
        }

    override val themeMode: Flow<ThemeMode> =
        context.doxivaPreferences.data.map { prefs ->
            val raw = prefs[Keys.THEME_MODE]
            runCatching { if (raw != null) ThemeMode.valueOf(raw) else ThemeMode.SYSTEM }
                .getOrDefault(ThemeMode.SYSTEM)
        }

    override val autoSyncEnabled: Flow<Boolean> =
        context.doxivaPreferences.data.map { prefs ->
            prefs[Keys.AUTO_SYNC_ENABLED] ?: false
        }

    override val viewDensity: Flow<ViewDensity> =
        context.doxivaPreferences.data.map { prefs ->
            val raw = prefs[Keys.VIEW_DENSITY]
            runCatching { if (raw != null) ViewDensity.valueOf(raw) else ViewDensity.COMPACT_LIST }
                .getOrDefault(ViewDensity.COMPACT_LIST)
        }

    override val groupingMode: Flow<DocumentGroupingMode> =
        context.doxivaPreferences.data.map { prefs ->
            val raw = prefs[Keys.GROUPING_MODE]
            runCatching { if (raw != null) DocumentGroupingMode.valueOf(raw) else DocumentGroupingMode.NONE }
                .getOrDefault(DocumentGroupingMode.NONE)
        }

    override val watermarkOnShareEnabled: Flow<Boolean> =
        context.doxivaPreferences.data.map { prefs ->
            prefs[Keys.WATERMARK_ON_SHARE_ENABLED] ?: false
        }

    override val watermarkText: Flow<String> =
        context.doxivaPreferences.data.map { prefs ->
            prefs[Keys.WATERMARK_TEXT]?.takeIf { it.isNotBlank() } ?: DEFAULT_WATERMARK_TEXT
        }

    override val backupFolderUri: Flow<String?> =
        context.doxivaPreferences.data.map { prefs ->
            prefs[Keys.BACKUP_FOLDER_URI]?.takeIf { it.isNotBlank() }
        }

    override suspend fun setOnboardingCompleted(completed: Boolean) {
        context.doxivaPreferences.edit { prefs ->
            prefs[Keys.ONBOARDING_COMPLETED] = completed
        }
    }

    override suspend fun setThemeMode(mode: ThemeMode) {
        context.doxivaPreferences.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.name
        }
    }

    override suspend fun setAutoSyncEnabled(enabled: Boolean) {
        context.doxivaPreferences.edit { prefs ->
            prefs[Keys.AUTO_SYNC_ENABLED] = enabled
        }
    }

    override suspend fun setViewDensity(density: ViewDensity) {
        context.doxivaPreferences.edit { prefs ->
            prefs[Keys.VIEW_DENSITY] = density.name
        }
    }

    override suspend fun setGroupingMode(mode: DocumentGroupingMode) {
        context.doxivaPreferences.edit { prefs ->
            prefs[Keys.GROUPING_MODE] = mode.name
        }
    }

    override suspend fun setWatermarkOnShareEnabled(enabled: Boolean) {
        context.doxivaPreferences.edit { prefs ->
            prefs[Keys.WATERMARK_ON_SHARE_ENABLED] = enabled
        }
    }

    override suspend fun setWatermarkText(text: String) {
        context.doxivaPreferences.edit { prefs ->
            prefs[Keys.WATERMARK_TEXT] = text.trim().ifEmpty { DEFAULT_WATERMARK_TEXT }
        }
    }

    override suspend fun setBackupFolderUri(uri: String?) {
        context.doxivaPreferences.edit { prefs ->
            if (uri.isNullOrBlank()) {
                prefs.remove(Keys.BACKUP_FOLDER_URI)
            } else {
                prefs[Keys.BACKUP_FOLDER_URI] = uri
            }
        }
    }

    companion object {
        const val DEFAULT_WATERMARK_TEXT = "For verification only"
    }
}
