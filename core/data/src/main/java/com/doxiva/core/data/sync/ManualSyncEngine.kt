package com.doxiva.core.data.sync

import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.common.DefaultDispatcherProvider
import com.doxiva.core.common.DispatcherProvider
import com.doxiva.core.data.repository.DocumentPageRepository
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.data.service.SyncService
import com.doxiva.core.data.storage.DocumentManagementCoordinator
import com.doxiva.core.database.dao.DocumentDao
import com.doxiva.core.database.dao.SyncLogDao
import com.doxiva.core.database.dao.SyncStatusDao
import com.doxiva.core.database.entity.SyncLogEntity
import com.doxiva.core.database.entity.SyncStatusRecordEntity
import com.doxiva.core.model.ConflictResolutionChoice
import com.doxiva.core.model.Document
import com.doxiva.core.model.DocumentPage
import com.doxiva.core.model.StorageProvider
import com.doxiva.core.model.SyncConflict
import com.doxiva.core.model.SyncLogEntry
import com.doxiva.core.model.SyncStatus
import com.doxiva.core.model.SyncSummary
import com.doxiva.core.storage.DocumentStorageLayout
import com.doxiva.core.storage.StorageAdapter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.UUID
import androidx.room.withTransaction
import com.doxiva.core.database.DoxivaDatabase
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reliable, idempotent manual synchronization engine between [localStorage] and [remoteStorage] (Google Drive).
 * Features:
 * - SHA-256 checksum deduplication to prevent duplicate uploads
 * - Conflict detection preserving both local and remote versions
 * - Transient error retries and recovery from interrupted UPLOADING/DOWNLOADING states
 * - Persistent [SyncLogDao] audit trail
 */
class ManualSyncEngine(
    private val localStorage: StorageAdapter,
    private val remoteStorage: StorageAdapter,
    private val documentDao: DocumentDao,
    private val documentRepository: DocumentRepository,
    private val pageRepository: DocumentPageRepository,
    private val syncStatusDao: SyncStatusDao,
    private val syncLogDao: SyncLogDao,
    private val managementCoordinator: DocumentManagementCoordinator,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider(),
    private val database: DoxivaDatabase? = null
) : SyncService {

    private val lock = Mutex()

    private suspend fun <T> serialized(block: suspend () -> AppResult<T>): AppResult<T> = withContext(dispatchers.io) {
        lock.withLock {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppResult.Error(AppError.Storage("Drive transfer failed. Check your account, storage and connection.", e))
            }
        }
    }

    override val isAvailable: Boolean = true

    override fun observeLogs(limit: Int): Flow<List<SyncLogEntry>> =
        syncLogDao.observeRecent(limit).map { list ->
            list.map {
                SyncLogEntry(
                    id = it.id,
                    timestamp = it.timestamp,
                    documentId = it.documentId,
                    action = it.action,
                    status = it.status,
                    message = it.message
                )
            }
        }

    override suspend fun clearLogs(): AppResult<Unit> = withContext(dispatchers.io) {
        runCatching {
            syncLogDao.clear()
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { AppResult.Error(AppError.Database("Failed to clear sync logs", it)) }
        )
    }

    override suspend fun syncPending(): AppResult<Int> =
        when (val res = syncNow()) {
            is AppResult.Success -> AppResult.Success(res.data.uploadedCount + res.data.downloadedCount)
            is AppResult.Error -> res
        }

    override suspend fun syncNow(): AppResult<SyncSummary> = serialized {
        recoverInterruptedTransfers()

        var uploaded = 0
        var conflicts = 0
        var failed = 0

        // Upload only active records. Restoration is a separate user action.
        val allActive = documentDao.getAllActive()
        for (entity in allActive) {
            val docId = entity.id
            val existingRecord = syncStatusDao.getByDocument(docId)
            if (existingRecord?.status == SyncStatus.CONFLICT) {
                conflicts++
                continue
            }

            val pagesRes = pageRepository.getByDocument(docId)
            if (pagesRes is AppResult.Error) {
                failed++
                continue
            }
            val pages = (pagesRes as AppResult.Success).data
            val localChecksum = computeDocumentChecksum(pages)

            // Idempotent check: skip if already SYNCED with same checksum and not modified locally
            val isUnchanged = existingRecord?.status == SyncStatus.SYNCED &&
                existingRecord.checksum == localChecksum &&
                (existingRecord.lastSyncedAt ?: 0L) >= entity.updatedAt

            if (isUnchanged) continue

            // Check remote modification for conflict detection if previously synced
            val primaryRef = pages.firstOrNull()?.originalImagePath
            if (existingRecord?.status == SyncStatus.SYNCED && primaryRef != null) {
                val remoteInfo = remoteStorage.getInfo(primaryRef)
                if (remoteInfo is AppResult.Success &&
                    remoteInfo.data.modifiedAt > (existingRecord.lastSyncedAt ?: 0L) &&
                    entity.updatedAt > (existingRecord.lastSyncedAt ?: 0L)
                ) {
                    markStatus(docId, SyncStatus.CONFLICT, localChecksum, "Modified both locally and on Google Drive")
                    logSync(docId, "CONFLICT", "CONFLICT", "Conflicting versions detected")
                    conflicts++
                    continue
                }
            }

            markStatus(docId, SyncStatus.UPLOADING, localChecksum, null)
            documentDao.upsert(entity.copy(syncStatus = SyncStatus.UPLOADING))

            val uploadOk = uploadDocumentPagesWithRetry(docId, pages)
            if (uploadOk is AppResult.Success) {
                val now = System.currentTimeMillis()
                syncStatusDao.upsert(
                    SyncStatusRecordEntity(
                        id = existingRecord?.id ?: UUID.randomUUID().toString(),
                        documentId = docId,
                        providerType = StorageProvider.GOOGLE_DRIVE,
                        status = SyncStatus.SYNCED,
                        checksum = localChecksum,
                        lastAttemptAt = now,
                        lastSyncedAt = now,
                        errorMessage = null
                    )
                )
                documentDao.upsert(entity.copy(syncStatus = SyncStatus.SYNCED, lastSyncedAt = now))
                logSync(docId, "UPLOAD", "SYNCED", "Document uploaded")
                uploaded++
            } else {
                val msg = "Upload failed. Check the connection and available storage."
                markStatus(docId, SyncStatus.FAILED, localChecksum, msg)
                documentDao.upsert(entity.copy(syncStatus = SyncStatus.FAILED))
                logSync(docId, "UPLOAD", "FAILED", msg)
                failed++
            }
        }

        // A local trash operation must never permanently erase a backup.
        AppResult.Success(
            SyncSummary(
                uploadedCount = uploaded,
                downloadedCount = 0,
                deletedCount = 0,
                conflictCount = conflicts,
                failedCount = failed
            )
        )
    }

    override suspend fun restoreMissing(): AppResult<Int> = serialized {
        val root = remoteStorage.list("")
        if (root is AppResult.Error) return@serialized root
        val available = remoteStorage.list("documents")
        if (available is AppResult.Error) return@serialized available
        var count = 0
        for (folder in (available as AppResult.Success).data.filter { it.isDirectory }) {
            val id = folder.reference.substringAfterLast('/')
            if (!id.matches(Regex("[A-Za-z0-9_-]{1,160}")) || documentDao.getById(id) != null) continue
            val result = downloadNewRemoteDocument(id)
            if (result is AppResult.Error) return@serialized result
            if (documentDao.getById(id) != null) count++
        }
        AppResult.Success(count)
    }

    override suspend fun getConflicts(): AppResult<List<SyncConflict>> = withContext(dispatchers.io) {
        val records = syncStatusDao.getByStatus(SyncStatus.CONFLICT.name)
        val list = records.mapNotNull { rec ->
            val doc = documentDao.getById(rec.documentId) ?: return@mapNotNull null
            SyncConflict(
                documentId = doc.id,
                documentTitle = doc.title,
                localUpdatedAt = doc.updatedAt,
                remoteUpdatedAt = rec.lastAttemptAt,
                remoteFileId = rec.remoteFileId
            )
        }
        AppResult.Success(list)
    }

    override suspend fun resolveConflict(
        documentId: String,
        choice: ConflictResolutionChoice
    ): AppResult<Unit> = serialized {
        val doc = documentDao.getById(documentId)
            ?: return@serialized AppResult.Error(AppError.NotFound("Document $documentId not found"))
        val pages = (pageRepository.getByDocument(documentId) as? AppResult.Success)?.data.orEmpty()

        when (choice) {
            ConflictResolutionChoice.KEEP_LOCAL -> {
                val up = uploadDocumentPagesWithRetry(documentId, pages)
                if (up is AppResult.Error) return@serialized up
                val now = System.currentTimeMillis()
                markStatus(documentId, SyncStatus.SYNCED, computeDocumentChecksum(pages), null, now)
                documentDao.upsert(doc.copy(syncStatus = SyncStatus.SYNCED, lastSyncedAt = now))
                logSync(documentId, "CONFLICT_RESOLVED", "SYNCED", "Kept local version")
            }

            ConflictResolutionChoice.KEEP_REMOTE -> {
                val dl = overwriteLocalWithRemote(pages)
                if (dl is AppResult.Error) return@serialized dl
                val now = System.currentTimeMillis()
                markStatus(documentId, SyncStatus.SYNCED, computeDocumentChecksum(pages), null, now)
                documentDao.upsert(doc.copy(syncStatus = SyncStatus.SYNCED, lastSyncedAt = now))
                logSync(documentId, "CONFLICT_RESOLVED", "SYNCED", "Kept remote version")
            }

            ConflictResolutionChoice.KEEP_BOTH -> {
                val copyRes = managementCoordinator.copyDocument(documentId)
                if (copyRes is AppResult.Error) return@serialized copyRes
                val dl = overwriteLocalWithRemote(pages)
                if (dl is AppResult.Error) return@serialized dl
                val now = System.currentTimeMillis()
                markStatus(documentId, SyncStatus.SYNCED, computeDocumentChecksum(pages), null, now)
                documentDao.upsert(doc.copy(syncStatus = SyncStatus.SYNCED, lastSyncedAt = now))
                logSync(documentId, "CONFLICT_RESOLVED", "SYNCED", "Preserved both versions")
            }
        }
        AppResult.Success(Unit)
    }

    private suspend fun recoverInterruptedTransfers() {
        val interruptedUp = syncStatusDao.getByStatus(SyncStatus.UPLOADING.name)
        val interruptedDown = syncStatusDao.getByStatus(SyncStatus.DOWNLOADING.name)
        (interruptedUp + interruptedDown).forEach { rec ->
            syncStatusDao.upsert(rec.copy(status = SyncStatus.PENDING, errorMessage = "Resuming interrupted transfer"))
        }
    }

    private suspend fun uploadDocumentPagesWithRetry(
        documentId: String,
        pages: List<DocumentPage>
    ): AppResult<Unit> {
        for (page in pages) {
            val refs = listOfNotNull(page.originalImagePath, page.processedImagePath)
            for (ref in refs) {
                val localBytesRes = localStorage.read(ref)
                if (localBytesRes is AppResult.Error) return localBytesRes
                val bytes = (localBytesRes as AppResult.Success).data

                var attempt = 0
                var lastErr: AppError? = null
                while (attempt < MAX_RETRIES) {
                    val existsRemote = (remoteStorage.exists(ref) as? AppResult.Success)?.data ?: false
                    val saveRes = ByteArrayInputStream(bytes).use { stream ->
                        remoteStorage.save(ref, stream, overwrite = existsRemote)
                    }
                    if (saveRes is AppResult.Success) {
                        lastErr = null
                        break
                    }
                    lastErr = (saveRes as AppResult.Error).error
                    if (lastErr is AppError.Validation) break // Don't retry auth/permission errors
                    attempt++
                    delay(200L * attempt)
                }
                if (lastErr != null) {
                    return AppResult.Error(lastErr)
                }
            }
        }
        // Publish the page order last. Drive listing order is unspecified and can
        // include old page directories from before a reordering or removal.
        val index = JSONObject().put("version", 1).put("pages", JSONArray(pages.sortedBy { it.pageOrder }.map { it.id }))
        val indexResult = index.toString().byteInputStream().use {
            remoteStorage.save("documents/$documentId/pages.json", it, overwrite = true)
        }
        if (indexResult is AppResult.Error) return indexResult
        return AppResult.Success(Unit)
    }

    private suspend fun overwriteLocalWithRemote(pages: List<DocumentPage>): AppResult<Unit> {
        for (page in pages) {
            val refs = listOfNotNull(page.originalImagePath, page.processedImagePath)
            for (ref in refs) {
                val remoteBytes = remoteStorage.read(ref)
                if (remoteBytes is AppResult.Error) return remoteBytes
                val bytes = (remoteBytes as AppResult.Success).data
                val saved = ByteArrayInputStream(bytes).use { localStorage.save(ref, it, overwrite = true) }
                if (saved is AppResult.Error) return saved
            }
        }
        return AppResult.Success(Unit)
    }

    private suspend fun downloadNewRemoteDocument(remoteDocId: String): AppResult<Unit> {
        val parent = remoteStorage.list("documents/$remoteDocId")
        if (parent is AppResult.Error) return parent
        val pagesDir = "documents/$remoteDocId/pages"
        val listedPages = remoteStorage.list(pagesDir)
        if (listedPages is AppResult.Error) return listedPages
        val folders = (listedPages as AppResult.Success).data.filter { it.isDirectory }
        val indexRef = "documents/$remoteDocId/pages.json"
        val invalid = AppResult.Error(AppError.Validation("Incomplete or conflicting Drive backup"))
        val pageDirs = if ((parent as AppResult.Success).data.any { it.reference == indexRef }) {
            val index = remoteStorage.read(indexRef)
            if (index is AppResult.Error) return index
            val json = JSONObject((index as AppResult.Success).data.toString(Charsets.UTF_8))
            if (json.optInt("version") != 1) return invalid
            val order = json.getJSONArray("pages")
            val ids = List(order.length()) { order.getString(it) }
            if (ids.isEmpty() || ids.toSet().size != ids.size) return invalid
            val byRef = folders.associateBy { it.reference }
            ids.map { byRef["$pagesDir/$it"] ?: return invalid }
        } else folders
        if (pageDirs.isEmpty()) return AppResult.Success(Unit)

        val now = System.currentTimeMillis()
        val downloadedPages = mutableListOf<DocumentPage>()
        pageDirs.forEachIndexed { idx, dir ->
            val pageId = dir.reference.substringAfterLast('/')
            if (!pageId.matches(Regex("[A-Za-z0-9_-]{1,160}"))) return invalid
            val entries = remoteStorage.list(dir.reference)
            if (entries is AppResult.Error) return entries
            val files = (entries as AppResult.Success).data
            val original = files.singleOrNull { it.reference.substringAfterLast('/').startsWith("original.") } ?: return invalid
            val processed = files.singleOrNull { it.reference.substringAfterLast('/').startsWith("processed.") }
            for (file in listOfNotNull(original, processed)) {
                val ref = file.reference
                if (!ref.substringAfterLast('.').lowercase().matches(Regex("jpg|jpeg|png|webp"))) return invalid
                val remote = remoteStorage.read(ref)
                if (remote is AppResult.Error) return remote
                val bytes = (remote as AppResult.Success).data
                if ((localStorage.exists(ref) as? AppResult.Success)?.data == true) {
                    val local = localStorage.read(ref)
                    if (local !is AppResult.Success || !local.data.contentEquals(bytes)) return invalid
                } else {
                    val result = bytes.inputStream().use { localStorage.save(ref, it, overwrite = false) }
                    if (result is AppResult.Error) return result
                }
            }
            downloadedPages += DocumentPage(id = pageId, documentId = remoteDocId, pageOrder = idx + 1,
                storageProvider = StorageProvider.LOCAL, originalImagePath = original.reference,
                processedImagePath = processed?.reference, createdAt = now)
        }

        if (downloadedPages.isNotEmpty()) {
            val doc = Document(
                id = remoteDocId,
                title = "Synced Document ${remoteDocId.take(6)}",
                createdAt = now,
                updatedAt = now,
                pageCount = downloadedPages.size,
                storageProvider = StorageProvider.LOCAL,
                storageReference = DocumentStorageLayout.documentRoot(remoteDocId),
                syncStatus = SyncStatus.SYNCED,
                lastSyncedAt = now
            )
            suspend fun commit() {
                check(documentDao.getById(remoteDocId) == null)
                if (database != null) {
                    for (page in downloadedPages) check(database.folderSyncDao().pageOwner(page.id) == null)
                }
                check(documentRepository.save(doc) is AppResult.Success)
                check(pageRepository.savePages(remoteDocId, downloadedPages) is AppResult.Success)
                markStatus(remoteDocId, SyncStatus.SYNCED, computeDocumentChecksum(downloadedPages), null, now)
                logSync(remoteDocId, "DOWNLOAD", "SYNCED", "Document restored from Drive")
            }
            if (database != null) database.withTransaction { commit() } else commit()
        }
        return AppResult.Success(Unit)
    }

    private suspend fun computeDocumentChecksum(pages: List<DocumentPage>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        pages.sortedBy { it.pageOrder }.forEach { page ->
            val ref = page.processedImagePath ?: page.originalImagePath ?: return@forEach
            val bytes = (localStorage.read(ref) as? AppResult.Success)?.data ?: return@forEach
            digest.update(bytes)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun markStatus(
        documentId: String,
        status: SyncStatus,
        checksum: String?,
        errorMessage: String?,
        syncedAt: Long? = null
    ) {
        val existing = syncStatusDao.getByDocument(documentId)
        val now = System.currentTimeMillis()
        syncStatusDao.upsert(
            SyncStatusRecordEntity(
                id = existing?.id ?: UUID.randomUUID().toString(),
                documentId = documentId,
                providerType = StorageProvider.GOOGLE_DRIVE,
                status = status,
                checksum = checksum ?: existing?.checksum,
                lastAttemptAt = now,
                lastSyncedAt = syncedAt ?: existing?.lastSyncedAt,
                errorMessage = errorMessage
            )
        )
    }

    private suspend fun logSync(documentId: String?, action: String, status: String, message: String) {
        syncLogDao.insert(
            SyncLogEntity(
                id = UUID.randomUUID().toString(),
                timestamp = System.currentTimeMillis(),
                documentId = documentId,
                action = action,
                status = status,
                message = message
            )
        )
    }

    companion object {
        private const val MAX_RETRIES = 3
    }
}
