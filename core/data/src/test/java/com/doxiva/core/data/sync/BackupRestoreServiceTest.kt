package com.doxiva.core.data.sync

import com.doxiva.core.common.AppResult
import com.doxiva.core.data.repository.LocalDocumentGroupRepository
import com.doxiva.core.data.repository.LocalDocumentMetadataRepository
import com.doxiva.core.data.repository.LocalDocumentPageRepository
import com.doxiva.core.data.repository.LocalDocumentRepository
import com.doxiva.core.data.repository.LocalFolderRepository
import com.doxiva.core.data.storage.DocumentStorageCoordinator
import com.doxiva.core.database.dao.DocumentDao
import com.doxiva.core.database.dao.DocumentGroupCountTuple
import com.doxiva.core.database.dao.DocumentGroupDao
import com.doxiva.core.database.dao.DocumentMetadataDao
import com.doxiva.core.database.dao.DocumentPageDao
import com.doxiva.core.database.dao.FolderDao
import com.doxiva.core.database.entity.DocumentEntity
import com.doxiva.core.database.entity.DocumentGroupEntity
import com.doxiva.core.database.entity.DocumentGroupMappingEntity
import com.doxiva.core.database.entity.DocumentMetadataEntity
import com.doxiva.core.database.entity.DocumentPageEntity
import com.doxiva.core.database.entity.DocumentStructuredMetadataEntity
import com.doxiva.core.database.entity.FolderEntity
import com.doxiva.core.model.Document
import com.doxiva.core.model.DocumentGroup
import com.doxiva.core.model.DocumentMetadata
import com.doxiva.core.model.Folder
import com.doxiva.core.model.MetadataSource
import com.doxiva.core.storage.LocalStorageAdapter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class BackupRestoreServiceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `exportBackup and restoreBackup round trip documents folders groups metadata and files`() = runTest {
        // Source instance
        val srcStorage = LocalStorageAdapter(tempFolder.newFolder("src_storage"), minFreeSpaceBytes = 0L)
        val srcDocDao = BackupDocDao()
        val srcPageDao = BackupPageDao()
        val srcFolderDao = BackupFolderDao()
        val srcGroupDao = BackupGroupDao(srcDocDao)
        val srcMetaDao = BackupMetaDao()

        val srcDocRepo = LocalDocumentRepository(srcDocDao)
        val srcPageRepo = LocalDocumentPageRepository(srcPageDao)
        val srcFolderRepo = LocalFolderRepository(srcFolderDao)
        val srcGroupRepo = LocalDocumentGroupRepository(srcGroupDao)
        val srcMetaRepo = LocalDocumentMetadataRepository(srcMetaDao)
        val srcCoord = DocumentStorageCoordinator(srcStorage, srcDocRepo, srcPageRepo)

        srcFolderRepo.save(Folder(id = "f1", name = "Finance", createdAt = 1L, updatedAt = 1L))
        srcDocRepo.save(Document(id = "d1", title = "Tax Return", folderId = "f1", createdAt = 2L, updatedAt = 2L, pageCount = 1))
        val originalBytes = "pdf-or-image-bytes".toByteArray()
        val savedPage = (srcCoord.savePageOriginal("d1", "p1", 1, originalBytes) as AppResult.Success).data
        srcMetaRepo.saveMetadata(
            DocumentMetadata(
                documentId = "d1",
                title = "Tax Return",
                issuer = "IRS",
                customFields = mapOf("year" to "2026"),
                isUserVerified = true,
                metadataSource = MetadataSource.USER_VERIFIED,
                updatedAt = 3L
            )
        )
        srcGroupRepo.saveGroup(DocumentGroup(id = "g1", name = "2026 Taxes", createdAt = 1L))
        srcGroupRepo.addDocumentToGroup("g1", "d1")

        val srcService = BackupRestoreService(
            srcStorage, srcDocDao, srcFolderDao, srcGroupDao,
            srcDocRepo, srcPageRepo, srcFolderRepo, srcGroupRepo, srcMetaRepo
        )

        val zipOut = ByteArrayOutputStream()
        val exported = srcService.exportBackup(zipOut)
        assertEquals(AppResult.Success(1), exported)

        // Clean destination instance
        val dstStorage = LocalStorageAdapter(tempFolder.newFolder("dst_storage"), minFreeSpaceBytes = 0L)
        val dstDocDao = BackupDocDao()
        val dstPageDao = BackupPageDao()
        val dstFolderDao = BackupFolderDao()
        val dstGroupDao = BackupGroupDao(dstDocDao)
        val dstMetaDao = BackupMetaDao()

        val dstDocRepo = LocalDocumentRepository(dstDocDao)
        val dstPageRepo = LocalDocumentPageRepository(dstPageDao)
        val dstFolderRepo = LocalFolderRepository(dstFolderDao)
        val dstGroupRepo = LocalDocumentGroupRepository(dstGroupDao)
        val dstMetaRepo = LocalDocumentMetadataRepository(dstMetaDao)

        val dstService = BackupRestoreService(
            dstStorage, dstDocDao, dstFolderDao, dstGroupDao,
            dstDocRepo, dstPageRepo, dstFolderRepo, dstGroupRepo, dstMetaRepo
        )

        val preview = (dstService.restoreBackup(ByteArrayInputStream(zipOut.toByteArray()), preview = true) as AppResult.Success).data
        assertEquals(1, preview.documentsRestored)
        assertTrue(dstDocDao.getAllActive().isEmpty())
        val malicious = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(malicious).use {
            it.putNextEntry(java.util.zip.ZipEntry("files/../other"))
            it.write(1)
        }
        assertTrue(dstService.restoreBackup(malicious.toByteArray().inputStream()) is AppResult.Error)
        val restored = dstService.restoreBackup(ByteArrayInputStream(zipOut.toByteArray()))
        assertTrue(restored is AppResult.Success)
        val summary = (restored as AppResult.Success).data
        assertEquals(1, summary.documentsRestored)
        assertEquals(1, summary.foldersRestored)
        assertEquals(1, summary.groupsRestored)
        assertEquals(1, summary.filesRestored)
        repeat(10) {
            val again = (dstService.restoreBackup(ByteArrayInputStream(zipOut.toByteArray())) as AppResult.Success).data
            assertEquals(0, again.documentsRestored)
            assertEquals(1, again.skipped)
            assertEquals(0, again.filesRestored)
        }

        dstStorage.delete(savedPage.originalImagePath!!)
        val repair = dstService.restoreBackup(zipOut.toByteArray().inputStream(), repairMissing = true)
        assertEquals(1, (repair as AppResult.Success).data.repairs)
        val restoredFile = dstStorage.read(savedPage.originalImagePath!!)
        assertTrue(restoredFile is AppResult.Success)
        assertArrayEquals(originalBytes, (restoredFile as AppResult.Success).data)
        assertEquals("IRS", (dstMetaRepo.getMetadata("d1") as AppResult.Success).data?.issuer)
        assertEquals("2026", (dstMetaRepo.getMetadata("d1") as AppResult.Success).data?.customFields?.get("year"))
        assertEquals(1, dstGroupRepo.observeDocumentsInGroup("g1").first().size)
        dstStorage.save(savedPage.originalImagePath!!, "changed".byteInputStream(), overwrite = true)
        val conflict = dstService.restoreBackup(zipOut.toByteArray().inputStream()) as AppResult.Success
        assertEquals(listOf("Tax Return"), conflict.data.conflicts)
        assertArrayEquals("changed".toByteArray(), (dstStorage.read(savedPage.originalImagePath!!) as AppResult.Success).data)
    }
}

private class BackupDocDao : DocumentDao {
    private val items = MutableStateFlow<Map<String, DocumentEntity>>(emptyMap())
    override suspend fun getAllActive() = items.value.values.filter { !it.isDeleted }
    override fun observeAll() = items.map { it.values.toList() }
    override fun observeRecent(limit: Int) = observeAll()
    override fun observeByFolder(folderId: String) = observeAll()
    override fun observeRootDocuments() = observeAll()
    override fun observeDeleted() = observeAll()
    override fun observeFavorites() = observeAll()
    override suspend fun getById(id: String) = items.value[id]
    override fun observeCount() = items.map { it.size }
    override suspend fun upsert(document: DocumentEntity) { items.value = items.value + (document.id to document) }
    override suspend fun setFavorite(id: String, isFavorite: Boolean, updatedAt: Long) {}
    override suspend fun rename(id: String, title: String, updatedAt: Long) {}
    override suspend fun moveToFolder(id: String, folderId: String?, updatedAt: Long) {}
    override suspend fun reassignFolder(oldFolderId: String, newFolderId: String?, updatedAt: Long) {}
    override suspend fun setArchived(id: String, isArchived: Boolean, updatedAt: Long) {}
    override suspend fun softDelete(id: String, deletedAt: Long) {}
    override suspend fun restore(id: String, updatedAt: Long) {}
    override suspend fun hardDelete(id: String) { items.value = items.value - id }
    override suspend fun findByContentHash(contentHash: String): List<DocumentEntity> =
        items.value.values.filter { !it.isDeleted && it.contentHash == contentHash }
}

private class BackupPageDao : DocumentPageDao {
    private val pages = MutableStateFlow<List<DocumentPageEntity>>(emptyList())
    override fun observeByDocument(documentId: String) = pages.map { it.filter { p -> p.documentId == documentId } }
    override suspend fun getByDocument(documentId: String) = pages.value.filter { it.documentId == documentId }
    override suspend fun upsertAll(pages: List<DocumentPageEntity>) { this.pages.value = this.pages.value + pages }
    override suspend fun deleteById(pageId: String) {}
    override suspend fun deleteByDocument(documentId: String) {}
}

private class BackupFolderDao : FolderDao {
    private val items = MutableStateFlow<Map<String, FolderEntity>>(emptyMap())
    override fun observeAll() = items.map { it.values.toList() }
    override fun observeRootFolders() = observeAll()
    override fun observeChildren(parentId: String) = observeAll()
    override suspend fun getById(id: String) = items.value[id]
    override fun observeCount() = items.map { it.size }
    override suspend fun upsert(folder: FolderEntity) { items.value = items.value + (folder.id to folder) }
    override suspend fun rename(id: String, name: String, updatedAt: Long) {}
    override suspend fun reassignParent(oldParentId: String, newParentId: String?, updatedAt: Long) {}
    override suspend fun deleteById(id: String) { items.value = items.value - id }
}

private class BackupGroupDao(private val docDao: BackupDocDao) : DocumentGroupDao {
    private val groups = MutableStateFlow<Map<String, DocumentGroupEntity>>(emptyMap())
    private val mappings = MutableStateFlow<Set<Pair<String, String>>>(emptySet())
    override fun observeAllGroups() = groups.map { it.values.toList() }
    override fun observeGroupsWithCount(): Flow<List<DocumentGroupCountTuple>> = MutableStateFlow(emptyList())
    override suspend fun getGroupById(id: String) = groups.value[id]
    override suspend fun upsertGroup(group: DocumentGroupEntity) { groups.value = groups.value + (group.id to group) }
    override suspend fun renameGroup(id: String, name: String) {}
    override suspend fun deleteGroup(id: String) { groups.value = groups.value - id }
    override suspend fun addDocumentToGroup(mapping: DocumentGroupMappingEntity) {
        mappings.value = mappings.value + (mapping.groupId to mapping.documentId)
    }
    override suspend fun addDocumentsToGroup(mappings: List<DocumentGroupMappingEntity>) {
        this.mappings.value = this.mappings.value + mappings.map { it.groupId to it.documentId }
    }
    override suspend fun removeDocumentFromGroup(groupId: String, documentId: String) {}
    override suspend fun removeAllGroupsForDocument(documentId: String) {}
    override fun observeDocumentsInGroup(groupId: String): Flow<List<DocumentEntity>> =
        combine(mappings, docDao.observeAll()) { m, docs ->
            val ids = m.filter { it.first == groupId }.map { it.second }.toSet()
            docs.filter { it.id in ids }
        }
    override fun observeGroupsForDocument(documentId: String) = MutableStateFlow(emptyList<DocumentGroupEntity>())
    override suspend fun getGroupsForDocument(documentId: String) = emptyList<DocumentGroupEntity>()
    override suspend fun getDocumentIdsInGroup(groupId: String) =
        mappings.value.filter { it.first == groupId }.map { it.second }
}

private class BackupMetaDao : DocumentMetadataDao {
    private val structured = MutableStateFlow<Map<String, DocumentStructuredMetadataEntity>>(emptyMap())
    private val custom = MutableStateFlow<Map<String, List<DocumentMetadataEntity>>>(emptyMap())
    override suspend fun getStructured(documentId: String) = structured.value[documentId]
    override fun observeStructured(documentId: String) = structured.map { it[documentId] }
    override suspend fun upsertStructured(metadata: DocumentStructuredMetadataEntity) {
        structured.value = structured.value + (metadata.documentId to metadata)
    }
    override suspend fun getCustomFields(documentId: String) = custom.value[documentId] ?: emptyList()
    override fun observeCustomFields(documentId: String) = custom.map { it[documentId] ?: emptyList() }
    override suspend fun upsertCustomFields(fields: List<DocumentMetadataEntity>) {
        fields.groupBy { it.documentId }.forEach { (id, list) -> custom.value = custom.value + (id to list) }
    }
    override suspend fun deleteCustomField(documentId: String, key: String) {}
}
