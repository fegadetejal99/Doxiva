package com.doxiva.app

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract as DC
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.doxiva.core.common.AppResult
import com.doxiva.core.model.Document
import com.doxiva.core.model.Folder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** Run only in a disposable emulator application with the .foldertest applicationId suffix. */
class FolderSyncTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation()

    private fun selectTree(): Uri {
        val dir = "DoxivaTest-" + UUID.randomUUID().toString().take(8)
        inst.uiAutomation.executeShellCommand("mkdir /sdcard/Documents/$dir").use {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()
        }
        val result = ArrayBlockingQueue<Uri>(1)
        ui.runOnUiThread {
            val picker = ui.activity.activityResultRegistry.register(dir, ActivityResultContracts.OpenDocumentTree()) {
                if (it != null) result.offer(it)
            }
            picker.launch(DC.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents/$dir"))
        }
        fun click(text: String, required: String? = null) {
            repeat(60) {
                Thread.sleep(250)
                val root = inst.uiAutomation.rootInActiveWindow ?: return@repeat
                if (required != null && root.findAccessibilityNodeInfosByText(required).isEmpty()) return@repeat
                val button = root.findAccessibilityNodeInfosByText(text).firstOrNull {
                    it.text?.toString().equals(text, true) && it.isEnabled && it.isClickable
                }
                if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
            }
            error("No picker action $text")
        }
        click("Use this folder", dir)
        click("Allow")
        val uri = checkNotNull(result.poll(10, TimeUnit.SECONDS))
        assertEquals("primary:Documents/$dir", DC.getTreeDocumentId(uri))
        inst.targetContext.contentResolver.takePersistableUriPermission(uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        return uri
    }

    @Test fun lifecycle() {
        assumeTrue(inst.targetContext.packageName.endsWith(".foldertest"))
        val isolated = inst.targetContext.applicationContext as DoxivaApplication
        isolated.container.database.clearAllTables()
        val tree = selectTree()
        val root = DC.buildDocumentUriUsingTree(tree, DC.getTreeDocumentId(tree))
        val key = tree.toString()
        val resolver = inst.targetContext.contentResolver
        val container = (inst.targetContext.applicationContext as DoxivaApplication).container
        val sync = container.folderSync
        val dao = container.database.folderSyncDao()
        val id = UUID.randomUUID().toString()
        val image = Bitmap.createBitmap(240, 320, Bitmap.Config.ARGB_8888)
        image.eraseColor(android.graphics.Color.WHITE)
        val bytes = ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        runBlocking {
            val folder = Folder(id = id, name = "Bills", createdAt = 1L, updatedAt = 1L)
            assertTrue(container.folderRepository.save(folder) is AppResult.Success)
            val doc = Document(id = id, title = "Invoice", folderId = id, createdAt = 1L, updatedAt = 1L, pageCount = 1)
            assertTrue(container.documentRepository.save(doc) is AppResult.Success)
            assertTrue(container.documentStorageCoordinator.savePageOriginal(id, UUID.randomUUID().toString(), 1, bytes) is AppResult.Success)
            val scale = InstrumentationRegistry.getArguments().getString("documentCount")?.toInt() ?: 1
            for (i in 1 until scale) {
                val extra = doc.copy(id = UUID.randomUUID().toString(), title = "Invoice $i")
                assertTrue(container.documentRepository.save(extra) is AppResult.Success)
                assertTrue(container.documentStorageCoordinator.savePageOriginal(extra.id, UUID.randomUUID().toString(),
                    1, bytes) is AppResult.Success)
            }
            sync.connect(key)
            if (scale > 1) {
                val links = dao.links(key)
                assertEquals(scale, links.size)
                assertEquals(scale, links.map { it.path }.distinct().size)
                assertTrue(sync.sync(true))
                assertTrue(dao.active()!!.message.startsWith("0 copied"))
                assertEquals(links.map { it.uri }.toSet(), dao.links(key).map { it.uri }.toSet())
                assertTrue(dao.reviews(key).first().isEmpty())
                sync.disconnect(key)
                return@runBlocking
            }
            val first = dao.links(key).single { it.documentId == id }
            assertTrue(first.path, first.path.startsWith("Bills/Invoice"))
            assertTrue(sync.sync(true))
            assertEquals(first.uri, dao.links(key).single { it.documentId == id }.uri)
            assertTrue(dao.reviews(key).first().isEmpty())
            val external = checkNotNull(DC.createDocument(resolver, root, "image/jpeg", "outside.jpg"))
            resolver.openOutputStream(external)!!.use { it.write(bytes) }
            assertTrue(sync.sync(true))
            val item = dao.reviews(key).first().single()
            assertEquals("Possible duplicate", item.kind)
            sync.resolve(item, "Ignore")
            sync.disconnect(key)
            assertNull(dao.active())
            sync.connect(key)
            assertTrue(dao.reviews(key).first().single().ignored)
            image.eraseColor(android.graphics.Color.BLUE)
            resolver.openOutputStream(external, "wt")!!.use { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            assertTrue(sync.sync(true))
            val changed = dao.reviews(key).first().single()
            assertFalse(changed.ignored)
            sync.approve(changed, id, "Lab", null, false)
            assertTrue(sync.sync(true))
            assertTrue(dao.reviews(key).first().isEmpty())
            assertTrue(DC.deleteDocument(resolver, Uri.parse(first.uri)))
            assertTrue(sync.sync(true))
            val missing = dao.reviews(key).first().single()
            assertEquals("Missing", missing.kind)
            sync.resolve(missing, "Restore")
            assertTrue(sync.sync(true))
            val restored = dao.links(key).single { it.documentId == id }
            val moved = checkNotNull(DC.renameDocument(resolver, Uri.parse(restored.uri), "outside-name.pdf"))
            assertTrue(sync.sync(true))
            assertEquals(moved.toString(), dao.links(key).single { it.documentId == id }.uri)
            assertTrue(dao.reviews(key).first().isEmpty())
            val original = resolver.openInputStream(moved)!!.use { it.readBytes() }
            resolver.openOutputStream(moved, "wt")!!.use { it.write(original + byteArrayOf(10)) }
            assertTrue(sync.sync(true))
            assertEquals("Modified", dao.reviews(key).first().single().kind)
            container.documentRepository.rename(id, "Invoice 2")
            assertTrue(sync.sync(true))
            assertEquals("Conflict", dao.reviews(key).first().single().kind)
            assertArrayEquals(original + byteArrayOf(10), resolver.openInputStream(moved)!!.use { it.readBytes() })
            resolver.openOutputStream(moved, "wt")!!.use { it.write(original) }
            assertTrue(sync.sync(true))
            val newLink = dao.links(key).single { it.documentId == id }
            assertTrue(newLink.path.endsWith("Invoice 2.pdf"))
            val partial = checkNotNull(DC.createDocument(resolver, root, "application/pdf", "partial.pdf"))
            resolver.openOutputStream(partial)!!.use { it.write(42) }
            dao.put(com.doxiva.core.database.FolderOperation(key, partial.toString(), "partial.pdf", "incorrect", id, "Writing:old"))
            assertTrue(sync.sync(true))
            val interrupted = dao.reviews(key).first().single { it.uri == partial.toString() }
            assertEquals("Interrupted write", interrupted.kind)
            assertTrue(runCatching { sync.approve(interrupted, null, null, null, false) }.isFailure)
            val newTree = selectTree()
            sync.connect(newTree.toString())
            assertEquals(key, dao.active()?.previous)
            assertTrue(dao.links(newTree.toString()).any { it.documentId == id })
            resolver.openInputStream(Uri.parse(newLink.uri))!!.use { assertTrue(it.read() >= 0) }
            val eligible = sync.cleanupPreview(key)
            assertTrue(eligible.any { it.documentId == id })
            assertFalse(eligible.any { it.uri == external.toString() })
            sync.cleanup(key, eligible)
            assertNotNull(container.database.documentDao().getById(id))
            assertEquals(newTree.toString(), dao.active()?.tree)
            resolver.releasePersistableUriPermission(newTree,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            sync.sync()
            assertEquals("Paused", dao.active()?.status)
            sync.disconnect(newTree.toString())
            // Exercise the actual Room transaction and storage adapter used by ZIP restore.
            val archive = ByteArrayOutputStream()
            val backup = container.backupRestoreService
            val exported = backup.exportBackup(archive)
            assertTrue(exported is AppResult.Success)
            val count = (exported as AppResult.Success).data
            val zip = archive.toByteArray()
            container.database.clearAllTables()
            val preview = backup.restoreBackup(zip.inputStream(), preview = true)
            assertTrue(preview.toString(), preview is AppResult.Success)
            assertEquals(0, container.database.documentDao().getAllActive().size)
            val imported = backup.restoreBackup(zip.inputStream(), includeDuplicates = true)
            assertTrue(imported.toString(), imported is AppResult.Success)
            assertEquals(count, container.database.documentDao().getAllActive().size)
            val repeated = backup.restoreBackup(zip.inputStream()) as AppResult.Success
            assertEquals(count, repeated.data.skipped)
            assertEquals(0, repeated.data.documentsRestored)
            resolver.openInputStream(external)!!.use { assertTrue(it.read() >= 0) }
        }
    }
}
