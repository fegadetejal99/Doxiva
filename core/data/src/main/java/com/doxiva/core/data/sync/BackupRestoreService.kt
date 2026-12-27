package com.doxiva.core.data.sync

import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.common.DefaultDispatcherProvider
import com.doxiva.core.common.DispatcherProvider
import com.doxiva.core.data.repository.DocumentGroupRepository
import com.doxiva.core.data.repository.DocumentMetadataRepository
import com.doxiva.core.data.repository.DocumentPageRepository
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.data.repository.FolderRepository
import com.doxiva.core.data.repository.toDomain
import com.doxiva.core.data.repository.toEntity
import com.doxiva.core.database.dao.DocumentDao
import com.doxiva.core.database.dao.DocumentGroupDao
import com.doxiva.core.database.dao.FolderDao
import com.doxiva.core.model.Document
import com.doxiva.core.model.DocumentGroup
import com.doxiva.core.model.DocumentMetadata
import com.doxiva.core.model.DocumentPage
import com.doxiva.core.model.Folder
import com.doxiva.core.model.MetadataSource
import com.doxiva.core.model.OcrStatus
import com.doxiva.core.model.StorageProvider
import com.doxiva.core.model.SyncStatus
import com.doxiva.core.storage.StorageAdapter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import androidx.room.withTransaction
import com.doxiva.core.database.DoxivaDatabase
import java.io.File
import java.security.MessageDigest
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupRestoreSummary(
    val documentsRestored: Int,
    val foldersRestored: Int,
    val groupsRestored: Int,
    val filesRestored: Int,
    val skipped: Int = 0,
    val conflicts: List<String> = emptyList(),
    val repairs: Int = 0,
    val duplicates: List<String> = emptyList()
)

/**
 * Exports and restores a complete local-first Doxiva backup (.zip) including
 * documents, pages, folders, groups, metadata, and physical files.
 */
class BackupRestoreService(
    private val localStorage: StorageAdapter,
    private val documentDao: DocumentDao,
    private val folderDao: FolderDao,
    private val groupDao: DocumentGroupDao,
    private val documentRepository: DocumentRepository,
    private val pageRepository: DocumentPageRepository,
    private val folderRepository: FolderRepository,
    private val groupRepository: DocumentGroupRepository,
    private val metadataRepository: DocumentMetadataRepository,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider(),
    private val database: DoxivaDatabase? = null,
    private val scratch: File? = null
) {

    suspend fun exportBackup(outputStream: OutputStream): AppResult<Int> = withContext(dispatchers.io) {
        runCatching {
            val folders = folderDao.observeAll().first().map { it.toDomain() }
            val docs = documentDao.getAllActive().map { it.toDomain() }
            val groups = groupDao.observeAllGroups().first().map { it.toDomain() }

            val manifest = JSONObject()
            manifest.put("version", 1)
            manifest.put("exportedAt", System.currentTimeMillis())

            val foldersJson = JSONArray()
            folders.forEach { f ->
                foldersJson.put(
                    JSONObject()
                        .put("id", f.id)
                        .put("name", f.name)
                        .put("parentId", f.parentId)
                        .put("createdAt", f.createdAt)
                        .put("updatedAt", f.updatedAt)
                )
            }
            manifest.put("folders", foldersJson)

            val groupsJson = JSONArray()
            groups.forEach { g ->
                val docIds = groupDao.getDocumentIdsInGroup(g.id)
                groupsJson.put(
                    JSONObject()
                        .put("id", g.id)
                        .put("name", g.name)
                        .put("description", g.description)
                        .put("createdAt", g.createdAt)
                        .put("documentIds", JSONArray(docIds))
                )
            }
            manifest.put("groups", groupsJson)

            val fileRefsToPack = linkedSetOf<String>()
            val docsJson = JSONArray()
            for (doc in docs) {
                val pages = pageRepository.getByDocument(doc.id).required()
                val meta = metadataRepository.getMetadata(doc.id).required()

                val pagesJson = JSONArray()
                pages.forEach { p ->
                    p.originalImagePath?.let { fileRefsToPack.add(it) }
                    p.processedImagePath?.let { fileRefsToPack.add(it) }
                    pagesJson.put(
                        JSONObject()
                            .put("id", p.id)
                            .put("pageOrder", p.pageOrder)
                            .put("originalImagePath", p.originalImagePath)
                            .put("processedImagePath", p.processedImagePath)
                            .put("widthPx", p.widthPx)
                            .put("heightPx", p.heightPx)
                            .put("rotationDegrees", p.rotationDegrees)
                            .put("processingSettingsJson", p.processingSettingsJson)
                            .put("createdAt", p.createdAt)
                    )
                }

                val docObj = JSONObject()
                    .put("id", doc.id)
                    .put("title", doc.title)
                    .put("documentType", doc.documentType)
                    .put("category", doc.category)
                    .put("description", doc.description)
                    .put("createdAt", doc.createdAt)
                    .put("updatedAt", doc.updatedAt)
                    .put("scannedAt", doc.scannedAt)
                    .put("documentDate", doc.documentDate)
                    .put("isArchived", doc.isArchived)
                    .put("folderId", doc.folderId)
                    .put("isFavorite", doc.isFavorite)
                    .put("pageCount", doc.pageCount)
                    .put("tags", JSONArray(doc.tags))
                    .put("ocrStatus", doc.ocrStatus.name)
                    .put("storageReference", doc.storageReference)
                    .put("pages", pagesJson)

                if (meta != null) {
                    val customObj = JSONObject()
                    meta.customFields.forEach { (k, v) -> customObj.put(k, v) }
                    docObj.put(
                        "metadata",
                        JSONObject()
                            .put("title", meta.title)
                            .put("category", meta.category)
                            .put("documentDate", meta.documentDate)
                            .put("expiryDate", meta.expiryDate)
                            .put("confidenceScore", meta.confidenceScore)
                            .put("metadataSource", meta.metadataSource.name)
                            .put("tags", JSONArray(meta.tags))
                            .put("issuer", meta.issuer)
                            .put("recipient", meta.recipient)
                            .put("referenceNumber", meta.referenceNumber)
                            .put("accountOrPolicyNumber", meta.accountOrPolicyNumber)
                            .put("ocrText", meta.ocrText)
                            .put("isUserVerified", meta.isUserVerified)
                            .put("customFields", customObj)
                            .put("updatedAt", meta.updatedAt)
                    )
                }

                docsJson.put(docObj)
            }
            manifest.put("documents", docsJson)

            ZipOutputStream(outputStream).use { zip ->
                zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
                zip.write(manifest.toString(2).toByteArray(Charsets.UTF_8))
                zip.closeEntry()

                for (ref in fileRefsToPack) {
                    val bytesRes = localStorage.read(ref)
                    check(bytesRes is AppResult.Success)
                    zip.putNextEntry(ZipEntry("$FILES_PREFIX$ref"))
                    zip.write(bytesRes.data)
                    zip.closeEntry()
                }
            }

            docs.size
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(AppError.Storage("Backup export failed", it)) }
        )
    }

    private fun <T> AppResult<T>.required(): T = when (this) {
        is AppResult.Success -> data
        is AppResult.Error -> error("Storage or database operation failed")
    }

    private fun digest(input: InputStream): String = input.use {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        while (true) {
            val n = it.read(buffer)
            if (n < 0) break
            hash.update(buffer, 0, n)
        }
        hash.digest().joinToString("") { b -> "%02x".format(b) }
    }

    suspend fun restoreBackup(
        inputStream: InputStream,
        preview: Boolean = false,
        repairMissing: Boolean = false,
        includeDuplicates: Boolean = false
    ): AppResult<BackupRestoreSummary> = withContext(dispatchers.io) {
        val dir = File(scratch ?: File(System.getProperty("java.io.tmpdir")), "restore-" + java.util.UUID.randomUUID())
        try {
            check(dir.mkdirs())
            val files = mutableMapOf<String, File>()
            var total = 0L
            ZipInputStream(inputStream).use { zip ->
                val buffer = ByteArray(65536)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    require(files.size < 100000 && !entry.isDirectory && name !in files)
                    require(name == MANIFEST_ENTRY || name.startsWith(FILES_PREFIX))
                    require(name.split('/').all { it.isNotBlank() && it != ".." && it != "." && '\\' !in it })
                    // Archive names are never used as filesystem paths.
                    val file = File(dir, files.size.toString())
                    files[name] = file
                    file.outputStream().use { out ->
                        var size = 0L
                        while (true) {
                            val n = zip.read(buffer)
                            if (n < 0) break
                            size += n
                            total += n
                            require(size <= (if (name == MANIFEST_ENTRY) 32L else 256L) * 1024 * 1024)
                            require(total <= 16L * 1024 * 1024 * 1024)
                            out.write(buffer, 0, n)
                        }
                    }
                }
            }
            val manifest = JSONObject(files.getValue(MANIFEST_ENTRY).readText())
            require(manifest.getInt("version") == 1)
            val result = if (database == null || preview) {
                restore(manifest, files, preview, repairMissing, includeDuplicates)
            } else database.withTransaction {
                restore(manifest, files, false, repairMissing, includeDuplicates)
            }
            AppResult.Success(result)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (e: Exception) {
            AppResult.Error(AppError.Storage("Restore stopped. Check the backup, available space and file access.", e))
        } finally {
            dir.deleteRecursively()
        }
    }

    private suspend fun restore(
        manifest: JSONObject, files: Map<String, File>, preview: Boolean,
        repairMissing: Boolean, includeDuplicates: Boolean
    ): BackupRestoreSummary {
        var filesRestored = 0
        var skipped = 0
        var repairs = 0
        val conflicts = mutableListOf<String>()
        val duplicates = mutableListOf<String>()
        val fingerprints = mutableSetOf<String>()
        val active = documentDao.getAllActive()
        val knownPages = mutableMapOf<String, String>()
        for (doc in documentDao.observeDeleted().first().filter { it.isDeleted }) {
            pageRepository.getByDocument(doc.id).required().forEach { knownPages[it.id] = doc.id }
        }
        for (doc in active) {
            val pages = pageRepository.getByDocument(doc.id).required().sortedBy { it.pageOrder }
            pages.forEach { knownPages[it.id] = doc.id }
            val hashes = pages.mapNotNull { page ->
                val ref = page.processedImagePath ?: page.originalImagePath ?: return@mapNotNull null
                (localStorage.read(ref) as? AppResult.Success)?.data?.let { digest(it.inputStream()) }
            }
            if (hashes.isNotEmpty() && hashes.size == pages.size) fingerprints += hashes.joinToString()
        }
        val accepted = mutableSetOf<String>()
        val ids = mutableSetOf<String>()
        val validId = Regex("[a-zA-Z0-9_-]{1,160}")
        val foldersArr = manifest.optJSONArray("folders") ?: JSONArray()
        val folders = List(foldersArr.length()) { i ->
            val f = foldersArr.getJSONObject(i)
            Folder(id = f.getString("id"), name = f.getString("name"),
                parentId = f.optString("parentId").ifEmpty { null },
                createdAt = f.getLong("createdAt"), updatedAt = f.getLong("updatedAt"))
        }
        val remaining = folders.associateBy { it.id }.toMutableMap()
        require(remaining.size == folders.size)
        val knownFolders = folderDao.observeAll().first().associateBy { it.id }.toMutableMap()
        var foldersRestored = 0
        while (remaining.isNotEmpty()) {
            val ready = remaining.values.filter { it.parentId == null || it.parentId in knownFolders }
            require(ready.isNotEmpty())
            for (folder in ready) {
                require(folder.id.matches(validId) && folder.name.isNotBlank() && folder.id != folder.parentId)
                val known = knownFolders[folder.id]
                if (known == null) {
                    if (!preview) folderRepository.save(folder).required()
                    knownFolders[folder.id] = folder.toEntity()
                    foldersRestored++
                } else require(known.name == folder.name && known.parentId == folder.parentId)
                remaining.remove(folder.id)
            }
        }

        val docsArr = manifest.getJSONArray("documents")
        var docsRestored = 0
        for (i in 0 until docsArr.length()) {
            val d = docsArr.getJSONObject(i)
            val docId = d.getString("id")
            val tagsArr = d.optJSONArray("tags") ?: JSONArray()
            val tags = List(tagsArr.length()) { idx -> tagsArr.getString(idx) }

            require(validId.matches(docId) && ids.add(docId))
            val existing = documentDao.getById(docId)
            val title = d.getString("title")
            require(title.isNotBlank())
            val incoming = d.getJSONArray("pages")
            require(incoming.length() == d.getInt("pageCount"))
            require(!d.has("folderId") || d.getString("folderId") in knownFolders)
            val refs = linkedMapOf<String, File>()
            val pageIds = mutableSetOf<String>()
            val signatures = mutableListOf<Pair<Int, String>>()
            var differs = false
            for (j in 0 until incoming.length()) {
                val page = incoming.getJSONObject(j)
                val id = page.getString("id")
                require(validId.matches(id) && pageIds.add(id))
                require(knownPages.getOrPut(id) { docId } == docId)
                val paths = listOf("originalImagePath", "processedImagePath").mapNotNull {
                    page.optString(it).takeIf(String::isNotEmpty)
                }
                for (ref in paths) {
                    require(ref.startsWith("documents/$docId/pages/$id/"))
                    require(ref.removePrefix("documents/$docId/pages/$id/").matches(Regex("[a-zA-Z0-9_.-]+")))
                    refs[ref] = files.getValue(FILES_PREFIX + ref).also { require(it.length() > 0) }
                }
                val file = refs.getValue(paths.last())
                signatures += page.getInt("pageOrder") to digest(file.inputStream())
            }
            val key = signatures.sortedBy { it.first }.joinToString { it.second }
            val missing = refs.filter { (ref, file) ->
                if (!localStorage.exists(ref).required()) true else {
                    if (digest(localStorage.read(ref).required().inputStream()) != digest(file.inputStream())) differs = true
                    false
                }
            }
            if (existing != null) {
                val local = pageRepository.getByDocument(docId).required()
                val same = !differs && !existing.isDeleted && existing.title == title &&
                    existing.updatedAt == d.getLong("updatedAt") && existing.folderId == d.optString("folderId").ifEmpty { null } &&
                    existing.isFavorite == d.optBoolean("isFavorite") &&
                    existing.category == d.optString("category").ifEmpty { null } &&
                    local.map { it.id }.toSet() == pageIds &&
                    local.all { page -> (0 until incoming.length()).any { index ->
                        val saved = incoming.getJSONObject(index)
                        saved.getString("id") == page.id && saved.getInt("pageOrder") == page.pageOrder &&
                            saved.optString("processingSettingsJson").ifEmpty { null } == page.processingSettingsJson
                    } } &&
                    local.flatMap { listOfNotNull(it.originalImagePath, it.processedImagePath) }.toSet() == refs.keys
                if (!same) { conflicts += title; continue }
                if (missing.isEmpty()) { skipped++; continue }
                repairs++
                if (!repairMissing) continue
            } else {
                if (differs) { conflicts += title; continue }
                if (key.isNotEmpty() && !fingerprints.add(key)) {
                    duplicates += title
                    if (!includeDuplicates) continue
                }
            }
            if (!preview) for ((ref, file) in missing) {
                file.inputStream().use { localStorage.save(ref, it, overwrite = false).required() }
                check(digest(localStorage.read(ref).required().inputStream()) == digest(file.inputStream()))
                filesRestored++
            }
            if (existing != null) continue
            accepted += docId
            if (preview) { docsRestored++; continue }
            documentRepository.save(
                Document(
                    id = docId,
                    title = d.getString("title"),
                    documentType = d.optString("documentType", "scan"),
                    category = d.optString("category", "").ifEmpty { null },
                    description = d.optString("description", "").ifEmpty { null },
                    createdAt = d.getLong("createdAt"),
                    updatedAt = d.getLong("updatedAt"),
                    isArchived = d.optBoolean("isArchived"),
                    documentDate = d.optLong("documentDate").takeIf { d.has("documentDate") },
                    scannedAt = d.optLong("scannedAt").takeIf { d.has("scannedAt") && !d.isNull("scannedAt") },
                    folderId = d.optString("folderId", "").ifEmpty { null },
                    isFavorite = d.optBoolean("isFavorite", false),
                    pageCount = d.optInt("pageCount", 0),
                    tags = tags,
                    ocrStatus = runCatching {
                        OcrStatus.valueOf(d.optString("ocrStatus", "NOT_STARTED"))
                    }.getOrDefault(OcrStatus.NOT_STARTED),
                    storageProvider = StorageProvider.LOCAL,
                    storageReference = "documents/$docId",
                    syncStatus = SyncStatus.LOCAL_ONLY
                )
            ).required()

            val pagesArr = d.optJSONArray("pages") ?: JSONArray()
            val pages = mutableListOf<DocumentPage>()
            for (pIdx in 0 until pagesArr.length()) {
                val p = pagesArr.getJSONObject(pIdx)
                pages.add(
                    DocumentPage(
                        id = p.getString("id"),
                        documentId = docId,
                        pageOrder = p.getInt("pageOrder"),
                        storageProvider = StorageProvider.LOCAL,
                        originalImagePath = p.optString("originalImagePath", "").ifEmpty { null },
                        processedImagePath = p.optString("processedImagePath", "").ifEmpty { null },
                        widthPx = p.optInt("widthPx").takeIf { p.has("widthPx") && !p.isNull("widthPx") },
                        heightPx = p.optInt("heightPx").takeIf { p.has("heightPx") && !p.isNull("heightPx") },
                        rotationDegrees = p.optInt("rotationDegrees", 0),
                        processingSettingsJson = p.optString("processingSettingsJson", "").ifEmpty { null },
                        createdAt = p.getLong("createdAt")
                    )
                )
            }
            if (pages.isNotEmpty()) {
                pageRepository.savePages(docId, pages).required()
            }

            d.optJSONObject("metadata")?.let { m ->
                val customObj = m.optJSONObject("customFields")
                val customMap = mutableMapOf<String, String>()
                if (customObj != null) {
                    customObj.keys().forEach { key -> customMap[key] = customObj.getString(key) }
                }
                val verified = m.optBoolean("isUserVerified", false)
                metadataRepository.saveMetadata(
                    DocumentMetadata(
                        documentId = docId,
                        title = m.optString("title", "").ifEmpty { null },
                        category = m.optString("category", "").ifEmpty { null },
                        documentDate = m.optLong("documentDate").takeIf { m.has("documentDate") },
                        expiryDate = m.optLong("expiryDate").takeIf { m.has("expiryDate") },
                        confidenceScore = m.optDouble("confidenceScore").toFloat().takeIf { it.isFinite() },
                        issuer = m.optString("issuer", "").ifEmpty { null },
                        recipient = m.optString("recipient", "").ifEmpty { null },
                        referenceNumber = m.optString("referenceNumber", "").ifEmpty { null },
                        accountOrPolicyNumber = m.optString("accountOrPolicyNumber", "").ifEmpty { null },
                        tags = m.optJSONArray("tags")?.let { values ->
                            List(values.length()) { values.getString(it) }
                        } ?: tags,
                        ocrText = m.optString("ocrText", "").ifEmpty { null },
                        customFields = customMap,
                        metadataSource = MetadataSource.entries.firstOrNull { it.name == m.optString("metadataSource") }
                            ?: if (verified) MetadataSource.USER_VERIFIED else MetadataSource.AUTO_GENERATED,
                        isUserVerified = verified,
                        updatedAt = m.optLong("updatedAt", System.currentTimeMillis())
                    )
                ).required()
            }
            docsRestored++
        }

        val existingGroups = groupDao.observeAllGroups().first().map { it.id }.toSet()
        val groupsArr = manifest.optJSONArray("groups") ?: JSONArray()
        var groupsRestored = 0
        for (i in 0 until groupsArr.length()) {
            val g = groupsArr.getJSONObject(i)
            val groupId = g.getString("id")
            require(groupId.matches(validId))
            if (preview) continue
            if (groupId in existingGroups) {
                val members = g.getJSONArray("documentIds")
                val newIds = List(members.length()) { members.getString(it) }.intersect(accepted)
                if (newIds.isNotEmpty()) groupRepository.addDocumentsToGroup(groupId, newIds).required()
                continue
            }
            groupRepository.saveGroup(
                DocumentGroup(
                    id = groupId,
                    name = g.getString("name"),
                    description = g.optString("description", "").ifEmpty { null },
                    createdAt = g.getLong("createdAt")
                )
            ).required()
            val docIdsArr = g.optJSONArray("documentIds") ?: JSONArray()
            val docIds = (0 until docIdsArr.length()).map { docIdsArr.getString(it) }.toSet()
            if (docIds.any { it in accepted }) groupRepository.addDocumentsToGroup(groupId, docIds.intersect(accepted)).required()
            groupsRestored++
        }

        return BackupRestoreSummary(docsRestored, foldersRestored, groupsRestored,
            filesRestored, skipped, conflicts, repairs, duplicates)
    }

    companion object {
        private const val MANIFEST_ENTRY = "manifest.json"
        private const val FILES_PREFIX = "files/"
    }
}
