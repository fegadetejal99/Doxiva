package com.doxiva.core.storage

import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.model.StorageProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

class LocalStorageAdapterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createAdapter(minFreeSpaceBytes: Long = 0L): LocalStorageAdapter =
        LocalStorageAdapter(
            rootDir = tempFolder.newFolder("doxiva_storage"),
            minFreeSpaceBytes = minFreeSpaceBytes
        )

    @Test
    fun `save read update exists and delete lifecycle works`() = runTest {
        val adapter = createAdapter()
        val ref = DocumentStorageLayout.originalPageRef("doc-1", "page-1")
        val initial = "hello-scan".toByteArray()

        val saved = adapter.save(ref, ByteArrayInputStream(initial))
        assertTrue(saved is AppResult.Success)
        assertEquals(StorageProvider.LOCAL, (saved as AppResult.Success).data.provider)
        assertEquals(initial.size.toLong(), saved.data.sizeBytes)

        assertEquals(AppResult.Success(true), adapter.exists(ref))
        val readResult = adapter.read(ref)
        assertTrue(readResult is AppResult.Success)
        assertArrayEquals(initial, (readResult as AppResult.Success).data)

        val updatedBytes = "updated-scan-content".toByteArray()
        val updated = adapter.update(ref, ByteArrayInputStream(updatedBytes))
        assertTrue(updated is AppResult.Success)
        assertArrayEquals(updatedBytes, (adapter.read(ref) as AppResult.Success).data)

        assertTrue(adapter.delete(ref) is AppResult.Success)
        assertEquals(AppResult.Success(false), adapter.exists(ref))
    }

    @Test
    fun `prevent accidental overwrite and resolve unique filename`() = runTest {
        val adapter = createAdapter()
        val ref = "documents/doc-1/exports/report.pdf"

        assertTrue(adapter.save(ref, ByteArrayInputStream("v1".toByteArray())) is AppResult.Success)

        val collision = adapter.save(ref, ByteArrayInputStream("v2".toByteArray()), overwrite = false)
        assertTrue(collision is AppResult.Error && collision.error is AppError.Validation)

        val uniqueRef = adapter.resolveUniqueReference(ref)
        assertEquals(AppResult.Success("documents/doc-1/exports/report_1.pdf"), uniqueRef)
    }

    @Test
    fun `createFolder list move copy and getInfo work`() = runTest {
        val adapter = createAdapter()
        assertTrue(adapter.createFolder("documents/doc-2/pages") is AppResult.Success)

        val src = "documents/doc-2/pages/p1.jpg"
        val copied = "documents/doc-2/pages/p1_copy.jpg"
        val moved = "documents/doc-2/pages/p2.jpg"

        assertTrue(adapter.save(src, ByteArrayInputStream("img".toByteArray())) is AppResult.Success)
        assertTrue(adapter.copy(src, copied) is AppResult.Success)
        assertTrue(adapter.move(copied, moved) is AppResult.Success)

        val listing = adapter.list("documents/doc-2/pages")
        assertTrue(listing is AppResult.Success)
        assertEquals(listOf(src, moved), (listing as AppResult.Success).data.map { it.reference })

        val info = adapter.getInfo(moved)
        assertTrue(info is AppResult.Success)
        assertFalse((info as AppResult.Success).data.isDirectory)
    }

    @Test
    fun `handles missing files path traversal and interrupted writes safely`() = runTest {
        val adapter = createAdapter()

        val missingRead = adapter.read("documents/missing.jpg")
        assertTrue(missingRead is AppResult.Error && missingRead.error is AppError.NotFound)

        val missingDelete = adapter.delete("documents/missing.jpg")
        assertTrue(missingDelete is AppResult.Error && missingDelete.error is AppError.NotFound)

        val traversal = adapter.save("../escape.txt", ByteArrayInputStream("x".toByteArray()))
        assertTrue(traversal is AppResult.Error && traversal.error is AppError.Validation)

        val failingStream = object : InputStream() {
            override fun read(): Int = throw IOException("Simulated write interruption")
        }
        val interrupted = adapter.save("documents/doc-3/fail.jpg", failingStream)
        assertTrue(interrupted is AppResult.Error && interrupted.error is AppError.Storage)
        assertEquals(AppResult.Success(false), adapter.exists("documents/doc-3/fail.jpg"))
    }
}
