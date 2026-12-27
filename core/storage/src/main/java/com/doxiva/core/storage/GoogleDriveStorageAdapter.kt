package com.doxiva.core.storage

import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.common.DefaultDispatcherProvider
import com.doxiva.core.common.DispatcherProvider
import com.doxiva.core.model.StorageProvider
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Provides a valid OAuth access token for Drive API requests.
 */
interface DriveTokenProvider {
    suspend fun getValidAccessToken(): AppResult<String>
    fun markTokenExpired()
}

/**
 * Persists mappings between local references (document/page IDs) and remote Drive file IDs.
 */
data class RemoteFileMapping(
    val localReference: String,
    val documentId: String? = null,
    val pageId: String? = null,
    val remoteFileId: String,
    val remoteParentId: String? = null,
    val remoteRevision: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

interface RemoteMappingStore {
    suspend fun getByLocalReference(localReference: String): RemoteFileMapping?
    suspend fun upsert(mapping: RemoteFileMapping)
    suspend fun deleteByLocalReference(localReference: String)
}

data class DriveHttpResponse(
    val statusCode: Int,
    val body: ByteArray,
    val headers: Map<String, String> = emptyMap()
)

/**
 * Decoupled HTTP transport for Drive REST API v3 (enables deterministic JVM unit testing).
 */
interface DriveTransport {
    suspend fun request(
        method: String,
        url: String,
        accessToken: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null
    ): DriveHttpResponse
}

class HttpUrlConnectionDriveTransport(
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider()
) : DriveTransport {

    override suspend fun request(
        method: String,
        url: String,
        accessToken: String,
        headers: Map<String, String>,
        body: ByteArray?
    ): DriveHttpResponse = withContext(dispatchers.io) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = if (method == "PATCH") "POST" else method
            if (method == "PATCH") {
                setRequestProperty("X-HTTP-Method-Override", "PATCH")
            }
            connectTimeout = 20_000
            readTimeout = 30_000
            setRequestProperty("Authorization", "Bearer $accessToken")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (body != null) {
                doOutput = true
                setFixedLengthStreamingMode(body.size)
            }
        }

        try {
            if (body != null) {
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..399) conn.inputStream else conn.errorStream
            val respBytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            val respHeaders = mutableMapOf<String, String>()
            conn.headerFields.forEach { (k, v) ->
                if (k != null && v.isNotEmpty()) {
                    respHeaders[k.lowercase()] = v.first()
                }
            }
            DriveHttpResponse(code, respBytes, respHeaders)
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Google Drive [StorageAdapter] implementation using Drive REST API v3 with
 * resumable uploads, progress reporting, token-expiry handling, and [RemoteMappingStore].
 */
class GoogleDriveStorageAdapter(
    private val tokenProvider: DriveTokenProvider,
    private val mappingStore: RemoteMappingStore,
    private val transport: DriveTransport = HttpUrlConnectionDriveTransport(),
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider(),
    private val onTransferProgress: (Float) -> Unit = {}
) : StorageAdapter {

    override val provider: StorageProvider = StorageProvider.GOOGLE_DRIVE

    override suspend fun save(
        reference: String,
        input: InputStream,
        overwrite: Boolean
    ): AppResult<StoredObjectInfo> = withContext(dispatchers.io) {
        val normalized = normalize(reference)
        if (normalized.isEmpty()) {
            return@withContext AppResult.Error(AppError.Validation("Invalid storage reference"))
        }

        val existing = mappingStore.getByLocalReference(normalized)
        if (existing != null && !overwrite) {
            return@withContext AppResult.Error(
                AppError.Validation("Remote file already exists for $normalized and overwrite is disabled")
            )
        }

        val bytes = input.readBytes()
        if (existing != null && overwrite) {
            return@withContext uploadResumable(
                normalized = normalized,
                bytes = bytes,
                existingFileId = existing.remoteFileId,
                parentId = existing.remoteParentId
            )
        }

        val parentPath = normalized.substringBeforeLast('/', "")
        val parentId = if (parentPath.isNotEmpty()) {
            when (val folderRes = ensureFolderHierarchy(parentPath)) {
                is AppResult.Success -> folderRes.data
                is AppResult.Error -> return@withContext folderRes
            }
        } else {
            null
        }

        uploadResumable(
            normalized = normalized,
            bytes = bytes,
            existingFileId = null,
            parentId = parentId
        )
    }

    override suspend fun read(reference: String): AppResult<ByteArray> = withContext(dispatchers.io) {
        val normalized = normalize(reference)
        val mapping = mappingStore.getByLocalReference(normalized)
            ?: return@withContext AppResult.Error(AppError.NotFound("No Drive mapping for $normalized"))

        val url = "$DRIVE_API_BASE/files/${mapping.remoteFileId}?alt=media"
        executeWithAuth("GET", url).let { res ->
            when (res) {
                is AppResult.Success -> {
                    onTransferProgress(1f)
                    AppResult.Success(res.data.body)
                }
                is AppResult.Error -> res
            }
        }
    }

    override suspend fun update(reference: String, input: InputStream): AppResult<StoredObjectInfo> =
        withContext(dispatchers.io) {
            val normalized = normalize(reference)
            val mapping = mappingStore.getByLocalReference(normalized)
                ?: return@withContext AppResult.Error(AppError.NotFound("Cannot update missing remote file: $normalized"))

            val bytes = input.readBytes()
            uploadResumable(
                normalized = normalized,
                bytes = bytes,
                existingFileId = mapping.remoteFileId,
                parentId = mapping.remoteParentId
            )
        }

    override suspend fun delete(reference: String): AppResult<Unit> = withContext(dispatchers.io) {
        val normalized = normalize(reference)
        val mapping = mappingStore.getByLocalReference(normalized)
            ?: return@withContext AppResult.Error(AppError.NotFound("No Drive mapping for $normalized"))

        val url = "$DRIVE_API_BASE/files/${mapping.remoteFileId}"
        when (val res = executeWithAuth("DELETE", url)) {
            is AppResult.Success -> {
                mappingStore.deleteByLocalReference(normalized)
                AppResult.Success(Unit)
            }
            is AppResult.Error -> {
                if (res.error is AppError.NotFound) {
                    mappingStore.deleteByLocalReference(normalized)
                }
                res
            }
        }
    }

    override suspend fun exists(reference: String): AppResult<Boolean> = withContext(dispatchers.io) {
        val normalized = normalize(reference)
        val mapping = mappingStore.getByLocalReference(normalized) ?: return@withContext AppResult.Success(false)
        val url = "$DRIVE_API_BASE/files/${mapping.remoteFileId}?fields=id,trashed"
        when (val res = executeWithAuth("GET", url)) {
            is AppResult.Success -> {
                val json = JSONObject(String(res.data.body, Charsets.UTF_8))
                AppResult.Success(!json.optBoolean("trashed", false))
            }
            is AppResult.Error -> {
                if (res.error is AppError.NotFound) AppResult.Success(false) else res
            }
        }
    }

    override suspend fun list(directoryReference: String): AppResult<List<StoredObjectInfo>> =
        withContext(dispatchers.io) {
            val normalizedDir = normalize(directoryReference)
            val parentId = if (normalizedDir.isEmpty()) {
                "root"
            } else {
                mappingStore.getByLocalReference(normalizedDir)?.remoteFileId
                    ?: return@withContext AppResult.Error(AppError.NotFound("Folder not mapped: $normalizedDir"))
            }

            val query = URLEncoder.encode("'$parentId' in parents and trashed = false", "UTF-8")
            val entries = mutableListOf<Pair<StoredObjectInfo, String>>()
            var token = ""
            do {
                val url = "$DRIVE_API_BASE/files?q=$query&pageSize=1000&fields=nextPageToken,files(id,name,mimeType,size,modifiedTime)" +
                    if (token.isEmpty()) "" else "&pageToken=" + URLEncoder.encode(token, "UTF-8")
                val res = executeWithAuth("GET", url)
                if (res is AppResult.Error) return@withContext res
                val json = JSONObject(String((res as AppResult.Success).data.body, Charsets.UTF_8))
                val files = json.optJSONArray("files") ?: JSONArray()
                for (i in 0 until files.length()) {
                    val obj = files.getJSONObject(i)
                    val name = obj.getString("name")
                    if (name in listOf(".", "..") || name.isBlank() || '/' in name || '\\' in name) continue
                    val ref = if (normalizedDir.isEmpty()) name else "$normalizedDir/$name"
                    entries += StoredObjectInfo(ref, provider, obj.optLong("size", 0L), System.currentTimeMillis(),
                        obj.optString("mimeType") == FOLDER_MIME_TYPE) to obj.getString("id")
                }
                token = json.optString("nextPageToken")
            } while (token.isNotEmpty())
            for ((ref, matches) in entries.groupBy { it.first.reference }) {
                if (ref != "documents" && !ref.startsWith("documents/")) continue
                val known = mappingStore.getByLocalReference(ref)
                if (matches.size > 1 || known != null && known.remoteFileId != matches.single().second) {
                    return@withContext AppResult.Error(AppError.Validation("Ambiguous Drive backup. Check the selected account and duplicate names."))
                }
                if (known == null) mappingStore.upsert(RemoteFileMapping(localReference = ref,
                    documentId = extractDocumentId(ref), remoteFileId = matches.single().second, remoteParentId = parentId))
            }
            AppResult.Success(entries.map { it.first })
        }

    override suspend fun createFolder(folderReference: String): AppResult<StoredObjectInfo> =
        withContext(dispatchers.io) {
            val normalized = normalize(folderReference)
            if (normalized.isEmpty()) {
                return@withContext AppResult.Error(AppError.Validation("Folder reference cannot be empty"))
            }
            when (val res = ensureFolderHierarchy(normalized)) {
                is AppResult.Success -> AppResult.Success(
                    StoredObjectInfo(
                        reference = normalized,
                        provider = provider,
                        sizeBytes = 0L,
                        modifiedAt = System.currentTimeMillis(),
                        isDirectory = true
                    )
                )
                is AppResult.Error -> res
            }
        }

    override suspend fun move(
        sourceReference: String,
        destinationReference: String,
        overwrite: Boolean
    ): AppResult<StoredObjectInfo> = withContext(dispatchers.io) {
        val srcNorm = normalize(sourceReference)
        val dstNorm = normalize(destinationReference)
        val srcMap = mappingStore.getByLocalReference(srcNorm)
            ?: return@withContext AppResult.Error(AppError.NotFound("Source not mapped: $srcNorm"))

        val dstParentPath = dstNorm.substringBeforeLast('/', "")
        val newParentId = if (dstParentPath.isNotEmpty()) {
            when (val folderRes = ensureFolderHierarchy(dstParentPath)) {
                is AppResult.Success -> folderRes.data
                is AppResult.Error -> return@withContext folderRes
            }
        } else {
            null
        }

        val newName = dstNorm.substringAfterLast('/')
        val body = JSONObject().put("name", newName).toString().toByteArray(Charsets.UTF_8)
        val parentQuery = buildString {
            if (newParentId != null && newParentId != srcMap.remoteParentId) {
                append("?addParents=$newParentId")
                if (srcMap.remoteParentId != null) {
                    append("&removeParents=${srcMap.remoteParentId}")
                }
            }
        }
        val url = "$DRIVE_API_BASE/files/${srcMap.remoteFileId}$parentQuery"
        when (val res = executeWithAuth("PATCH", url, mapOf("Content-Type" to "application/json"), body)) {
            is AppResult.Success -> {
                mappingStore.deleteByLocalReference(srcNorm)
                mappingStore.upsert(
                    srcMap.copy(
                        localReference = dstNorm,
                        remoteParentId = newParentId ?: srcMap.remoteParentId,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                getInfo(dstNorm)
            }
            is AppResult.Error -> res
        }
    }

    override suspend fun copy(
        sourceReference: String,
        destinationReference: String,
        overwrite: Boolean
    ): AppResult<StoredObjectInfo> = withContext(dispatchers.io) {
        val srcNorm = normalize(sourceReference)
        val dstNorm = normalize(destinationReference)
        val srcMap = mappingStore.getByLocalReference(srcNorm)
            ?: return@withContext AppResult.Error(AppError.NotFound("Source not mapped: $srcNorm"))

        if (!overwrite && mappingStore.getByLocalReference(dstNorm) != null) {
            return@withContext AppResult.Error(AppError.Validation("Destination already exists: $dstNorm"))
        }

        val dstParentPath = dstNorm.substringBeforeLast('/', "")
        val newParentId = if (dstParentPath.isNotEmpty()) {
            when (val folderRes = ensureFolderHierarchy(dstParentPath)) {
                is AppResult.Success -> folderRes.data
                is AppResult.Error -> return@withContext folderRes
            }
        } else {
            null
        }

        val payload = JSONObject().put("name", dstNorm.substringAfterLast('/'))
        if (newParentId != null) {
            payload.put("parents", JSONArray().put(newParentId))
        }
        val url = "$DRIVE_API_BASE/files/${srcMap.remoteFileId}/copy"
        when (val res = executeWithAuth("POST", url, mapOf("Content-Type" to "application/json"), payload.toString().toByteArray())) {
            is AppResult.Success -> {
                val json = JSONObject(String(res.data.body, Charsets.UTF_8))
                val newRemoteId = json.getString("id")
                mappingStore.upsert(
                    RemoteFileMapping(
                        localReference = dstNorm,
                        documentId = extractDocumentId(dstNorm),
                        pageId = extractPageId(dstNorm),
                        remoteFileId = newRemoteId,
                        remoteParentId = newParentId
                    )
                )
                getInfo(dstNorm)
            }
            is AppResult.Error -> res
        }
    }

    override suspend fun getInfo(reference: String): AppResult<StoredObjectInfo> = withContext(dispatchers.io) {
        val normalized = normalize(reference)
        val mapping = mappingStore.getByLocalReference(normalized)
            ?: return@withContext AppResult.Error(AppError.NotFound("No Drive mapping for $normalized"))

        val url = "$DRIVE_API_BASE/files/${mapping.remoteFileId}?fields=id,name,mimeType,size,modifiedTime"
        when (val res = executeWithAuth("GET", url)) {
            is AppResult.Success -> {
                val json = JSONObject(String(res.data.body, Charsets.UTF_8))
                AppResult.Success(
                    StoredObjectInfo(
                        reference = normalized,
                        provider = provider,
                        sizeBytes = json.optString("size", "0").toLongOrNull() ?: 0L,
                        modifiedAt = runCatching { java.time.Instant.parse(json.getString("modifiedTime")).toEpochMilli() }.getOrDefault(0L),
                        isDirectory = json.optString("mimeType") == FOLDER_MIME_TYPE
                    )
                )
            }
            is AppResult.Error -> res
        }
    }

    override suspend fun getUsage(): AppResult<StorageUsage> = withContext(dispatchers.io) {
        val url = "$DRIVE_API_BASE/about?fields=storageQuota"
        when (val res = executeWithAuth("GET", url)) {
            is AppResult.Success -> {
                val json = JSONObject(String(res.data.body, Charsets.UTF_8))
                val quota = json.optJSONObject("storageQuota")
                val used = quota?.optString("usage", "0")?.toLongOrNull() ?: 0L
                val limit = quota?.optString("limit", "0")?.toLongOrNull() ?: 0L
                AppResult.Success(StorageUsage(usedBytes = used, availableBytes = (limit - used).coerceAtLeast(0L)))
            }
            is AppResult.Error -> res
        }
    }

    private suspend fun uploadResumable(
        normalized: String,
        bytes: ByteArray,
        existingFileId: String?,
        parentId: String?
    ): AppResult<StoredObjectInfo> {
        val fileName = normalized.substringAfterLast('/')
        val metadata = JSONObject().put("name", fileName)
        if (existingFileId == null && parentId != null) {
            metadata.put("parents", JSONArray().put(parentId))
        }

        val initUrl = if (existingFileId != null) {
            "$DRIVE_UPLOAD_BASE/files/$existingFileId?uploadType=resumable"
        } else {
            "$DRIVE_UPLOAD_BASE/files?uploadType=resumable"
        }
        val initMethod = if (existingFileId != null) "PATCH" else "POST"
        val initHeaders = mapOf(
            "Content-Type" to "application/json; charset=UTF-8",
            "X-Upload-Content-Length" to bytes.size.toString()
        )

        val sessionRes = executeWithAuth(
            method = initMethod,
            url = initUrl,
            headers = initHeaders,
            body = metadata.toString().toByteArray(Charsets.UTF_8)
        )
        if (sessionRes is AppResult.Error) return sessionRes

        val uploadUri = sessionRes.let { (it as AppResult.Success).data.headers["location"] }
            ?: return AppResult.Error(AppError.Storage("Drive resumable upload session URL missing"))

        onTransferProgress(0.1f)
        val putHeaders = mapOf(
            "Content-Length" to bytes.size.toString(),
            "Content-Type" to "application/octet-stream"
        )
        val uploadRes = executeWithAuth("PUT", uploadUri, putHeaders, bytes)
        if (uploadRes is AppResult.Error) return uploadRes

        onTransferProgress(1f)
        val json = JSONObject(String((uploadRes as AppResult.Success).data.body, Charsets.UTF_8))
        val remoteId = json.getString("id")
        val now = System.currentTimeMillis()
        mappingStore.upsert(
            RemoteFileMapping(
                localReference = normalized,
                documentId = extractDocumentId(normalized),
                pageId = extractPageId(normalized),
                remoteFileId = remoteId,
                remoteParentId = parentId,
                remoteRevision = json.optString("version", "").ifEmpty { null },
                updatedAt = now
            )
        )

        return AppResult.Success(
            StoredObjectInfo(
                reference = normalized,
                provider = provider,
                sizeBytes = bytes.size.toLong(),
                modifiedAt = now,
                isDirectory = false
            )
        )
    }

    private suspend fun ensureFolderHierarchy(folderPath: String): AppResult<String> {
        val segments = normalize(folderPath).split('/').filter { it.isNotEmpty() }
        var currentPath = ""
        var parentId: String? = null

        for (segment in segments) {
            currentPath = if (currentPath.isEmpty()) segment else "$currentPath/$segment"
            val existing = mappingStore.getByLocalReference(currentPath)
            if (existing != null) {
                parentId = existing.remoteFileId
                continue
            }

            val payload = JSONObject()
                .put("name", segment)
                .put("mimeType", FOLDER_MIME_TYPE)
            if (parentId != null) {
                payload.put("parents", JSONArray().put(parentId))
            }

            val res = executeWithAuth(
                method = "POST",
                url = "$DRIVE_API_BASE/files",
                headers = mapOf("Content-Type" to "application/json"),
                body = payload.toString().toByteArray(Charsets.UTF_8)
            )
            if (res is AppResult.Error) return res

            val remoteId = JSONObject(String((res as AppResult.Success).data.body, Charsets.UTF_8)).getString("id")
            mappingStore.upsert(
                RemoteFileMapping(
                    localReference = currentPath,
                    documentId = extractDocumentId(currentPath),
                    remoteFileId = remoteId,
                    remoteParentId = parentId
                )
            )
            parentId = remoteId
        }

        return if (parentId != null) AppResult.Success(parentId)
        else AppResult.Error(AppError.Validation("Empty folder path"))
    }

    private suspend fun executeWithAuth(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null
    ): AppResult<DriveHttpResponse> {
        val tokenRes = tokenProvider.getValidAccessToken()
        if (tokenRes is AppResult.Error) return tokenRes
        val token = (tokenRes as AppResult.Success).data

        return try {
            val response = transport.request(method, url, token, headers, body)
            when (response.statusCode) {
                in 200..299, 308 -> AppResult.Success(response)
                401 -> {
                    tokenProvider.markTokenExpired()
                    AppResult.Error(AppError.Validation("Google Drive token expired. Please reconnect."))
                }
                403 -> AppResult.Error(AppError.Validation("Insufficient Google Drive permissions (403)"))
                404 -> AppResult.Error(AppError.NotFound("Remote Drive file not found (404)"))
                else -> AppResult.Error(
                    AppError.Storage("Google Drive API error (${response.statusCode})")
                )
            }
        } catch (e: IOException) {
            AppResult.Error(AppError.Storage("Network interruption during Google Drive operation", e))
        } catch (t: Throwable) {
            AppResult.Error(AppError.Storage("Google Drive request failed", t))
        }
    }

    private fun normalize(ref: String): String = ref.trim().replace('\\', '/').trim('/')

    private fun extractDocumentId(ref: String): String? {
        val parts = ref.split('/')
        return if (parts.size >= 2 && parts[0] == "documents") parts[1] else null
    }

    private fun extractPageId(ref: String): String? {
        val parts = ref.split('/')
        return if (parts.size >= 4 && parts[0] == "documents" && parts[2] == "pages") parts[3] else null
    }

    companion object {
        private const val DRIVE_API_BASE = "https://www.googleapis.com/drive/v3"
        private const val DRIVE_UPLOAD_BASE = "https://www.googleapis.com/upload/drive/v3"
        private const val FOLDER_MIME_TYPE = "application/vnd.google-apps.folder"
    }
}
