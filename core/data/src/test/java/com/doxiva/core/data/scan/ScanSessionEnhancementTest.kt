package com.doxiva.core.data.scan

import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.processing.DocumentImageProcessor
import com.doxiva.core.data.processing.ProcessedImageResult
import com.doxiva.core.data.repository.DocumentPageRepository
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.data.storage.DocumentStorageCoordinator
import com.doxiva.core.model.Document
import com.doxiva.core.model.DocumentPage
import com.doxiva.core.model.DocumentQuad
import com.doxiva.core.model.EnhancementMode
import com.doxiva.core.model.ImageProcessingSettings
import com.doxiva.core.model.NormalizedPoint
import com.doxiva.core.model.StorageProvider
import com.doxiva.core.storage.StorageAdapter
import com.doxiva.core.storage.StorageUsage
import com.doxiva.core.storage.StoredObjectInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream

class ScanSessionEnhancementTest {

    @Test
    fun `autoDetectBoundaries applyProcessingToAll and separate processed storage work`() = runTest {
        val docRepo = TestDocRepo()
        val pageRepo = TestPageRepo()
        val storage = TestStorage()
        val coordinator = DocumentStorageCoordinator(storage, docRepo, pageRepo)
        val processor = FakeDocumentImageProcessor()
        val reader = FakeReader()

        val manager = ScanSessionManager(reader, docRepo, coordinator, processor)
        val p1 = CapturedPageDraft(id = "p1", sourceUri = "file:///1.jpg")
        val p2 = CapturedPageDraft(id = "p2", sourceUri = "file:///2.jpg")
        manager.addPages(listOf(p1, p2))

        manager.autoDetectBoundaries("p1")
        assertEquals(0.1f, manager.state.value.pages[0].processingSettings.cropQuad.topLeft.x, 0.001f)

        val globalSettings = ImageProcessingSettings(
            mode = EnhancementMode.BLACK_AND_WHITE,
            rotationDegrees = 90,
            contrast = 1.4f
        )
        manager.applyProcessingToAll(globalSettings)
        assertEquals(EnhancementMode.BLACK_AND_WHITE, manager.state.value.pages[1].processingSettings.mode)
        // Page 1 keeps its detected cropQuad
        assertEquals(0.1f, manager.state.value.pages[0].processingSettings.cropQuad.topLeft.x, 0.001f)

        // Reset page 2 to original
        manager.resetPageToOriginal("p2")
        assertTrue(manager.state.value.pages[1].processingSettings.isIdentity)

        val saved = manager.saveSession("Enhanced Doc")
        assertTrue(saved is AppResult.Success)
        val doc = (saved as AppResult.Success).data
        val savedPages = pageRepo.getByDocument(doc.id).dataOrNull()!!

        // Page 1 has both original and separate processed file; Page 2 has only original
        assertNotNull(savedPages[0].originalImagePath)
        assertNotNull(savedPages[0].processedImagePath)
        assertNotNull(savedPages[1].originalImagePath)
        assertEquals(null, savedPages[1].processedImagePath)
    }

    private fun <T> AppResult<T>.dataOrNull(): T? = (this as? AppResult.Success)?.data
}

private class FakeDocumentImageProcessor : DocumentImageProcessor {
    override suspend fun detectDocumentQuad(imageBytes: ByteArray): AppResult<DocumentQuad> =
        AppResult.Success(
            DocumentQuad(
                topLeft = NormalizedPoint(0.1f, 0.1f),
                topRight = NormalizedPoint(0.9f, 0.1f),
                bottomRight = NormalizedPoint(0.9f, 0.9f),
                bottomLeft = NormalizedPoint(0.1f, 0.9f)
            )
        )

    override suspend fun processImage(
        imageBytes: ByteArray,
        settings: ImageProcessingSettings,
        maxDimensionPx: Int?
    ): AppResult<ProcessedImageResult> =
        AppResult.Success(ProcessedImageResult("processed".toByteArray(), 1000, 1400))
}

private class FakeReader : ImageSourceReader {
    override suspend fun readOriginalBytes(sourceUri: String): AppResult<ImagePayload> =
        AppResult.Success(ImagePayload("original:$sourceUri".toByteArray(), "jpg", 1200, 1600))
}

private class TestDocRepo : DocumentRepository {
    private val map = MutableStateFlow<Map<String, Document>>(emptyMap())
    override fun observeAll(): Flow<List<Document>> = map.map { it.values.toList() }
    override fun observeRecent(limit: Int): Flow<List<Document>> = observeAll()
    override fun observeByFolder(folderId: String): Flow<List<Document>> = observeAll()
    override fun observeRootDocuments(): Flow<List<Document>> = observeAll()
    override fun observeDeleted(): Flow<List<Document>> = observeAll()
    override fun observeFavorites(): Flow<List<Document>> = observeAll()
    override fun observeCount(): Flow<Int> = map.map { it.size }
    override suspend fun getById(id: String) =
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

private class TestPageRepo : DocumentPageRepository {
    private val pages = MutableStateFlow<List<DocumentPage>>(emptyList())
    override fun observeByDocument(documentId: String): Flow<List<DocumentPage>> =
        pages.map { it.filter { p -> p.documentId == documentId } }
    override suspend fun getByDocument(documentId: String) =
        AppResult.Success(pages.value.filter { it.documentId == documentId })
    override suspend fun savePages(documentId: String, pages: List<DocumentPage>): AppResult<Unit> {
        this.pages.value = this.pages.value + pages
        return AppResult.Success(Unit)
    }
    override suspend fun deletePage(pageId: String) = AppResult.Success(Unit)
}

private class TestStorage : StorageAdapter {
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
    override suspend fun copy(sourceReference: String, destinationReference: String, overwrite: Boolean) =
        AppResult.Error(AppError.Unknown("Unused"))
    override suspend fun getInfo(reference: String) = AppResult.Error(AppError.NotFound("Unused"))
    override suspend fun getUsage() = AppResult.Success(StorageUsage(0L, 1024L))
}
