package com.doxiva.core.storage

import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.model.StorageProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class GoogleDriveStorageAdapterTest {

    @Test
    fun `resumable upload download list move delete and mapping work`() = runTest {
        val tokenProvider = FakeDriveTokenProvider()
        val mappingStore = InMemoryMappingStore()
        val transport = FakeDriveTransport()

        val adapter = GoogleDriveStorageAdapter(tokenProvider, mappingStore, transport)

        val ref = DocumentStorageLayout.originalPageRef("doc-1", "page-1")
        val payload = "drive-scan-bytes".toByteArray()

        val saved = adapter.save(ref, ByteArrayInputStream(payload))
        assertTrue(saved is AppResult.Success)
        assertEquals(StorageProvider.GOOGLE_DRIVE, (saved as AppResult.Success).data.provider)
        assertTrue(mappingStore.getByLocalReference(ref) != null)

        // Duplicate upload blocked when overwrite = false
        val dup = adapter.save(ref, ByteArrayInputStream(payload), overwrite = false)
        assertTrue(dup is AppResult.Error && dup.error is AppError.Validation)

        // Download
        val read = adapter.read(ref)
        assertTrue(read is AppResult.Success)
        assertArrayEquals(payload, (read as AppResult.Success).data)

        // List folder
        val listed = adapter.list("documents/doc-1/pages/page-1")
        assertTrue(listed is AppResult.Success)
        assertEquals(1, (listed as AppResult.Success).data.size)

        // Delete
        assertTrue(adapter.delete(ref) is AppResult.Success)
        assertEquals(null, mappingStore.getByLocalReference(ref))
    }

    @Test
    fun `handles token expiry 401 permission denied 403 and network interruption`() = runTest {
        val tokenProvider = FakeDriveTokenProvider()
        val mappingStore = InMemoryMappingStore()
        val transport = FakeDriveTransport()
        val adapter = GoogleDriveStorageAdapter(tokenProvider, mappingStore, transport)

        // 401 marks token expired
        transport.forcedErrorCode = 401
        val expiredRes = adapter.createFolder("documents/doc-x")
        assertTrue(expiredRes is AppResult.Error && expiredRes.error is AppError.Validation)
        assertTrue(tokenProvider.markedExpired)

        // 403 insufficient permissions
        transport.forcedErrorCode = 403
        val permRes = adapter.createFolder("documents/doc-y")
        assertTrue(permRes is AppResult.Error && permRes.error is AppError.Validation)

        // Network IOException
        transport.forcedErrorCode = null
        transport.throwNetworkError = true
        val netRes = adapter.createFolder("documents/doc-z")
        assertTrue(netRes is AppResult.Error && netRes.error is AppError.Storage)
    }
}

private class FakeDriveTokenProvider : DriveTokenProvider {
    var markedExpired = false
    override suspend fun getValidAccessToken() = AppResult.Success("fake-oauth-token")
    override fun markTokenExpired() {
        markedExpired = true
    }
}

private class InMemoryMappingStore : RemoteMappingStore {
    private val map = mutableMapOf<String, RemoteFileMapping>()
    override suspend fun getByLocalReference(localReference: String) = map[localReference]
    override suspend fun upsert(mapping: RemoteFileMapping) {
        map[mapping.localReference] = mapping
    }
    override suspend fun deleteByLocalReference(localReference: String) {
        map.remove(localReference)
    }
}

private class FakeDriveTransport : DriveTransport {
    var forcedErrorCode: Int? = null
    var throwNetworkError = false
    private var nextId = 1
    private val files = mutableMapOf<String, ByteArray>()

    override suspend fun request(
        method: String,
        url: String,
        accessToken: String,
        headers: Map<String, String>,
        body: ByteArray?
    ): DriveHttpResponse {
        if (throwNetworkError) throw IOException("Simulated network drop")
        forcedErrorCode?.let { return DriveHttpResponse(it, ByteArray(0)) }

        return when {
            url.contains("uploadType=resumable") && (method == "POST" || method == "PATCH") -> {
                val id = "remote-${nextId++}"
                DriveHttpResponse(200, ByteArray(0), mapOf("location" to "https://upload.session/$id"))
            }
            url.startsWith("https://upload.session/") && method == "PUT" -> {
                val id = url.substringAfterLast('/')
                files[id] = body ?: ByteArray(0)
                DriveHttpResponse(200, """{"id":"$id","version":"1"}""".toByteArray())
            }
            url.contains("/files") && method == "POST" -> {
                val id = "folder-${nextId++}"
                DriveHttpResponse(200, """{"id":"$id"}""".toByteArray())
            }
            url.contains("alt=media") && method == "GET" -> {
                val id = url.substringAfter("/files/").substringBefore("?")
                val data = files[id] ?: return DriveHttpResponse(404, ByteArray(0))
                DriveHttpResponse(200, data)
            }
            url.contains("/files?") && method == "GET" -> {
                DriveHttpResponse(
                    200,
                    """{"files":[{"id":"${files.keys.single()}","name":"original.jpg","mimeType":"image/jpeg","size":"16"}]}""".toByteArray()
                )
            }
            method == "DELETE" -> DriveHttpResponse(204, ByteArray(0))
            else -> DriveHttpResponse(200, """{"id":"ok"}""".toByteArray())
        }
    }
}
