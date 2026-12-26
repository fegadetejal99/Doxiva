package com.doxiva.core.data.storage

import com.doxiva.core.data.pdf.DocumentExportService
import com.doxiva.core.data.pdf.parsePageRange
import com.doxiva.core.data.scan.CapturedPageDraft
import com.doxiva.core.data.scan.ImagePayload
import com.doxiva.core.data.scan.ImageSourceReader
import com.doxiva.core.data.processing.DocumentImageProcessor
import com.doxiva.core.data.processing.ProcessedImageResult
import com.doxiva.core.model.ImageProcessingSettings
import com.doxiva.core.model.DocumentQuad
import com.doxiva.core.data.service.PdfService
import com.doxiva.core.model.ExportRequest
import com.doxiva.core.model.ExportScope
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

    private class TransferFixture {
        val docs = FakeMgmtDocumentDao()
        val pages = FakeMgmtPageDao()
        val storage = FakeMgmtStorage()
        private val docRepo = LocalDocumentRepository(docs)
        private val pageRepo = LocalDocumentPageRepository(pages)
        private val coordinator = DocumentStorageCoordinator(storage, docRepo, pageRepo)
        val management = DocumentManagementCoordinator(
            storage, docRepo, pageRepo, docs, FakeMgmtFolderDao(), coordinator
        ) { it() }

        suspend fun seed(id: String, count: Int) {
            docRepo.save(Document(id = id, title = id, createdAt = 1, updatedAt = 1, pageCount = count))
            for (i in 1..count) {
                val result = coordinator.savePageOriginal(
                    id, "$id$i", i, "$id$i".toByteArray(), processedBytes = "edit$i".toByteArray()
                )
                val page = (result as AppResult.Success).data
                pageRepo.savePages(id, listOf(page.copy(rotationDegrees = 90, processingSettingsJson = "{}")))
            }
        }
    }

    @Test
    fun `page selections preserve order and reject invalid ranges`() {
        assertEquals(listOf(0, 1, 2), parsePageRange("", 3))
        assertEquals(listOf(3, 0, 1, 2), parsePageRange("4, 1–3, 2", 4))
        listOf("1-6", "2-1", "-1", "0", "1,", "hello", "3-").forEach {
            assertNull(parsePageRange(it, 4))
        }
    }

    @Test
    fun `remove pages keeps a nonempty contiguous source`() = runTest {
        val f = TransferFixture()
        f.seed("d", 3)
        assertTrue(f.management.removePages("d", setOf("d1", "d2", "d3")) is AppResult.Error)
        assertTrue(f.management.removePages("d", setOf("d2")) is AppResult.Success)
        assertEquals(listOf("d1" to 1, "d3" to 2), f.pages.getByDocument("d").map { it.id to it.pageOrder })
        assertEquals(2, f.docs.getById("d")?.pageCount)
        assertTrue(f.storage.files.keys.none { "/d2/" in it })
    }

    @Test
    fun `append either publishes all new pages or cleans up the staged files`() = runTest {
        val f = TransferFixture()
        f.seed("d", 1)
        val before = f.storage.files.keys.toSet()
        val reader = object : ImageSourceReader {
            override suspend fun readOriginalBytes(sourceUri: String) =
                if (sourceUri == "bad") AppResult.Error(AppError.Storage("Missing page"))
                else AppResult.Success(ImagePayload(byteArrayOf(1), "jpg", 10, 10))
        }
        val processor = object : DocumentImageProcessor {
            override suspend fun detectDocumentQuad(imageBytes: ByteArray) = AppResult.Success(DocumentQuad.DEFAULT_FULL_FRAME)
            override suspend fun processImage(imageBytes: ByteArray, settings: ImageProcessingSettings,
                maxDimensionPx: Int?) = AppResult.Success(ProcessedImageResult(imageBytes, 10, 10))
        }
        val first = CapturedPageDraft(sourceUri = "first")
        val missing = CapturedPageDraft(sourceUri = "bad")
        assertTrue(f.management.appendScans("d", listOf(first, missing), reader, processor) is AppResult.Error)
        assertEquals(before, f.storage.files.keys)
        assertEquals(1, f.pages.getByDocument("d").size)
        assertTrue(f.management.appendScans("d", listOf(first, first), reader, processor) is AppResult.Success)
        assertEquals(listOf(1, 2, 3), f.pages.getByDocument("d").map { it.pageOrder })
        assertEquals(3, f.docs.getById("d")?.pageCount)
    }

    @Test
    fun `explicit copy to Docs leaves the original in its folder`() = runTest {
        val f = TransferFixture()
        f.seed("a", 1)
        f.management.bulkMoveDocuments(setOf("a"), "folder")
        val copy = f.management.copyDocument("a", null, useSourceFolder = false) as AppResult.Success
        assertEquals("folder", f.docs.getById("a")?.folderId)
        assertNull(f.docs.getById(copy.data)!!.folderId)
        assertEquals(1, f.pages.getByDocument(copy.data).size)
    }

    @Test
    fun `export before merge renders chosen order and creates no library document`() = runTest {
        val f = TransferFixture()
        f.seed("a", 2)
        f.seed("b", 1)
        val pdf = java.lang.reflect.Proxy.newProxyInstance(
            PdfService::class.java.classLoader, arrayOf(PdfService::class.java)
        ) { _, method, args ->
            check(method.name == "createPdfFromImages")
            val pages = (args[0] as List<*>).map { (it as ByteArray).decodeToString() }
            AppResult.Success(pages.joinToString().toByteArray())
        } as PdfService
        val service = DocumentExportService(LocalDocumentPageRepository(f.pages), f.storage, pdf)
        val request = ExportRequest("b", "Combined", ExportScope.WHOLE_DOCUMENT)
        val result = service.exportCombined(request, listOf("b", "a")) as AppResult.Success
        assertEquals("edit1, edit1, edit2", result.data.bytes.decodeToString())
        assertEquals(2, f.docs.getAllActive().size)
        assertTrue(service.exportCombined(request, listOf("a", "missing")) is AppResult.Error)
    }

    @Test
    fun `merge optionally trashes originals and keeps their files recoverable`() = runTest {
        val f = TransferFixture()
        f.seed("a", 1)
        f.seed("b", 1)
        val originals = f.storage.files.keys.toSet()
        val result = f.management.combinePages(listOf("a", "b"), "Merged", null, trashOriginals = true)
        val mergedId = (result as AppResult.Success).data
        assertEquals(mergedId, f.docs.getAllActive().single().id)
        assertEquals(setOf("a", "b"), f.docs.observeDeleted().first().map { it.id }.toSet())
        assertTrue(f.storage.files.keys.containsAll(originals))
        assertEquals(2, f.pages.getByDocument(mergedId).size)
    }

    @Test
    fun `missing processed file rolls back staged files without deleting selected originals`() = runTest {
        val f = TransferFixture()
        f.seed("a", 3)
        val before = f.pages.getByDocument("a")
        f.storage.files.remove(before[1].processedImagePath!!)
        val refs = f.storage.files.keys.toSet()
        val result = f.management.combinePages(listOf("a"), "Extract", null, setOf("a1", "a2"), true)
        assertTrue(result is AppResult.Error)
        assertEquals(before, f.pages.getByDocument("a"))
        assertEquals(refs, f.storage.files.keys)
        assertEquals(1, f.docs.getAllActive().size)
    }

    @Test
    fun `extract preserves edits and renumbers remaining pages`() = runTest {
        val f = TransferFixture()
        f.seed("a", 3)
        val result = f.management.combinePages(listOf("a"), "Extract", null, setOf("a2"), true)
        val id = (result as AppResult.Success).data
        val copy = f.pages.getByDocument(id).single()
        assertEquals("a2", f.storage.files.getValue(copy.originalImagePath!!).decodeToString())
        assertEquals("edit2", f.storage.files.getValue(copy.processedImagePath!!).decodeToString())
        assertEquals(90, copy.rotationDegrees)
        assertEquals("{}", copy.processingSettingsJson)
        assertEquals(2, f.docs.getById("a")?.pageCount)
        assertEquals(listOf("a1" to 1, "a3" to 2), f.pages.getByDocument("a").map { it.id to it.pageOrder })
    }

    @Test
    fun `extract refuses to empty the source`() = runTest {
        val f = TransferFixture()
        f.seed("a", 1)
        val result = f.management.combinePages(listOf("a"), "Extract", null, setOf("a1"), true)
        assertTrue(result is AppResult.Error)
        assertEquals(1, f.docs.getAllActive().size)
        assertEquals(1, f.pages.getByDocument("a").size)
    }

    @Test
    fun `merge requires all files and respects document selection order`() = runTest {
        val f = TransferFixture()
        f.seed("a", 2)
        f.seed("b", 1)
        val ids = listOf("b", "a")
        val result = f.management.combinePages(ids, "Merge", null)
        val id = (result as AppResult.Success).data
        assertEquals(3, f.docs.getById(id)?.pageCount)
        assertEquals(listOf("b1", "a1", "a2"), f.pages.getByDocument(id).map {
            f.storage.files.getValue(it.originalImagePath!!).decodeToString()
        })
        f.storage.files.remove(DocumentStorageLayout.originalPageRef("a", "a2"))
        val refs = f.storage.files.keys.toSet()
        assertTrue(f.management.combinePages(ids, "Merge", null, trashOriginals = true) is AppResult.Error)
        assertEquals(refs, f.storage.files.keys)
        assertEquals(3, f.docs.getAllActive().size)
    }

    @Test
    fun `copyDocument duplicates physical files and database records without mutating original`() = runTest {
        val docDao = FakeMgmtDocumentDao()
        val pageDao = FakeMgmtPageDao()
        val folderDao = FakeMgmtFolderDao()
        val storage = FakeMgmtStorage()

        val docRepo = LocalDocumentRepository(docDao)
        val pageRepo = LocalDocumentPageRepository(pageDao)
        val storageCoord = DocumentStorageCoordinator(storage, docRepo, pageRepo)
        val mgmt = DocumentManagementCoordinator(storage, docRepo, pageRepo, docDao, folderDao, storageCoord) { it() }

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
        val mgmt = DocumentManagementCoordinator(storage, docRepo, pageRepo, docDao, folderDao, storageCoord) { it() }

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
        val mgmt = DocumentManagementCoordinator(storage, docRepo, pageRepo, docDao, folderDao, storageCoord) { it() }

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
        this.pages.value = this.pages.value.filterNot { old -> pages.any { it.id == old.id } } + pages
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
        files.keys.removeAll { it == reference || it.startsWith("$reference/") }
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
