package com.doxiva.core.data.repository

import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.database.dao.DocumentDao
import com.doxiva.core.database.dao.FolderDao
import com.doxiva.core.database.entity.DocumentEntity
import com.doxiva.core.database.entity.FolderEntity
import com.doxiva.core.model.Document
import com.doxiva.core.model.Folder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalRepositoriesTest {

    @Test
    fun `document repository validates blank title and supports soft delete and restore`() = runTest {
        val dao = FakeDocumentDao()
        val repo = LocalDocumentRepository(dao)

        val invalid = repo.save(Document(title = "  ", createdAt = 1L, updatedAt = 1L))
        assertTrue(invalid is AppResult.Error && invalid.error is AppError.Validation)

        val doc = Document(id = "doc-1", title = "Invoice", createdAt = 10L, updatedAt = 10L)
        assertTrue(repo.save(doc) is AppResult.Success)
        assertEquals(1, repo.observeAll().first().size)

        assertTrue(repo.softDelete("doc-1") is AppResult.Success)
        assertEquals(0, repo.observeAll().first().size)

        assertTrue(repo.restore("doc-1") is AppResult.Success)
        assertEquals(1, repo.observeAll().first().size)
    }

    @Test
    fun `folder repository prevents self-parent and cycle in nested hierarchy`() = runTest {
        val dao = FakeFolderDao()
        val repo = LocalFolderRepository(dao)

        val root = Folder(id = "f-root", name = "Root", createdAt = 1L, updatedAt = 1L)
        val child = Folder(id = "f-child", name = "Child", parentId = "f-root", createdAt = 2L, updatedAt = 2L)
        val grandchild = Folder(id = "f-grand", name = "Grand", parentId = "f-child", createdAt = 3L, updatedAt = 3L)

        assertTrue(repo.save(root) is AppResult.Success)
        assertTrue(repo.save(child) is AppResult.Success)
        assertTrue(repo.save(grandchild) is AppResult.Success)

        val selfCycle = repo.moveFolder("f-root", "f-root")
        assertTrue(selfCycle is AppResult.Error && selfCycle.error is AppError.Validation)

        val deepCycle = repo.moveFolder("f-root", "f-grand")
        assertTrue(deepCycle is AppResult.Error && deepCycle.error is AppError.Validation)

        assertTrue(repo.moveFolder("f-grand", "f-root") is AppResult.Success)
        assertEquals("f-root", (repo.getById("f-grand") as AppResult.Success).data.parentId)
    }
}

private class FakeDocumentDao : DocumentDao {
    private val items = MutableStateFlow<Map<String, DocumentEntity>>(emptyMap())

    override suspend fun getAllActive(): List<DocumentEntity> =
        items.value.values.filter { !it.isDeleted }

    override fun observeAll(): Flow<List<DocumentEntity>> =
        items.map { map -> map.values.filter { !it.isDeleted }.sortedByDescending { it.updatedAt } }

    override fun observeRecent(limit: Int): Flow<List<DocumentEntity>> =
        observeAll().map { it.take(limit) }

    override fun observeByFolder(folderId: String): Flow<List<DocumentEntity>> =
        observeAll().map { list -> list.filter { it.folderId == folderId } }

    override fun observeRootDocuments(): Flow<List<DocumentEntity>> =
        observeAll().map { list -> list.filter { it.folderId == null } }

    override fun observeDeleted(): Flow<List<DocumentEntity>> =
        items.map { map -> map.values.filter { it.isDeleted } }

    override fun observeFavorites(): Flow<List<DocumentEntity>> =
        observeAll().map { list -> list.filter { it.isFavorite } }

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

    override suspend fun reassignFolder(oldFolderId: String, newFolderId: String?, updatedAt: Long) {}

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

private class FakeFolderDao : FolderDao {
    private val items = MutableStateFlow<Map<String, FolderEntity>>(emptyMap())

    override fun observeAll(): Flow<List<FolderEntity>> =
        items.map { it.values.sortedBy { f -> f.name } }

    override fun observeRootFolders(): Flow<List<FolderEntity>> =
        observeAll().map { list -> list.filter { it.parentId == null } }

    override fun observeChildren(parentId: String): Flow<List<FolderEntity>> =
        observeAll().map { list -> list.filter { it.parentId == parentId } }

    override suspend fun getById(id: String): FolderEntity? = items.value[id]

    override fun observeCount(): Flow<Int> = items.map { it.size }

    override suspend fun upsert(folder: FolderEntity) {
        items.value = items.value + (folder.id to folder)
    }

    override suspend fun rename(id: String, name: String, updatedAt: Long) {
        items.value[id]?.let { upsert(it.copy(name = name, updatedAt = updatedAt)) }
    }

    override suspend fun reassignParent(oldParentId: String, newParentId: String?, updatedAt: Long) {}

    override suspend fun deleteById(id: String) {
        items.value = items.value - id
    }
}
