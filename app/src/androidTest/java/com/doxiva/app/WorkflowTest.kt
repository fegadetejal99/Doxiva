package com.doxiva.app

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.doxiva.core.common.AppResult
import com.doxiva.core.model.Document
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.UUID

class WorkflowTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val container get() = (ui.activity.application as DoxivaApplication).container
    private val token = UUID.randomUUID().toString().take(6)
    private val ids = mutableListOf<String>()

    private fun waitFor(label: String) {
        ui.waitUntil(10_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    @Before fun openLibrary() {
        ui.waitUntil(10_000) {
            ui.onAllNodesWithText("Get Started").fetchSemanticsNodes().isNotEmpty() ||
                ui.onAllNodesWithText("Search all documents").fetchSemanticsNodes().isNotEmpty()
        }
        if (ui.onAllNodesWithText("Get Started").fetchSemanticsNodes().isNotEmpty()) {
            ui.onNodeWithText("Get Started").performClick()
        }
        waitFor("Search all documents")
    }

    private fun seed(name: String) {
        val services = container
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val bitmap = Bitmap.createBitmap(250, 350, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.WHITE)
        val data = ByteArrayOutputStream().apply { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, this) }.toByteArray()
        bitmap.recycle()
        runBlocking {
            check(services.documentRepository.save(Document(id = id, title = name, createdAt = now,
                updatedAt = now, pageCount = 2)) is AppResult.Success)
            ids.add(id)
            for (index in 1..2) check(services.documentStorageCoordinator.savePageOriginal(
                id, UUID.randomUUID().toString(), index, data
            ) is AppResult.Success)
        }
        waitFor(name)
    }

    @After fun clearFixtures() {
        val services = container
        runBlocking { ids.forEach { services.documentStorageCoordinator.permanentlyDeleteDocument(it) } }
    }

    @Test fun readerAndExport() {
        seed("Read $token")
        ui.onNodeWithText("Read $token").performClick()
        waitFor("Page 1 of 2")
        ui.onNodeWithText("Pages").performClick()
        waitFor("Select")
        ui.onNodeWithText("Read").performClick()
        ui.onNodeWithText("Share").performClick()
        waitFor("Preview & check file size")
        ui.onNodeWithText("Preview & check file size").performClick()
        waitFor("1 / 2")
        ui.onNodeWithContentDescription("Next").performClick()
        waitFor("2 / 2")
    }

    @Test fun selectAndOrder() {
        seed("Alpha $token")
        seed("Beta $token")
        ui.onNodeWithText("Alpha $token").performTouchInput { longClick() }
        waitFor("Merge")
        ui.onNodeWithText("Beta $token").performClick()
        ui.onNodeWithText("Merge").performClick()
        waitFor("Merge documents")
        ui.onNodeWithText("Sort").performClick()
        ui.onNodeWithText("Reverse order").performClick()
        waitFor("1. Beta $token")
    }

    @Test fun globalSearchAndUndo() {
        val name = "Find $token"
        seed(name)
        val services = container
        val folderId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        try {
            runBlocking {
                check(services.folderRepository.save(com.doxiva.core.model.Folder(id = folderId,
                    name = "Folder $token", createdAt = now, updatedAt = now)) is AppResult.Success)
                check(services.documentRepository.moveToFolder(ids.single(), folderId) is AppResult.Success)
            }
            waitFor("Folder $token")
            ui.onNode(hasSetTextAction()).performTextInput(name)
            val result = hasText(name) and !hasSetTextAction()
            ui.waitUntil(10_000) { ui.onAllNodes(result).fetchSemanticsNodes().isNotEmpty() }
            ui.onNode(result).performTouchInput { longClick() }
            waitFor("Delete")
            ui.onNodeWithText("Delete").performClick()
            ui.onNodeWithText("Move to Trash").performClick()
            waitFor("Undo")
            ui.onNodeWithText("Undo").performClick()
            ui.waitUntil(10_000) { ui.onAllNodes(result).fetchSemanticsNodes().isNotEmpty() }
        } finally {
            runBlocking { services.documentManagementCoordinator.deleteFolderSafely(folderId) }
        }
    }

    @Test fun pdfUnsavedWork() {
        seed("PDF $token")
        ui.onNodeWithText("PDF $token").performClick()
        waitFor("Page 1 of 2")
        ui.onNodeWithText("PDF").performClick()
        waitFor("Save")
        ui.onNodeWithContentDescription("More tools").performClick()
        ui.onNodeWithText("Rotate Page").performClick()
        waitFor("Rotated page 1")
        ui.activityRule.scenario.recreate()
        waitFor("Save")
        ui.onNodeWithContentDescription("Back").performClick()
        waitFor("Unsaved PDF changes")
        ui.onNodeWithText("Discard").performClick()
        waitFor("Page 1 of 2")
    }

    @Test fun settingsAndTools() {
        ui.onNodeWithContentDescription("Settings").performClick()
        waitFor("Scanning")
        ui.onNodeWithText("Scanning").performClick()
        waitFor("Review every crop")
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithContentDescription("Back").performClick()
        waitFor("Search all documents")
        ui.onNodeWithText("Tools").performClick()
        waitFor("Open PDF")
    }
}
