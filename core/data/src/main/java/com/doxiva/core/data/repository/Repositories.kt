package com.doxiva.core.data.repository

import com.doxiva.core.common.AppResult
import com.doxiva.core.model.Document
import com.doxiva.core.model.DocumentGroup
import com.doxiva.core.model.DocumentGroupWithCount
import com.doxiva.core.model.DocumentGroupingMode
import com.doxiva.core.model.DocumentMetadata
import com.doxiva.core.model.DocumentPage
import com.doxiva.core.model.DocumentSyncRecord
import com.doxiva.core.model.Folder
import com.doxiva.core.model.ThemeMode
import com.doxiva.core.model.ViewDensity
import kotlinx.coroutines.flow.Flow

interface DocumentRepository {
    fun observeAll(): Flow<List<Document>>
    fun observeRecent(limit: Int = 10): Flow<List<Document>>
    fun observeByFolder(folderId: String): Flow<List<Document>>
    fun observeRootDocuments(): Flow<List<Document>>
    fun observeDeleted(): Flow<List<Document>>
    fun observeFavorites(): Flow<List<Document>>
    fun observeCount(): Flow<Int>
    suspend fun getById(id: String): AppResult<Document>
    suspend fun findByContentHash(contentHash: String): AppResult<List<Document>>
    suspend fun save(document: Document): AppResult<Document>
    suspend fun emptyTrash(): AppResult<Int>
    suspend fun rename(id: String, newTitle: String): AppResult<Unit>
    suspend fun moveToFolder(id: String, folderId: String?): AppResult<Unit>
    suspend fun setFavorite(id: String, isFavorite: Boolean): AppResult<Unit>
    suspend fun setArchived(id: String, isArchived: Boolean): AppResult<Unit>
    suspend fun softDelete(id: String): AppResult<Unit>
    suspend fun restore(id: String): AppResult<Unit>
    suspend fun hardDelete(id: String): AppResult<Unit>
}

interface DocumentPageRepository {
    fun observeByDocument(documentId: String): Flow<List<DocumentPage>>
    suspend fun getByDocument(documentId: String): AppResult<List<DocumentPage>>
    suspend fun savePages(documentId: String, pages: List<DocumentPage>): AppResult<Unit>
    suspend fun deletePage(pageId: String): AppResult<Unit>
}

interface FolderRepository {
    fun observeAll(): Flow<List<Folder>>
    fun observeRootFolders(): Flow<List<Folder>>
    fun observeChildren(parentId: String): Flow<List<Folder>>
    fun observeCount(): Flow<Int>
    suspend fun getById(id: String): AppResult<Folder>
    suspend fun save(folder: Folder): AppResult<Folder>
    suspend fun rename(folderId: String, newName: String): AppResult<Unit>
    suspend fun moveFolder(folderId: String, newParentId: String?): AppResult<Unit>
    suspend fun delete(folderId: String): AppResult<Unit>
}

interface DocumentMetadataRepository {
    fun observeMetadata(documentId: String): Flow<DocumentMetadata?>
    suspend fun getMetadata(documentId: String): AppResult<DocumentMetadata?>
    suspend fun saveMetadata(metadata: DocumentMetadata): AppResult<Unit>
    suspend fun saveAutoExtractedMetadata(extracted: DocumentMetadata): AppResult<DocumentMetadata>
    suspend fun setCustomField(documentId: String, key: String, value: String, valueType: String = "TEXT"): AppResult<Unit>
    suspend fun removeCustomField(documentId: String, key: String): AppResult<Unit>
}

interface DocumentGroupRepository {
    fun observeAllGroups(): Flow<List<DocumentGroup>>
    fun observeGroupsWithCount(): Flow<List<DocumentGroupWithCount>>
    fun observeDocumentsInGroup(groupId: String): Flow<List<Document>>
    fun observeGroupsForDocument(documentId: String): Flow<List<DocumentGroup>>
    suspend fun saveGroup(group: DocumentGroup): AppResult<DocumentGroup>
    suspend fun renameGroup(groupId: String, newName: String): AppResult<Unit>
    suspend fun deleteGroup(groupId: String): AppResult<Unit>
    suspend fun addDocumentToGroup(groupId: String, documentId: String): AppResult<Unit>
    suspend fun addDocumentsToGroup(groupId: String, documentIds: Set<String>): AppResult<Unit>
    suspend fun removeDocumentFromGroup(groupId: String, documentId: String): AppResult<Unit>
    suspend fun setGroupsForDocument(documentId: String, groupIds: Set<String>): AppResult<Unit>
}

interface SyncStatusRepository {
    suspend fun getByDocument(documentId: String): AppResult<DocumentSyncRecord?>
    suspend fun save(record: DocumentSyncRecord): AppResult<Unit>
}

interface UserPreferencesRepository {
    val onboardingCompleted: Flow<Boolean>
    val themeMode: Flow<ThemeMode>
    val autoSyncEnabled: Flow<Boolean>
    val viewDensity: Flow<ViewDensity>
    val groupingMode: Flow<DocumentGroupingMode>
    val watermarkOnShareEnabled: Flow<Boolean>
    val watermarkText: Flow<String>
    val backupFolderUri: Flow<String?>
    suspend fun setOnboardingCompleted(completed: Boolean)
    suspend fun setThemeMode(mode: ThemeMode)
    suspend fun setAutoSyncEnabled(enabled: Boolean)
    suspend fun setViewDensity(density: ViewDensity)
    suspend fun setGroupingMode(mode: DocumentGroupingMode)
    suspend fun setWatermarkOnShareEnabled(enabled: Boolean)
    suspend fun setWatermarkText(text: String)
    suspend fun setBackupFolderUri(uri: String?)
}
