package com.doxiva.core.data.sync

import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.repository.LocalDocumentPageRepository
import com.doxiva.core.data.repository.LocalDocumentRepository
import com.doxiva.core.data.storage.DocumentManagementCoordinator
import com.doxiva.core.data.storage.DocumentStorageCoordinator
import com.doxiva.core.database.dao.DocumentDao
import com.doxiva.core.database.dao.DocumentPageDao
import com.doxiva.core.database.dao.FolderDao
import com.doxiva.core.database.dao.SyncLogDao
import com.doxiva.core.database.dao.SyncStatusDao
import com.doxiva.core.database.entity.DocumentEntity
import com.doxiva.core.database.entity.DocumentPageEntity
import com.doxiva.core.database.entity.FolderEntity
import com.doxiva.core.database.entity.SyncLogEntity
import com.doxiva.core.database.entity.SyncStatusRecordEntity
import com.doxiva.core.model.ConflictResolutionChoice
import com.doxiva.core.model.Document
import com.doxiva.core.model.StorageProvider
import com.doxiva.core.model.SyncStatus
import com.doxiva.core.storage.DocumentStorageLayout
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
import java.io.ByteArrayInputStream
import java.io.InputStream

class ManualSyncEngineTest {

    @Test
    fun `syncNow uploads local documents idempotently and skips unchanged on second run`() = runTest {
        val local = FakeSyncStorage(StorageProvider.LOCAL)
        val remote = FakeSyncStorage(StorageProvider.GOOGLE_DRIVE)
        val docDao = FakeSyncDocDao()
        val pageDao = FakeSyncPageDao()
        val folderDao = FakeSyncFolderDao()
        val syncStatusDao = FakeSyncStatusDao()
        val syncLogDao = FakeSyncLogDao()

        val docRepo = LocalDocumentRepository(docDao)
        val pageRepo = LocalDocumentPageRepository(pageDao)
        val storageCoord = DocumentStorageCoordinator(local, docRepo, pageRepo)
        val mgmt = DocumentManagementCoordinator(local, docRepo, pageRepo, docDao, folderDao, storageCoord) { it() }

        val engine = ManualSyncEngine(local, remote, docDao, docRepo, pageRepo, syncStatusDao, syncLogDao, mgmt)

        docRepo.save(Document(id = "d1", title = "Tax", createdAt = 10L, updatedAt = 10L, pageCount = 1))
        storageCoord.savePageOriginal("d1", "p1", 1, "page-bytes".toByteArray())

        val first = engine.syncNow()
        assertTrue(first is AppResult.Success)
        assertEquals(1, (first as AppResult.Success).data.uploadedCount)
        assertEquals(2, remote.files.size)
        assertTrue(remote.files.containsKey("documents/d1/pages.json"))

        // Second sync should be idempotent (0 uploads)
        val second = engine.syncNow()
        assertTrue(second is AppResult.Success)
        assertEquals(0, (second as AppResult.Success).data.uploadedCount)

        val fresh = FakeSyncDocDao()
        val restoredPages = FakeSyncPageDao()
        val target = ManualSyncEngine(FakeSyncStorage(StorageProvider.LOCAL), remote, fresh, LocalDocumentRepository(fresh),
            LocalDocumentPageRepository(restoredPages), FakeSyncStatusDao(), FakeSyncLogDao(), mgmt)
        assertEquals(AppResult.Success(1), target.restoreMissing())
        assertEquals(1, restoredPages.getByDocument("d1").size)
        assertEquals(AppResult.Success(0), target.restoreMissing())
    }

    @Test
    fun `detects conflict when both local and remote changed and resolves with KEEP_BOTH`() = runTest {
        val local = FakeSyncStorage(StorageProvider.LOCAL)
        val remote = FakeSyncStorage(StorageProvider.GOOGLE_DRIVE)
        val docDao = FakeSyncDocDao()
        val pageDao = FakeSyncPageDao()
        val folderDao = FakeSyncFolderDao()
        val syncStatusDao = FakeSyncStatusDao()
        val syncLogDao = FakeSyncLogDao()

        val docRepo = LocalDocumentRepository(docDao)
        val pageRepo = LocalDocumentPageRepository(pageDao)
        val storageCoord = DocumentStorageCoordinator(local, docRepo, pageRepo)
        val mgmt = DocumentManagementCoordinator(local, docRepo, pageRepo, docDao, folderDao, storageCoord) { it() }

        val engine = ManualSyncEngine(local, remote, docDao, docRepo, pageRepo, syncStatusDao, syncLogDao, mgmt)

        docRepo.save(Document(id = "d1", title = "Contract", createdAt = 10L, updatedAt = 10L, pageCount = 1))
        storageCoord.savePageOriginal("d1", "p1", 1, "v1".toByteArray())
        engine.syncNow()

        // Simulate both local edit and remote edit after lastSyncedAt
        val rec = syncStatusDao.getByDocument("d1")!!
        val afterSync = (rec.lastSyncedAt ?: 0L) + 5000L
        docDao.upsert(docDao.getById("d1")!!.copy(updatedAt = afterSync))
        val ref = DocumentStorageLayout.originalPageRef("d1", "p1")
        remote.modifiedTimes[ref] = afterSync
        remote.files[ref] = "v2-remote".toByteArray()

        val syncRes = engine.syncNow()
        assertTrue(syncRes is AppResult.Success)
        assertEquals(1, (syncRes as AppResult.Success).data.conflictCount)
        assertEquals(SyncStatus.CONFLICT, syncStatusDao.getByDocument("d1")?.status)

        val resolved = engine.resolveConflict("d1", ConflictResolutionChoice.KEEP_BOTH)
        assertTrue(resolved is AppResult.Success)
        assertEquals(2, docDao.getAllActive().size)
        assertEquals(SyncStatus.SYNCED, syncStatusDao.getByDocument("d1")?.status)
    }
}

private class FakeSyncStorage(override val provider: StorageProvider) : StorageAdapter {
    val files = mutableMapOf<String, ByteArray>()
    val modifiedTimes = mutableMapOf<String, Long>()

    override suspend fun save(reference: String, input: InputStream, overwrite: Boolean): AppResult<StoredObjectInfo> {
        val bytes = input.readBytes()
        files[reference] = bytes
        val ts = System.currentTimeMillis()
        modifiedTimes[reference] = ts
        return AppResult.Success(StoredObjectInfo(reference, provider, bytes.size.toLong(), ts))
    }

    override suspend fun read(reference: String) =
        files[reference]?.let { AppResult.Success(it) } ?: AppResult.Error(AppError.NotFound("Missing"))
    override suspend fun update(reference: String, input: InputStream) = save(reference, input, true)
    override suspend fun delete(reference: String): AppResult<Unit> {
        files.remove(reference)
        return AppResult.Success(Unit)
    }
    override suspend fun exists(reference: String) = AppResult.Success(files.containsKey(reference))
    override suspend fun list(directoryReference: String): AppResult<List<StoredObjectInfo>> {
        val prefix = if (directoryReference.isBlank()) "" else "$directoryReference/"
        val names = files.keys.filter { it.startsWith(prefix) }.map { prefix + it.removePrefix(prefix).substringBefore('/') }.distinct()
        return AppResult.Success(names.map { StoredObjectInfo(it, provider, 0L, 0L, it !in files) })
    }
    override suspend fun createFolder(folderReference: String) =
        AppResult.Success(StoredObjectInfo(folderReference, provider, 0L, 0L, true))
    override suspend fun move(sourceReference: String, destinationReference: String, overwrite: Boolean) =
        AppResult.Error(AppError.Unknown("Unused"))
    override suspend fun copy(sourceReference: String, destinationReference: String, overwrite: Boolean): AppResult<StoredObjectInfo> {
        val bytes = files[sourceReference] ?: return AppResult.Error(AppError.NotFound("Missing"))
        return save(destinationReference, ByteArrayInputStream(bytes), overwrite)
    }
    override suspend fun getInfo(reference: String): AppResult<StoredObjectInfo> {
        val bytes = files[reference] ?: return AppResult.Error(AppError.NotFound("Missing"))
        return AppResult.Success(
            StoredObjectInfo(reference, provider, bytes.size.toLong(), modifiedTimes[reference] ?: 0L)
        )
    }
    override suspend fun getUsage() = AppResult.Success(StorageUsage(0L, 1024L))
}

private class FakeSyncDocDao : DocumentDao {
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

private class FakeSyncPageDao : DocumentPageDao {
    private val pages = MutableStateFlow<List<DocumentPageEntity>>(emptyList())
    override fun observeByDocument(documentId: String) = pages.map { it.filter { p -> p.documentId == documentId } }
    override suspend fun getByDocument(documentId: String) = pages.value.filter { it.documentId == documentId }
    override suspend fun upsertAll(pages: List<DocumentPageEntity>) { this.pages.value = this.pages.value + pages }
    override suspend fun deleteById(pageId: String) {}
    override suspend fun deleteByDocument(documentId: String) {}
}

private class FakeSyncFolderDao : FolderDao {
    override fun observeAll() = MutableStateFlow(emptyList<FolderEntity>())
    override fun observeRootFolders() = observeAll()
    override fun observeChildren(parentId: String) = observeAll()
    override suspend fun getById(id: String): FolderEntity? = null
    override fun observeCount() = MutableStateFlow(0)
    override suspend fun upsert(folder: FolderEntity) {}
    override suspend fun rename(id: String, name: String, updatedAt: Long) {}
    override suspend fun reassignParent(oldParentId: String, newParentId: String?, updatedAt: Long) {}
    override suspend fun deleteById(id: String) {}
}

private class FakeSyncStatusDao : SyncStatusDao {
    private val map = MutableStateFlow<Map<String, SyncStatusRecordEntity>>(emptyMap())
    override suspend fun getByDocument(documentId: String) = map.value[documentId]
    override fun observeAll(): Flow<List<SyncStatusRecordEntity>> = map.map { it.values.toList() }
    override suspend fun getByStatus(status: String) = map.value.values.filter { it.status.name == status }
    override suspend fun upsert(record: SyncStatusRecordEntity) { map.value = map.value + (record.documentId to record) }
}

private class FakeSyncLogDao : SyncLogDao {
    private val logs = MutableStateFlow<List<SyncLogEntity>>(emptyList())
    override fun observeRecent(limit: Int) = logs.map { it.take(limit) }
    override suspend fun insert(log: SyncLogEntity) { logs.value = listOf(log) + logs.value }
    override suspend fun clear() { logs.value = emptyList() }
}
