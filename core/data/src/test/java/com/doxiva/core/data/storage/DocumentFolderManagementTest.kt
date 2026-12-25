package com.doxiva.core.data.storage

import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.repository.LocalDocumentPageRepository
import com.doxiva.core.data.repository.LocalDocumentRepository
import com.doxiva.core.database.dao.DocumentDao
import com.doxiva.core.database.dao.DocumentPageDao
import com.doxiva.core.database.dao.FolderDao
import com.doxiva.core.database.entity.DocumentEntity
import com.doxiva.core.database.entity.DocumentPageEntity
import com.doxiva.core.database.entity.FolderEntity
import com.doxiva.core.model.Document
import com.doxiva.core.model.DocumentPage
import com.doxiva.core.model.StorageProvider
import com.doxiva.core.storage.DocumentStorageLayout
import com.doxiva.core.storage.StorageAdapter
import com.doxiva.core.storage.StorageUsage
import com.doxiva.core.storage.StoredObjectInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class DocumentFolderManagementTest {

    @Test
    fun `copyDocument duplicates physical files and database records without mutating original`() = runTest {
        val docDao = FakeMgmtDocumentDao()
        val pageDao = FakeMgmtPageDao()
        val folderDao = FakeMgmtFolderDao()
        val storage = FakeMgmtStorage()

        val docRepo = LocalDocumentRepository(docDao)
        val pageRepo = LocalDocumentPageRepository(pageDao)
        val storageCoord = DocumentStorageCoordinator(storage, docRepo, pageRepo)
        val mgmt = DocumentManagementCoordinator(storage, docRepo, pageRepo, docDao, folderDao, storageCoord)

        val doc = Document(id = "d1", title = "Contract", createdAt = 1L, updatedAt = 1L, pageCount = 1)
        docRepo.save(doc)
        storageCoord.savePageOriginal("d1", "p1", 1, "original-bytes".toByteArray())

        val copyRes = mgmt.copyDocument("d1")
        assertTrue(copyRes is AppResult.Success)
        val copyId = (copyRes as AppResult.Success).data
        assertNotEquals("d1", copyId)

        val copiedDoc = (docRepo.getById(copyId) as AppResult.Success).data
        assertEquals("Contract (Copy)", copiedDoc.title)
        val copiedPages = (pageRepo.getByDocument(copyId) as AppResult.Success).data
        assertEquals(1, copiedPages.size)
        assertTrue(storage.files.containsKey(copiedPages[0].originalImagePath!!))
        assertTrue(storage.files.containsKey(DocumentStorageLayout.originalPageRef("d1", "p1")))
    }

    @Test
    fun `deleteFolderSafely reparents child folders and documents to parent`() = runTest {
        val docDao = FakeMgmtDocumentDao()
        val pageDao = FakeMgmtPageDao()
        val folderDao = FakeMgmtFolderDao()
        val storage = FakeMgmtStorage()

        val docRepo = LocalDocumentRepository(docDao)
        val pageRepo = LocalDocumentPageRepository(pageDao)
        val storageCoord = DocumentStorageCoordinator(storage, docRepo, pageRepo)
        val mgmt = DocumentManagementCoordinator(storage, docRepo, pageRepo, docDao, folderDao, storageCoord)

        folderDao.upsert(FolderEntity("root", "Root", null, 1L, 1L))
        folderDao.upsert(FolderEntity("mid", "Middle", "root", 2L, 2L))
        folderDao.upsert(FolderEntity("leaf", "Leaf", "mid", 3L, 3L))
        docRepo.save(Document(id = "d1", title = "Inside Mid", folderId = "mid", createdAt = 4L, updatedAt = 4L))

        val res = mgmt.deleteFolderSafely("mid")
        assertTrue(res is AppResult.Success)
        assertNull(folderDao.getById("mid"))
        assertEquals("root", folderDao.getById("leaf")?.parentId)
        assertEquals("root", docDao.getById("d1")?.folderId)
    }

    @Test
    fun `bulkMove and bulkSoftDelete work safely`() = runTest {
        val docDao = FakeMgmtDocumentDao()
        val pageDao = FakeMgmtPageDao()
        val folderDao = FakeMgmtFolderDao()
        val storage = FakeMgmtStorage()

        val docRepo = LocalDocumentRepository(docDao)
        val pageRepo = LocalDocumentPageRepository(pageDao)
        val storageCoord = DocumentStorageCoordinator(storage, docRepo, pageRepo)
        val mgmt = DocumentManagementCoordinator(storage, docRepo, pageRepo, docDao, folderDao, storageCoord)

        docRepo.save(Document(id = "d1", title = "A", createdAt = 1L, updatedAt = 1L))
        docRepo.save(Document(id = "d2", title = "B", createdAt = 2L, updatedAt = 2L))

        assertTrue(mgmt.bulkMoveDocuments(setOf("d1", "d2"), "folder-x") is AppResult.Success)
        assertEquals("folder-x", docDao.getById("d1")?.folderId)
        assertEquals("folder-x", docDao.getById("d2")?.folderId)

        assertTrue(mgmt.bulkSoftDeleteDocuments(setOf("d1", "d2")) is AppResult.Success)
        assertEquals(0, docRepo.observeAll().first().size)
        assertEquals(2, docRepo.observeDeleted().first().size)
    }
}

private class FakeMgmtDocumentDao : DocumentDao {
    private val items = MutableStateFlow<Map<String, DocumentEntity>>(emptyMap())
    override suspend fun getAllActive(): List<DocumentEntity> = items.value.values.filter { !it.isDeleted }
    override fun observeAll(): Flow<List<DocumentEntity>> =
        items.map { m -> m.values.filter { !it.isDeleted }.sortedByDescending { it.updatedAt } }
    override fun observeRecent(limit: Int): Flow<List<DocumentEntity>> = observeAll().map { it.take(limit) }
    override fun observeByFolder(folderId: String): Flow<List<DocumentEntity>> =
        observeAll().map { it.filter { d -> d.folderId == folderId } }
    override fun observeRootDocuments(): Flow<List<DocumentEntity>> =
        observeAll().map { it.filter { d -> d.folderId == null } }
    override fun observeDeleted(): Flow<List<DocumentEntity>> =
        items.map { m -> m.values.filter { it.isDeleted } }
    override fun observeFavorites(): Flow<List<DocumentEntity>> =
        observeAll().map { it.filter { d -> d.isFavorite } }
    override suspend fun getById(id: String): DocumentEntity? = items.value[id]
    override fun observeCount(): Flow<Int> = observeAll().map { it.size }
    override suspend fun upsert(document: DocumentEntity) {
        items.value = items.value + (document.id to document)
    }
    override suspend fun setFavorite(id: String, isFavorite: Boolean, updatedAt: Long) {
        items.value[id]?.let { upsert(it.copy(isFavorite = isFavorite, updatedAt = updatedAt)) }
    }
    override suspend fun rename(id: String, title: String, updatedAt: Long) {
        items.value[id]?.let { upsert(it.copy(title = title, updatedAt = updatedAt)) }
    }
    override suspend fun moveToFolder(id: String, folderId: String?, updatedAt: Long) {
        items.value[id]?.let { upsert(it.copy(folderId = folderId, updatedAt = updatedAt)) }
    }
    override suspend fun reassignFolder(oldFolderId: String, newFolderId: String?, updatedAt: Long) {
        items.value.values.filter { it.folderId == oldFolderId }.forEach {
            upsert(it.copy(folderId = newFolderId, updatedAt = updatedAt))
        }
    }
    override suspend fun setArchived(id: String, isArchived: Boolean, updatedAt: Long) {
        items.value[id]?.let { upsert(it.copy(isArchived = isArchived, updatedAt = updatedAt)) }
    }
    override suspend fun softDelete(id: String, deletedAt: Long) {
        items.value[id]?.let { upsert(it.copy(isDeleted = true, deletedAt = deletedAt, updatedAt = deletedAt)) }
    }
    override suspend fun restore(id: String, updatedAt: Long) {
        items.value[id]?.let { upsert(it.copy(isDeleted = false, deletedAt = null, updatedAt = updatedAt)) }
    }
    override suspend fun hardDelete(id: String) {
        items.value = items.value - id
    }
    override suspend fun findByContentHash(contentHash: String): List<DocumentEntity> =
        items.value.values.filter { !it.isDeleted && it.contentHash == contentHash }
}

private class FakeMgmtPageDao : DocumentPageDao {
    private val pages = MutableStateFlow<List<DocumentPageEntity>>(emptyList())
    override fun observeByDocument(documentId: String): Flow<List<DocumentPageEntity>> =
        pages.map { it.filter { p -> p.documentId == documentId } }
    override suspend fun getByDocument(documentId: String): List<DocumentPageEntity> =
        pages.value.filter { it.documentId == documentId }
    override suspend fun upsertAll(pages: List<DocumentPageEntity>) {
        this.pages.value = this.pages.value + pages
    }
    override suspend fun deleteById(pageId: String) {
        pages.value = pages.value.filterNot { it.id == pageId }
    }
    override suspend fun deleteByDocument(documentId: String) {
        pages.value = pages.value.filterNot { it.documentId == documentId }
    }
}

private class FakeMgmtFolderDao : FolderDao {
    private val items = MutableStateFlow<Map<String, FolderEntity>>(emptyMap())
    override fun observeAll(): Flow<List<FolderEntity>> = items.map { it.values.toList() }
    override fun observeRootFolders(): Flow<List<FolderEntity>> = observeAll().map { it.filter { f -> f.parentId == null } }
    override fun observeChildren(parentId: String): Flow<List<FolderEntity>> =
        observeAll().map { it.filter { f -> f.parentId == parentId } }
    override suspend fun getById(id: String): FolderEntity? = items.value[id]
    override fun observeCount(): Flow<Int> = items.map { it.size }
    override suspend fun upsert(folder: FolderEntity) {
        items.value = items.value + (folder.id to folder)
    }
    override suspend fun rename(id: String, name: String, updatedAt: Long) {
        items.value[id]?.let { upsert(it.copy(name = name, updatedAt = updatedAt)) }
    }
    override suspend fun reassignParent(oldParentId: String, newParentId: String?, updatedAt: Long) {
        items.value.values.filter { it.parentId == oldParentId }.forEach {
            upsert(it.copy(parentId = newParentId, updatedAt = updatedAt))
        }
    }
    override suspend fun deleteById(id: String) {
        items.value = items.value - id
    }
}

private class FakeMgmtStorage : StorageAdapter {
    override val provider: StorageProvider = StorageProvider.LOCAL
    val files = mutableMapOf<String, ByteArray>()

    override suspend fun save(reference: String, input: InputStream, overwrite: Boolean): AppResult<StoredObjectInfo> {
        val bytes = input.readBytes()
        files[reference] = bytes
        return AppResult.Success(StoredObjectInfo(reference, provider, bytes.size.toLong(), 0L))
    }

    override suspend fun read(reference: String) =
        files[reference]?.let { AppResult.Success(it) } ?: AppResult.Error(AppError.NotFound("Missing"))
    override suspend fun update(reference: String, input: InputStream) = save(reference, input, true)
    override suspend fun delete(reference: String): AppResult<Unit> {
        files.remove(reference)
        return AppResult.Success(Unit)
    }
    override suspend fun exists(reference: String) = AppResult.Success(files.containsKey(reference))
    override suspend fun list(directoryReference: String) = AppResult.Success(emptyList<StoredObjectInfo>())
    override suspend fun createFolder(folderReference: String) =
        AppResult.Success(StoredObjectInfo(folderReference, provider, 0L, 0L, true))
    override suspend fun move(sourceReference: String, destinationReference: String, overwrite: Boolean) =
        AppResult.Error(AppError.Unknown("Unused"))
    override suspend fun copy(sourceReference: String, destinationReference: String, overwrite: Boolean): AppResult<StoredObjectInfo> {
        val bytes = files[sourceReference] ?: return AppResult.Error(AppError.NotFound("Missing"))
        return save(destinationReference, ByteArrayInputStream(bytes), overwrite)
    }
    override suspend fun getInfo(reference: String) = AppResult.Error(AppError.NotFound("Unused"))
    override suspend fun getUsage() = AppResult.Success(StorageUsage(0L, 1024L))
}
