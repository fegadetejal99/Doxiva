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
        } finally {
            session.directory.deleteRecursively()
        }
    }
}
