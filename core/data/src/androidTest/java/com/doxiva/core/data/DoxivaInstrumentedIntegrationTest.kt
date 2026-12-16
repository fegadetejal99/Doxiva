package com.doxiva.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.ocr.MlKitOcrService
import com.doxiva.core.data.pdf.PdfBoxPdfService
import com.doxiva.core.data.processing.AndroidDocumentImageProcessor
import com.doxiva.core.data.repository.LocalDocumentMetadataRepository
import com.doxiva.core.data.repository.LocalDocumentPageRepository
import com.doxiva.core.data.repository.LocalDocumentRepository
import com.doxiva.core.data.search.LocalSearchRepository
import com.doxiva.core.data.security.PinLockManager
import com.doxiva.core.database.DoxivaDatabase
import com.doxiva.core.database.entity.DocumentEntity
import com.doxiva.core.model.DocumentQuad
import com.doxiva.core.model.EnhancementMode
import com.doxiva.core.model.ImageProcessingSettings
import com.doxiva.core.model.NormalizedPoint
import com.doxiva.core.model.PdfAnnotationSpec
import com.doxiva.core.model.PdfCreationOptions
import com.doxiva.core.model.PdfPageSize
import com.doxiva.core.model.PdfQualityPreset
import com.doxiva.core.model.PdfSignatureSpec
import com.doxiva.core.model.PdfSplitRange
import com.doxiva.core.model.SearchFilter
import com.doxiva.core.storage.EncryptedStorageAdapter
import com.doxiva.core.storage.LocalStorageAdapter
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(AndroidJUnit4::class)
class DoxivaInstrumentedIntegrationTest {

    private fun createTestBitmapJpeg(width: Int = 400, height: Int = 520): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.DKGRAY)
        val paperPaint = Paint().apply { color = Color.WHITE }
        canvas.drawRect(40f, 50f, width - 40f, height - 50f, paperPaint)
        val textPaint = Paint().apply {
            color = Color.BLACK
            textSize = 24f
        }
        canvas.drawText("ACME INVOICE #1001", 60f, 120f, textPaint)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun createSignaturePng(): ByteArray {
        val bmp = Bitmap.createBitmap(160, 60, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint().apply { color = Color.BLACK; strokeWidth = 4f }
        canvas.drawLine(10f, 40f, 150f, 20f, paint)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Test
    fun phase4_imageProcessor_detectsBounds_warps_and_appliesAllModes() = runTest {
        val processor = AndroidDocumentImageProcessor()
        val raw = createTestBitmapJpeg()

        val quadRes = processor.detectDocumentQuad(raw)
        assertTrue(quadRes is AppResult.Success)

        val quad = DocumentQuad(
            topLeft = NormalizedPoint(0.1f, 0.1f),
            topRight = NormalizedPoint(0.9f, 0.1f),
            bottomRight = NormalizedPoint(0.9f, 0.9f),
            bottomLeft = NormalizedPoint(0.1f, 0.9f)
        )

        val outputs = mutableMapOf<EnhancementMode, ByteArray>()
        for (mode in EnhancementMode.entries) {
            val preset = ImageProcessingSettings.forPreset(mode, keepQuad = quad, rotationDegrees = 90)
            val res = processor.processImage(raw, preset)
            assertTrue("Mode $mode failed", res is AppResult.Success)
            val bytes = (res as AppResult.Success).data.bytes
            assertTrue(bytes.isNotEmpty())
            outputs[mode] = bytes
        }
        // Verify distinct outputs across presets
        assertFalse(outputs[EnhancementMode.ORIGINAL]!!.contentEquals(outputs[EnhancementMode.CLEAN_DOCUMENT]!!))
        assertFalse(outputs[EnhancementMode.GRAYSCALE]!!.contentEquals(outputs[EnhancementMode.BLACK_AND_WHITE]!!))
        assertFalse(outputs[EnhancementMode.MAGIC_COLOR]!!.contentEquals(outputs[EnhancementMode.PHOTO_MODE]!!))
    }

    @Test
    fun phase5_pdfService_creates_merges_splits_edits_compresses_annotates_and_protects() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pdfService = PdfBoxPdfService(context)
        val img1 = createTestBitmapJpeg()
        val img2 = createTestBitmapJpeg()

        val createdRes = pdfService.createPdfFromImages(
            listOf(img1, img2),
            PdfCreationOptions(PdfPageSize.A4, PdfQualityPreset.HIGH)
        )
        assertTrue(createdRes is AppResult.Success)
        val pdfBytes = (createdRes as AppResult.Success).data
        assertEquals(AppResult.Success(2), pdfService.getPageCount(pdfBytes))

        // Split page 1
        val splitRes = pdfService.splitPdf(pdfBytes, PdfSplitRange(1, 1))
        assertTrue(splitRes is AppResult.Success)
        assertEquals(AppResult.Success(1), pdfService.getPageCount((splitRes as AppResult.Success).data))

        // Merge 2 PDFs
        val mergedRes = pdfService.mergePdfs(listOf(pdfBytes, splitRes.data))
        assertTrue(mergedRes is AppResult.Success)
        assertEquals(AppResult.Success(3), pdfService.getPageCount((mergedRes as AppResult.Success).data))

        // Edit pages (reorder + rotate)
        val editedRes = pdfService.editPdfPages(pdfBytes, listOf(1, 0), mapOf(0 to 90))
        assertTrue(editedRes is AppResult.Success)
        assertEquals(AppResult.Success(2), pdfService.getPageCount((editedRes as AppResult.Success).data))

        // Compress
        val compressedRes = pdfService.compressPdf(pdfBytes, PdfQualityPreset.COMPACT)
        assertTrue(compressedRes is AppResult.Success)

        // Annotate & sign
        val signedRes = pdfService.addAnnotationsAndSignature(
            pdfBytes,
            annotations = listOf(PdfAnnotationSpec(0, "Approved")),
            signature = PdfSignatureSpec(0, createSignaturePng())
        )
        assertTrue(signedRes is AppResult.Success)

        // Password protect & verify wrong/missing password rejected
        val protectedRes = pdfService.protectPdf(pdfBytes, userPassword = "secret")
        assertTrue(protectedRes is AppResult.Success)
        val protectedBytes = (protectedRes as AppResult.Success).data

        val noPass = pdfService.getPageCount(protectedBytes)
        assertTrue(noPass is AppResult.Error && noPass.error is AppError.Validation)
        assertEquals(AppResult.Success(2), pdfService.getPageCount(protectedBytes, password = "secret"))
    }

    @Test
    fun phase8_and_phase9_realFts4Search_and_pdfOcr() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, DoxivaDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        try {
            val searchRepo = LocalSearchRepository(
                db.searchIndexDao(),
                db.documentDao(),
                db.documentMetadataDao(),
                db.folderDao(),
                db.documentGroupDao()
            )
            db.documentDao().upsert(
                DocumentEntity(
                    id = "d-fts",
                    title = "Medical Insurance Policy",
                    category = "Insurance Document",
                    tags = listOf("health", "annual"),
                    createdAt = 10L,
                    updatedAt = 20L
                )
            )
            searchRepo.indexDocument("d-fts")

            val hits = searchRepo.search(SearchFilter(query = "Med"))
            assertTrue(hits is AppResult.Success)
            assertEquals(1, (hits as AppResult.Success).data.size)

            // Phase 8 PDF text extraction on generated PDF
            val pdfService = PdfBoxPdfService(context)
            val basePdf = (pdfService.createPdfFromImages(listOf(createTestBitmapJpeg())) as AppResult.Success).data
            val annotatedPdf = (pdfService.addAnnotationsAndSignature(
                basePdf,
                annotations = listOf(PdfAnnotationSpec(0, "DoxivaTestMarker"))
            ) as AppResult.Success).data

            val storage = LocalStorageAdapter(File(context.cacheDir, "ocr_test_storage").apply { deleteRecursively(); mkdirs() })
            val ocrService = MlKitOcrService(
                context,
                storage,
                LocalDocumentRepository(db.documentDao()),
                LocalDocumentPageRepository(db.documentPageDao()),
                LocalDocumentMetadataRepository(db.documentMetadataDao())
            )
            val extracted = ocrService.extractTextFromPdf(annotatedPdf)
            assertTrue(extracted is AppResult.Success)
            assertTrue((extracted as AppResult.Success).data.contains("DoxivaTestMarker"))
        } finally {
            db.close()
        }
    }

    @Test
    fun phase12_keystore_encryptedStorage_and_pinLockManager() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rawDir = File(context.cacheDir, "enc_test_storage").apply { deleteRecursively(); mkdirs() }
        val local = LocalStorageAdapter(rawDir, minFreeSpaceBytes = 0L)
        val encrypted = EncryptedStorageAdapter(local)

        val secret = "Confidential Document Bytes".toByteArray()
        assertTrue(encrypted.save("documents/d1/secret.txt", ByteArrayInputStream(secret)) is AppResult.Success)

        // Raw file on disk must NOT equal plaintext
        val rawOnDisk = (local.read("documents/d1/secret.txt") as AppResult.Success).data
        assertFalse(secret.contentEquals(rawOnDisk))

        // Reading via EncryptedStorageAdapter decrypts cleanly
        val decrypted = (encrypted.read("documents/d1/secret.txt") as AppResult.Success).data
        assertArrayEquals(secret, decrypted)

        // PinLockManager
        val pinMgr = PinLockManager(context)
        pinMgr.disableAppLock()
        assertTrue(pinMgr.setPin("4321") is AppResult.Success)
        assertEquals(AppResult.Success(false), pinMgr.verifyAndUnlock("0000"))
        assertEquals(AppResult.Success(true), pinMgr.verifyAndUnlock("4321"))
        pinMgr.disableAppLock()
    }

    @Test
    fun pdfAnnotationsHighlightUnderlineAndExportImagesWork() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pdfService = com.doxiva.core.data.pdf.PdfBoxPdfService(context)
        val bmp = android.graphics.Bitmap.createBitmap(200, 300, android.graphics.Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.WHITE)
        }
        val outStream = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, outStream)
        val pdfRes = pdfService.createPdfFromImages(
            listOf(outStream.toByteArray()),
            com.doxiva.core.model.PdfCreationOptions()
        )
        assertTrue(pdfRes is AppResult.Success)
        val basePdf = (pdfRes as AppResult.Success).data

        val annotatedRes = pdfService.addAnnotationsAndSignature(
            pdfBytes = basePdf,
            annotations = listOf(
                com.doxiva.core.model.PdfAnnotationSpec(
                    pageIndex = 0,
                    text = "Checked",
                    normalizedX = 0.2f,
                    normalizedY = 0.2f,
                    type = com.doxiva.core.model.PdfAnnotationType.HIGHLIGHT,
                    normalizedWidth = 0.3f,
                    normalizedHeight = 0.05f
                ),
                com.doxiva.core.model.PdfAnnotationSpec(
                    pageIndex = 0,
                    text = "Sign here",
                    normalizedX = 0.2f,
                    normalizedY = 0.4f,
                    type = com.doxiva.core.model.PdfAnnotationType.UNDERLINE,
                    normalizedWidth = 0.3f
                )
            ),
            signature = null
        )
        assertTrue(annotatedRes is AppResult.Success)

        val imagesRes = pdfService.exportPagesAsImages((annotatedRes as AppResult.Success).data)
        assertTrue(imagesRes is AppResult.Success)
        assertEquals(1, (imagesRes as AppResult.Success).data.size)
    }
}
