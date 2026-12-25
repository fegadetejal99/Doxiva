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
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupRestoreSummary(
    val documentsRestored: Int,
    val foldersRestored: Int,
    val groupsRestored: Int,
    val filesRestored: Int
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
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider()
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
                val pages = (pageRepository.getByDocument(doc.id) as? AppResult.Success)?.data.orEmpty()
                val meta = (metadataRepository.getMetadata(doc.id) as? AppResult.Success)?.data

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
                    if (bytesRes is AppResult.Success) {
                        zip.putNextEntry(ZipEntry("$FILES_PREFIX$ref"))
                        zip.write(bytesRes.data)
                        zip.closeEntry()
                    }
                }
            }

            docs.size
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(AppError.Storage("Backup export failed", it)) }
        )
    }

    suspend fun restoreBackup(inputStream: InputStream): AppResult<BackupRestoreSummary> =
        withContext(dispatchers.io) {
            runCatching {
                var manifestBytes: ByteArray? = null
                val extractedFiles = mutableMapOf<String, ByteArray>()

                ZipInputStream(inputStream).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (!entry.isDirectory) {
                            val content = zip.readBytes()
                            if (entry.name == MANIFEST_ENTRY) {
                                manifestBytes = content
                            } else if (entry.name.startsWith(FILES_PREFIX)) {
                                val ref = entry.name.removePrefix(FILES_PREFIX)
                                extractedFiles[ref] = content
                            }
                        }
                        zip.closeEntry()
                    }
                }

                val rawManifest = manifestBytes
                    ?: return@withContext AppResult.Error(AppError.Validation("Invalid backup archive: manifest missing"))
                val manifest = JSONObject(String(rawManifest, Charsets.UTF_8))

                var filesRestored = 0
                for ((ref, bytes) in extractedFiles) {
                    val exists = (localStorage.exists(ref) as? AppResult.Success)?.data ?: false
                    val res = ByteArrayInputStream(bytes).use { localStorage.save(ref, it, overwrite = !exists) }
                    if (res is AppResult.Success) filesRestored++
                }

                val foldersArr = manifest.optJSONArray("folders") ?: JSONArray()
                var foldersRestored = 0
                for (i in 0 until foldersArr.length()) {
                    val f = foldersArr.getJSONObject(i)
                    folderRepository.save(
                        Folder(
                            id = f.getString("id"),
                            name = f.getString("name"),
                            parentId = f.optString("parentId", "").ifEmpty { null },
                            createdAt = f.getLong("createdAt"),
                            updatedAt = f.getLong("updatedAt")
                        )
                    )
                    foldersRestored++
                }

                val docsArr = manifest.optJSONArray("documents") ?: JSONArray()
                var docsRestored = 0
                for (i in 0 until docsArr.length()) {
                    val d = docsArr.getJSONObject(i)
                    val docId = d.getString("id")
                    val tagsArr = d.optJSONArray("tags") ?: JSONArray()
                    val tags = List(tagsArr.length()) { idx -> tagsArr.getString(idx) }

                    documentRepository.save(
                        Document(
                            id = docId,
                            title = d.getString("title"),
                            documentType = d.optString("documentType", "scan"),
                            category = d.optString("category", "").ifEmpty { null },
                            description = d.optString("description", "").ifEmpty { null },
                            createdAt = d.getLong("createdAt"),
                            updatedAt = d.getLong("updatedAt"),
                            scannedAt = d.optLong("scannedAt").takeIf { d.has("scannedAt") && !d.isNull("scannedAt") },
                            folderId = d.optString("folderId", "").ifEmpty { null },
                            isFavorite = d.optBoolean("isFavorite", false),
                            pageCount = d.optInt("pageCount", 0),
                            tags = tags,
                            ocrStatus = runCatching {
                                OcrStatus.valueOf(d.optString("ocrStatus", "NOT_STARTED"))
                            }.getOrDefault(OcrStatus.NOT_STARTED),
                            storageProvider = StorageProvider.LOCAL,
                            storageReference = d.optString("storageReference", "").ifEmpty { null },
                            syncStatus = SyncStatus.LOCAL_ONLY
                        )
                    )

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
                        pageRepository.savePages(docId, pages)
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
                                issuer = m.optString("issuer", "").ifEmpty { null },
                                recipient = m.optString("recipient", "").ifEmpty { null },
                                referenceNumber = m.optString("referenceNumber", "").ifEmpty { null },
                                accountOrPolicyNumber = m.optString("accountOrPolicyNumber", "").ifEmpty { null },
                                tags = tags,
                                ocrText = m.optString("ocrText", "").ifEmpty { null },
                                customFields = customMap,
                                metadataSource = if (verified) MetadataSource.USER_VERIFIED else MetadataSource.AUTO_GENERATED,
                                isUserVerified = verified,
                                updatedAt = m.optLong("updatedAt", System.currentTimeMillis())
                            )
                        )
                    }
                    docsRestored++
                }

                val groupsArr = manifest.optJSONArray("groups") ?: JSONArray()
                var groupsRestored = 0
                for (i in 0 until groupsArr.length()) {
                    val g = groupsArr.getJSONObject(i)
                    val groupId = g.getString("id")
                    groupRepository.saveGroup(
                        DocumentGroup(
                            id = groupId,
                            name = g.getString("name"),
                            description = g.optString("description", "").ifEmpty { null },
                            createdAt = g.getLong("createdAt")
                        )
                    )
                    val docIdsArr = g.optJSONArray("documentIds") ?: JSONArray()
                    val docIds = (0 until docIdsArr.length()).map { docIdsArr.getString(it) }.toSet()
                    groupRepository.addDocumentsToGroup(groupId, docIds)
                    groupsRestored++
                }

                BackupRestoreSummary(
                    documentsRestored = docsRestored,
                    foldersRestored = foldersRestored,
                    groupsRestored = groupsRestored,
                    filesRestored = filesRestored
                )
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(AppError.Storage("Backup restore failed", it)) }
            )
        }

    companion object {
        private const val MANIFEST_ENTRY = "manifest.json"
        private const val FILES_PREFIX = "files/"
    }
}
