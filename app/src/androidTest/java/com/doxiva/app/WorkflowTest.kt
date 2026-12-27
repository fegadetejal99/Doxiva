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

    @Test fun compactGrid() {
        val services = container
        val config = ui.activity.resources.configuration
        org.junit.Assume.assumeTrue(config.screenWidthDp >= 316 && config.fontScale <= 1f)
        val now = System.currentTimeMillis()
        val folders = List(4) { UUID.randomUUID().toString() }
        val names = List(4) { "Doc $it $token" }
        try {
            fun layout(label: String) {
                ui.onNodeWithContentDescription("Docs layout").performClick()
                ui.onNodeWithText(label).performClick()
                ui.waitForIdle()
            }
            fun checkRow(row: List<String>) {
                ui.waitUntil(5000) {
                    val positions = row.map { ui.onAllNodesWithText(it).fetchSemanticsNodes().firstOrNull()?.boundsInRoot }
                    positions.all { it != null } && positions.map { it?.top }.distinct().size == 1 &&
                        positions.map { it?.left }.distinct().size == row.size
                }
            }
            layout("4 columns")
            names.forEach { seed(it) }
            runBlocking {
                folders.forEachIndexed { i, id ->
                    check(services.folderRepository.save(com.doxiva.core.model.Folder(id = id,
                        name = "Folder $i", createdAt = now, updatedAt = now)) is AppResult.Success)
                }
            }
            waitFor("Folder 3")
            checkRow(names)
            val labels = List(4) { "Folder $it" }
            checkRow(labels)
            layout("2 columns")
            checkRow(labels.take(2))
            checkRow(labels.drop(2))
            layout("Automatic grid")
            checkRow(labels.take(3))
            layout("List")
            layout("3 columns")
            ui.activityRule.scenario.recreate()
            waitFor("Folder 2")
            checkRow(labels.take(3))
            ui.onAllNodesWithContentDescription("More")[0].performClick()
            waitFor("Duplicate")
        } finally {
            runBlocking {
                folders.forEach { services.documentManagementCoordinator.deleteFolderSafely(it) }
                services.userPreferencesRepository.setViewDensity(com.doxiva.core.model.ViewDensity.COMPACT_LIST)
            }
        }
    }

    @Test fun readerAndExport() {
        seed("Read $token")
        ui.onNodeWithText("Read $token").performClick()
        waitFor("Page 1 of 2")
        ui.waitUntil(15000) { ui.onAllNodesWithContentDescription("Page 1").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("Page 1").performTouchInput { swipeUp() }
        waitFor("Page 2 of 2")
        ui.onNodeWithText("Pages").performClick()
        waitFor("Select")
        ui.onNodeWithText("Read").performClick()
        ui.onNodeWithText("Share").performClick()
        waitFor("Preview & check file size")
        ui.onNodeWithText("Preview & check file size").performClick()
        waitFor("1 / 2")
        ui.waitUntil(15000) { ui.onAllNodesWithContentDescription("Export preview page 1").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("Export preview page 1").performTouchInput { swipeUp() }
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
        ui.waitUntil(15000) { ui.onAllNodesWithContentDescription("PDF page 1").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("PDF page 1").performTouchInput { swipeUp() }
        waitFor("2 / 2")
        ui.waitUntil(15000) { ui.onAllNodesWithContentDescription("PDF page 2").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("PDF page 2").performTouchInput { swipeDown() }
        waitFor("1 / 2")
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
