package com.doxiva.core.data.scan

import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.repository.DocumentPageRepository
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.data.storage.DocumentStorageCoordinator
import com.doxiva.core.model.Document
import com.doxiva.core.model.DocumentPage
import com.doxiva.core.model.StorageProvider
import com.doxiva.core.storage.StorageAdapter
import com.doxiva.core.storage.StorageUsage
import com.doxiva.core.storage.StoredObjectInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream

class ScanSessionManagerTest {

    @Test
    fun `multi-page session supports add retake reorder remove and save`() = runTest {
        val docRepo = InMemoryDocRepo()
        val pageRepo = InMemoryPageRepo()
        val storage = InMemoryStorage()
        val coordinator = DocumentStorageCoordinator(storage, docRepo, pageRepo)
        val reader = FakeImageSourceReader()

        val manager = ScanSessionManager(reader, docRepo, coordinator)

        val p1 = CapturedPageDraft(id = "p1", sourceUri = "file:///cam/1.jpg")
        val p2 = CapturedPageDraft(id = "p2", sourceUri = "file:///cam/2.jpg")
        val p3 = CapturedPageDraft(id = "p3", sourceUri = "file:///gallery/3.png", extension = "png")

        manager.addPages(listOf(p1, p2, p3))
        assertEquals(3, manager.state.value.pages.size)

        // Retake p2
        manager.replacePage("p2", "file:///cam/2_retake.jpg")
        assertEquals("file:///cam/2_retake.jpg", manager.state.value.pages[1].sourceUri)

        // Reorder p3 to first
        manager.movePage(2, 0)
        assertEquals("p3", manager.state.value.pages[0].id)

        // Remove p1
        manager.removePage("p1")
        assertEquals(listOf("p3", "p2"), manager.state.value.pages.map { it.id })

        manager.setTitle("Passport Scan")
        val saved = manager.saveSession(defaultTitle = "Fallback")
        assertTrue(saved is AppResult.Success)
        val doc = (saved as AppResult.Success).data
        assertEquals("Passport Scan", doc.title)
        assertEquals(2, doc.pageCount)
        assertEquals(2, storage.savedKeys.size)
        assertEquals(0, manager.state.value.pages.size)
    }

    @Test
    fun `saveSession fails cleanly when no pages exist`() = runTest {
        val manager = ScanSessionManager(
            FakeImageSourceReader(),
            InMemoryDocRepo(),
            DocumentStorageCoordinator(InMemoryStorage(), InMemoryDocRepo(), InMemoryPageRepo())
        )
        val res = manager.saveSession("Empty")
        assertTrue(res is AppResult.Error && res.error is AppError.Validation)
    }

    @Test
    fun `rotatePage duplicatePage and findPossibleDuplicates work`() = runTest {
        val docRepo = InMemoryDocRepo()
        val manager = ScanSessionManager(
            FakeImageSourceReader(),
            docRepo,
            DocumentStorageCoordinator(InMemoryStorage(), docRepo, InMemoryPageRepo())
        )
        manager.addPage(CapturedPageDraft(id = "p1", sourceUri = "content://page1"))
        val initial = manager.state.value.pages.single()
        manager.rotatePage(initial.id)
        assertEquals(90, manager.state.value.pages.single().processingSettings.rotationDegrees)

        manager.duplicatePage(initial.id)
        assertEquals(2, manager.state.value.pages.size)

        val saved = manager.saveSession("Tax Form")
        assertTrue(saved is AppResult.Success)

        val dupManager = ScanSessionManager(
            FakeImageSourceReader(),
            docRepo,
            DocumentStorageCoordinator(InMemoryStorage(), docRepo, InMemoryPageRepo())
        )
        dupManager.addPage(CapturedPageDraft(id = "p1", sourceUri = "content://page1"))
        dupManager.addPage(CapturedPageDraft(id = "p2", sourceUri = "content://page1"))
        val dups = dupManager.findPossibleDuplicates()
        assertEquals(1, dups.size)
        assertEquals("Tax Form", dups.first().title)
    }
}

private class FakeImageSourceReader : ImageSourceReader {
    override suspend fun readOriginalBytes(sourceUri: String): AppResult<ImagePayload> =
        AppResult.Success(
            ImagePayload(
                bytes = "img:$sourceUri".toByteArray(),
                extension = if (sourceUri.endsWith(".png")) "png" else "jpg",
                widthPx = 1080,
                heightPx = 1440
            )
        )
}

private class InMemoryDocRepo : DocumentRepository {
    private val map = MutableStateFlow<Map<String, Document>>(emptyMap())
    override fun observeAll(): Flow<List<Document>> = map.map { it.values.toList() }
    override fun observeRecent(limit: Int): Flow<List<Document>> = observeAll().map { it.take(limit) }
    override fun observeByFolder(folderId: String): Flow<List<Document>> = observeAll()
    override fun observeRootDocuments(): Flow<List<Document>> = observeAll()
    override fun observeDeleted(): Flow<List<Document>> = observeAll()
    override fun observeFavorites(): Flow<List<Document>> = observeAll()
    override fun observeCount(): Flow<Int> = map.map { it.size }
    override suspend fun getById(id: String): AppResult<Document> =
        map.value[id]?.let { AppResult.Success(it) } ?: AppResult.Error(AppError.NotFound("Missing"))
    override suspend fun save(document: Document): AppResult<Document> {
        map.value = map.value + (document.id to document)
        return AppResult.Success(document)
    }
    override suspend fun rename(id: String, newTitle: String) = AppResult.Success(Unit)
    override suspend fun moveToFolder(id: String, folderId: String?) = AppResult.Success(Unit)
    override suspend fun setFavorite(id: String, isFavorite: Boolean) = AppResult.Success(Unit)
    override suspend fun setArchived(id: String, isArchived: Boolean) = AppResult.Success(Unit)
    override suspend fun softDelete(id: String) = AppResult.Success(Unit)
    override suspend fun restore(id: String) = AppResult.Success(Unit)
    override suspend fun hardDelete(id: String): AppResult<Unit> {
        map.value = map.value - id
        return AppResult.Success(Unit)
    }
    override suspend fun findByContentHash(contentHash: String): AppResult<List<Document>> =
        AppResult.Success(map.value.values.filter { it.contentHash == contentHash })
    override suspend fun emptyTrash(): AppResult<Int> = AppResult.Success(0)
}

private class InMemoryPageRepo : DocumentPageRepository {
    private val pages = MutableStateFlow<List<DocumentPage>>(emptyList())
    override fun observeByDocument(documentId: String): Flow<List<DocumentPage>> =
        pages.map { list -> list.filter { it.documentId == documentId } }
    override suspend fun getByDocument(documentId: String) =
        AppResult.Success(pages.value.filter { it.documentId == documentId })
    override suspend fun savePages(documentId: String, pages: List<DocumentPage>): AppResult<Unit> {
        this.pages.value = this.pages.value + pages
        return AppResult.Success(Unit)
    }
    override suspend fun deletePage(pageId: String) = AppResult.Success(Unit)
}

private class InMemoryStorage : StorageAdapter {
    override val provider: StorageProvider = StorageProvider.LOCAL
    val savedKeys = mutableMapOf<String, ByteArray>()

    override suspend fun save(reference: String, input: InputStream, overwrite: Boolean): AppResult<StoredObjectInfo> {
        val bytes = input.readBytes()
        savedKeys[reference] = bytes
        return AppResult.Success(StoredObjectInfo(reference, provider, bytes.size.toLong(), 0L))
    }

    override suspend fun read(reference: String): AppResult<ByteArray> =
        savedKeys[reference]?.let { AppResult.Success(it) } ?: AppResult.Error(AppError.NotFound("Missing"))

    override suspend fun update(reference: String, input: InputStream) = save(reference, input, true)
    override suspend fun delete(reference: String): AppResult<Unit> {
        savedKeys.remove(reference)
        return AppResult.Success(Unit)
    }
    override suspend fun exists(reference: String) = AppResult.Success(savedKeys.containsKey(reference))
    override suspend fun list(directoryReference: String) = AppResult.Success(emptyList<StoredObjectInfo>())
    override suspend fun createFolder(folderReference: String) =
        AppResult.Success(StoredObjectInfo(folderReference, provider, 0L, 0L, true))
    override suspend fun move(sourceReference: String, destinationReference: String, overwrite: Boolean) =
        AppResult.Error(AppError.Unknown("Unused"))
    override suspend fun copy(sourceReference: String, destinationReference: String, overwrite: Boolean) =
        AppResult.Error(AppError.Unknown("Unused"))
    override suspend fun getInfo(reference: String) =
        AppResult.Error(AppError.NotFound("Unused"))
    override suspend fun getUsage() = AppResult.Success(StorageUsage(0L, 1024L))
}
