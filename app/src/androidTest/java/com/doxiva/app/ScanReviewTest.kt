package com.doxiva.app

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.doxiva.app.navigation.ScanDraft
import com.doxiva.app.screens.ScanScreen
import com.doxiva.core.data.scan.CapturedPageDraft
import com.doxiva.core.model.ImageProcessingSettings
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.File

class ScanReviewTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun captureCropsByDefaultAndHonoursOptOut() {
        val app = ui.activity.application as DoxivaApplication
        val session = ScanDraft(app.container, app.cacheDir)
        val options = app.getSharedPreferences("capture-test", 0)
        options.edit().clear().apply()
        try {
            val photo = File(session.directory, "capture.jpg")
            val bitmap = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.DKGRAY)
            android.graphics.Canvas(bitmap).drawRect(100f, 155f, 500f, 445f,
                android.graphics.Paint().apply { color = android.graphics.Color.WHITE })
            photo.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            bitmap.recycle()
            val uri = Uri.fromFile(photo).toString()
            ui.runOnIdle { session.capture(uri, options) }
            ui.waitUntil(15000) { session.detecting.isEmpty() }
            val page = session.manager.state.value.pages.single()
            assertEquals(100f / 600, page.processingSettings.cropQuad.topLeft.x, 0.015f)
            options.edit().putBoolean("automaticCrop", false).apply()
            ui.runOnIdle { session.capture(uri, options, page.id) }
            org.junit.Assert.assertTrue(session.manager.state.value.pages.single().processingSettings.cropQuad.isFullFrame())
            options.edit().putBoolean("automaticCrop", true).apply()
            ui.runOnIdle { session.capture(uri, options, page.id) }
            ui.waitUntil(15000) { session.detecting.isEmpty() }
            assertEquals(445f / 600, session.manager.state.value.pages.single().processingSettings.cropQuad.bottomRight.y, 0.015f)
        } finally {
            session.directory.deleteRecursively()
            options.edit().clear().apply()
        }
    }

    @Test fun preciseEdgeDragAndUndo() {
        val app = ui.activity.application as DoxivaApplication
        val page = File.createTempFile("manual_crop", ".jpg", app.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.DKGRAY)
            android.graphics.Canvas(bitmap).drawRect(100f, 155f, 500f, 445f,
                android.graphics.Paint().apply { color = android.graphics.Color.WHITE })
            page.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            bitmap.recycle()
            var applied: ImageProcessingSettings? = null
            ui.setContent {
                com.doxiva.app.screens.PageEnhanceEditor(
                    page = CapturedPageDraft(sourceUri = Uri.fromFile(page).toString()),
                    imageReader = app.container.imageSourceReader,
                    imageProcessor = app.container.documentImageProcessor,
                    onApplyToPage = { applied = it }, onApplyToAll = {}, onDismiss = {}
                )
            }
            ui.waitUntil(15000) { ui.onAllNodesWithContentDescription("Crop preview").fetchSemanticsNodes().isNotEmpty() }
            ui.onNode(isToggleable()).performClick()
            ui.onNodeWithContentDescription("Crop preview").performTouchInput {
                val side = minOf(width, height).toFloat()
                val start = center.copy(x = center.x - side / 2 + 2f)
                swipe(start, start.copy(x = start.x + side * 0.24f), 500)
            }
            ui.onNodeWithText("Apply").performClick()
            val quad = checkNotNull(applied).cropQuad
            org.junit.Assert.assertTrue("Quarter speed: $quad", quad.topLeft.x in 0.025f..0.07f)
            assertEquals(quad.topLeft.x, quad.bottomLeft.x, 0.001f)
            ui.onNodeWithContentDescription("Undo").performClick()
            ui.onNodeWithText("Apply").performClick()
            org.junit.Assert.assertTrue(checkNotNull(applied).cropQuad.isFullFrame())
            ui.onNodeWithText("Auto crop").performClick()
            ui.waitUntil(15000) {
                ui.onAllNodesWithContentDescription("Undo").fetchSemanticsNodes().isNotEmpty() &&
                    ui.onAllNodesWithText("Auto crop").fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithText("Apply").performClick()
            val detected = checkNotNull(applied).cropQuad
            assertEquals(100f / 600, detected.topLeft.x, 0.015f)
            assertEquals(445f / 600, detected.bottomRight.y, 0.015f)
        } finally {
            page.delete()
        }
    }

    @Test fun selectRightDocument() {
        val app = ui.activity.application as DoxivaApplication
        val page = File.createTempFile("manual_crop", ".jpg", app.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.DKGRAY)
            val paper = android.graphics.Paint().apply { color = android.graphics.Color.WHITE }
            android.graphics.Canvas(bitmap).apply {
                drawRect(40f, 145f, 260f, 455f, paper)
                drawRect(340f, 145f, 560f, 455f, paper)
            }
            page.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            bitmap.recycle()
            var applied: ImageProcessingSettings? = null
            ui.setContent {
                com.doxiva.app.screens.PageEnhanceEditor(
                    page = CapturedPageDraft(sourceUri = Uri.fromFile(page).toString()),
                    imageReader = app.container.imageSourceReader,
                    imageProcessor = app.container.documentImageProcessor,
                    onApplyToPage = { applied = it }, onApplyToAll = {}, onDismiss = {}
                )
            }
            ui.waitUntil(15000) { ui.onAllNodesWithContentDescription("Crop preview").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithContentDescription("Crop preview").performTouchInput {
                click(center.copy(x = center.x + minOf(width, height) / 4f))
            }
            ui.waitUntil(15000) {
                ui.onAllNodes(hasContentDescription("Undo") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithText("Apply").performClick()
            val quad = checkNotNull(applied).cropQuad
            assertEquals(340f / 600, quad.topLeft.x, 0.015f)
            assertEquals(560f / 600, quad.bottomRight.x, 0.015f)
        } finally {
            page.delete()
        }
    }

    @Test fun reviewAndReorderWithoutCameraPermission() {
        val app = ui.activity.application as DoxivaApplication
        val container = app.container
        val session = ScanDraft(container, app.cacheDir)
        try {
            repeat(2) { index ->
                val page = File(session.directory, "$index.jpg")
                val bitmap = Bitmap.createBitmap(180, 250, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(if (index == 0) android.graphics.Color.BLUE else android.graphics.Color.GREEN)
                page.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                bitmap.recycle()
                session.manager.addPage(CapturedPageDraft(
                    id = "$index", sourceUri = Uri.fromFile(page).toString(),
                    processingSettings = ImageProcessingSettings.original()
                ))
            }
            ui.setContent {
                ScanScreen(
                    session = session,
                    sessionManager = session.manager,
                    imageReader = container.imageSourceReader,
                    imageProcessor = container.documentImageProcessor,
                    pdfPageImporter = container.pdfPageImporter,
                    sessionCacheDir = session.directory,
                    folderName = "Sample folder",
                    onClose = {},
                    onSaved = { _, _ -> }
                )
            }
            ui.onNodeWithText("Save in Sample folder").assertExists()
            ui.onNodeWithText("Save & share").assertIsEnabled()
            ui.onNodeWithContentDescription("Move page right").performClick()
            ui.runOnIdle { assertEquals(listOf("1", "0"), session.manager.state.value.pages.map { it.id }) }
            ui.onNodeWithText("All pages").performClick()
            ui.onNodeWithText("Choose a page").assertExists()
            ui.waitUntil(15000) {
                ui.onAllNodes(hasContentDescription("Choose page 1") or hasContentDescription("Choose page 2"))
                    .fetchSemanticsNodes().size == 2
            }
            ui.onNodeWithContentDescription("Choose page 1").assertIsDisplayed()
            ui.onNodeWithContentDescription("Choose page 2").assertIsDisplayed()
            ui.onNodeWithContentDescription("Choose page 1").performClick()
            ui.onNodeWithText("1 / 2").assertExists()
        } finally {
            session.directory.deleteRecursively()
        }
    }
}
