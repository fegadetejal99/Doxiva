package com.doxiva.core.data.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.common.DefaultDispatcherProvider
import com.doxiva.core.common.DispatcherProvider
import com.doxiva.core.data.service.PdfService
import com.doxiva.core.model.PdfAnnotationSpec
import com.doxiva.core.model.PdfAnnotationType
import com.doxiva.core.model.PdfCreationOptions
import com.doxiva.core.model.PdfPageSize
import com.doxiva.core.model.PdfQualityPreset
import com.doxiva.core.model.PdfSignatureSpec
import com.doxiva.core.model.PdfSplitRange
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * [PdfService] implementation backed by Apache PDFBox-Android and Android [PdfRenderer].
 * All operations are non-destructive and return new PDF byte arrays.
 */
class PdfBoxPdfService(
    private val context: Context,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider()
) : PdfService {

    override val isAvailable: Boolean = true

    @Volatile
    private var initialized = false

    private fun ensureInitialized() {
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    PDFBoxResourceLoader.init(context.applicationContext)
                    initialized = true
                }
            }
        }
    }

    override suspend fun createPdfFromImages(
        imageByteList: List<ByteArray>,
        options: PdfCreationOptions,
        onProgress: (Float) -> Unit
    ): AppResult<ByteArray> = withContext(dispatchers.io) {
        if (imageByteList.isEmpty()) {
            return@withContext AppResult.Error(AppError.Validation("No pages provided for PDF creation"))
        }
        ensureInitialized()

        runPdfOperation("Failed to create PDF") {
            PDDocument().use { document ->
                val total = imageByteList.size.toFloat()
                imageByteList.forEachIndexed { index, rawBytes ->
                    val bitmap = decodeScaledBitmap(rawBytes, options.quality.scaleFactor)
                        ?: throw IllegalArgumentException("Unable to decode page ${index + 1}")

                    try {
                        val pageRect = resolvePageRect(options.pageSize, bitmap.width, bitmap.height)
                        val page = PDPage(pageRect)
                        document.addPage(page)

                        val pdImage = JPEGFactory.createFromImage(
                            document,
                            bitmap,
                            options.quality.jpegQuality / 100f
                        )
                        PDPageContentStream(document, page).use { stream ->
                            val scale = minOf(
                                pageRect.width / bitmap.width.toFloat(),
                                pageRect.height / bitmap.height.toFloat()
                            )
                            val drawW = bitmap.width * scale
                            val drawH = bitmap.height * scale
                            val x = (pageRect.width - drawW) / 2f
                            val y = (pageRect.height - drawH) / 2f
                            stream.drawImage(pdImage, x, y, drawW, drawH)
                        }
                    } finally {
                        bitmap.recycle()
                    }
                    onProgress((index + 1) / total)
                }

                val pwd = options.password
                if (!pwd.isNullOrBlank()) {
                    applyProtection(document, pwd, pwd)
                }

                ByteArrayOutputStream().use { out ->
                    document.save(out)
                    out.toByteArray()
                }
            }
        }
    }

    override suspend fun getPageCount(pdfBytes: ByteArray, password: String?): AppResult<Int> =
        withContext(dispatchers.io) {
            ensureInitialized()
            runPdfOperation("Failed to read PDF") {
                loadDocument(pdfBytes, password).use { it.numberOfPages }
            }
        }

    override suspend fun mergePdfs(
        pdfByteList: List<ByteArray>,
        passwords: List<String?>,
        onProgress: (Float) -> Unit
    ): AppResult<ByteArray> = withContext(dispatchers.io) {
        if (pdfByteList.size < 2) {
            return@withContext AppResult.Error(AppError.Validation("Select at least 2 PDFs to merge"))
        }
        ensureInitialized()

        runPdfOperation("Failed to merge PDFs") {
            val merger = PDFMergerUtility()
            val out = ByteArrayOutputStream()
            merger.destinationStream = out

            val loadedDocs = mutableListOf<PDDocument>()
            try {
                val total = pdfByteList.size.toFloat()
                pdfByteList.forEachIndexed { idx, bytes ->
                    val pwd = passwords.getOrNull(idx)
                    val doc = loadDocument(bytes, pwd)
                    loadedDocs.add(doc)
                    onProgress((idx + 1) / (total * 2f))
                }

                val merged = PDDocument()
                merged.use { target ->
                    loadedDocs.forEachIndexed { idx, src ->
                        merger.appendDocument(target, src)
                        onProgress(0.5f + (idx + 1) / (total * 2f))
                    }
                    target.save(out)
                }
                out.toByteArray()
            } finally {
                loadedDocs.forEach { runCatching { it.close() } }
            }
        }
    }

    override suspend fun splitPdf(
        pdfBytes: ByteArray,
        range: PdfSplitRange,
        password: String?
    ): AppResult<ByteArray> = withContext(dispatchers.io) {
        ensureInitialized()
        runPdfOperation("Failed to split PDF") {
            loadDocument(pdfBytes, password).use { source ->
                val total = source.numberOfPages
                if (range.startPage < 1 || range.endPage > total || range.startPage > range.endPage) {
                    throw IllegalArgumentException("Invalid page range ${range.startPage}-${range.endPage} for $total-page PDF")
                }

                PDDocument().use { target ->
                    for (pageNum in range.startPage..range.endPage) {
                        target.importPage(source.getPage(pageNum - 1))
                    }
                    ByteArrayOutputStream().use { out ->
                        target.save(out)
                        out.toByteArray()
                    }
                }
            }
        }
    }

    override suspend fun editPdfPages(
        pdfBytes: ByteArray,
        pageOrder0Based: List<Int>,
        rotationsDegrees: Map<Int, Int>,
        password: String?
    ): AppResult<ByteArray> = withContext(dispatchers.io) {
        if (pageOrder0Based.isEmpty()) {
            return@withContext AppResult.Error(AppError.Validation("Resulting PDF must contain at least one page"))
        }
        ensureInitialized()

        runPdfOperation("Failed to edit PDF pages") {
            loadDocument(pdfBytes, password).use { source ->
                val total = source.numberOfPages
                PDDocument().use { target ->
                    pageOrder0Based.forEach { originalIndex ->
                        if (originalIndex !in 0 until total) {
                            throw IllegalArgumentException("Invalid page index: $originalIndex")
                        }
                        val imported = target.importPage(source.getPage(originalIndex))
                        val extraRotation = rotationsDegrees[originalIndex] ?: 0
                        if (extraRotation != 0) {
                            imported.rotation = (imported.rotation + extraRotation) % 360
                        }
                    }
                    ByteArrayOutputStream().use { out ->
                        target.save(out)
                        out.toByteArray()
                    }
                }
            }
        }
    }

    override suspend fun compressPdf(
        pdfBytes: ByteArray,
        quality: PdfQualityPreset,
        password: String?,
        onProgress: (Float) -> Unit
    ): AppResult<ByteArray> = withContext(dispatchers.io) {
        ensureInitialized()
        // Validate password first if protected
        val pageCountCheck = getPageCount(pdfBytes, password)
        if (pageCountCheck is AppResult.Error) return@withContext pageCountCheck

        val tempFile = File.createTempFile("doxiva_compress_", ".pdf", context.cacheDir)
        return@withContext try {
            tempFile.writeBytes(pdfBytes)
            val pfd = ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
            pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    PDDocument().use { outDoc ->
                        val count = renderer.pageCount
                        for (i in 0 until count) {
                            renderer.openPage(i).use { page ->
                                val w = max(72, (page.width * quality.scaleFactor * 1.5f).roundToInt())
                                val h = max(72, (page.height * quality.scaleFactor * 1.5f).roundToInt())
                                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                bmp.eraseColor(android.graphics.Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                try {
                                    val rect = PDRectangle(page.width.toFloat(), page.height.toFloat())
                                    val pdPage = PDPage(rect)
                                    outDoc.addPage(pdPage)
                                    val pdImg = JPEGFactory.createFromImage(outDoc, bmp, quality.jpegQuality / 100f)
                                    PDPageContentStream(outDoc, pdPage).use { stream ->
                                        stream.drawImage(pdImg, 0f, 0f, rect.width, rect.height)
                                    }
                                } finally {
                                    bmp.recycle()
                                }
                            }
                            onProgress((i + 1) / count.toFloat())
                        }
                        ByteArrayOutputStream().use { out ->
                            outDoc.save(out)
                            AppResult.Success(out.toByteArray())
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            AppResult.Error(AppError.Storage("Failed to compress PDF", t))
        } finally {
            tempFile.delete()
        }
    }

    override suspend fun addAnnotationsAndSignature(
        pdfBytes: ByteArray,
        annotations: List<PdfAnnotationSpec>,
        signature: PdfSignatureSpec?,
        password: String?
    ): AppResult<ByteArray> = withContext(dispatchers.io) {
        ensureInitialized()
        runPdfOperation("Failed to apply annotations/signature") {
            loadDocument(pdfBytes, password).use { document ->
                annotations.forEach { note ->
                    if (note.pageIndex in 0 until document.numberOfPages) {
                        val page = document.getPage(note.pageIndex)
                        val box = page.mediaBox
                        val x = (note.normalizedX.coerceIn(0f, 0.9f)) * box.width
                        val y = (note.normalizedY.coerceIn(0.05f, 0.95f)) * box.height
                        val w = (note.normalizedWidth.coerceIn(0.05f, 0.9f)) * box.width
                        val h = (note.normalizedHeight.coerceIn(0.01f, 0.25f)) * box.height
                        PDPageContentStream(
                            document,
                            page,
                            PDPageContentStream.AppendMode.APPEND,
                            true,
                            true
                        ).use { stream ->
                            when (note.type) {
                                PdfAnnotationType.TEXT -> {
                                    val cleanText = note.text.replace("\n", " ").trim()
                                    if (cleanText.isNotEmpty()) {
                                        val fontSize = (box.width * 0.026f).coerceIn(12f, 22f)
                                        val padX = fontSize * 0.45f
                                        val padY = fontSize * 0.35f
                                        val textW = (PDType1Font.HELVETICA_BOLD.getStringWidth(cleanText) / 1000f) * fontSize
                                        val bgH = fontSize + padY * 2f
                                        // Subtle light badge so text stays readable on dark or busy scans
                                        val gs = PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = 0.88f }
                                        stream.setGraphicsStateParameters(gs)
                                        stream.setNonStrokingColor(255, 255, 255)
                                        stream.addRect(x, y, textW + padX * 2f, bgH)
                                        stream.fill()

                                        val gsText = PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = 1.0f }
                                        stream.setGraphicsStateParameters(gsText)
                                        stream.setNonStrokingColor(15, 23, 42)
                                        stream.beginText()
                                        stream.setFont(PDType1Font.HELVETICA_BOLD, fontSize)
                                        stream.newLineAtOffset(x + padX, y + padY + fontSize * 0.12f)
                                        stream.showText(cleanText)
                                        stream.endText()
                                    }
                                }
                                PdfAnnotationType.HIGHLIGHT -> {
                                    val gs = PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = 0.45f }
                                    stream.setGraphicsStateParameters(gs)
                                    stream.setNonStrokingColor(255, 235, 59)
                                    stream.addRect(x, y, w, h)
                                    stream.fill()
                                }
                                PdfAnnotationType.UNDERLINE -> {
                                    stream.setStrokingColor(220, 38, 38)
                                    stream.setLineWidth((box.height * 0.004f).coerceIn(2.5f, 5f))
                                    stream.moveTo(x, y)
                                    stream.lineTo(x + w, y)
                                    stream.stroke()
                                }
                            }
                        }
                    }
                }

                if (signature != null && signature.pageIndex in 0 until document.numberOfPages) {
                    val sigBitmap = BitmapFactory.decodeByteArray(
                        signature.signaturePngBytes,
                        0,
                        signature.signaturePngBytes.size
                    )
                    if (sigBitmap != null) {
                        try {
                            val page = document.getPage(signature.pageIndex)
                            val box = page.mediaBox
                            val pdSig = LosslessFactory.createFromImage(document, sigBitmap)
                            val drawW = signature.normalizedWidth * box.width
                            val drawH = signature.normalizedHeight * box.height
                            val x = signature.normalizedX * box.width
                            val y = signature.normalizedY * box.height
                            PDPageContentStream(
                                document,
                                page,
                                PDPageContentStream.AppendMode.APPEND,
                                true,
                                true
                            ).use { stream ->
                                stream.drawImage(pdSig, x, y, drawW, drawH)
                            }
                        } finally {
                            sigBitmap.recycle()
                        }
                    }
                }

                ByteArrayOutputStream().use { out ->
                    document.save(out)
                    out.toByteArray()
                }
            }
        }
    }

    override suspend fun protectPdf(
        pdfBytes: ByteArray,
        userPassword: String,
        ownerPassword: String,
        currentPassword: String?
    ): AppResult<ByteArray> = withContext(dispatchers.io) {
        if (userPassword.isBlank()) {
            return@withContext AppResult.Error(AppError.Validation("Password cannot be blank"))
        }
        ensureInitialized()
        runPdfOperation("Failed to protect PDF") {
            loadDocument(pdfBytes, currentPassword).use { document ->
                applyProtection(document, userPassword, ownerPassword)
                ByteArrayOutputStream().use { out ->
                    document.save(out)
                    out.toByteArray()
                }
            }
        }
    }

    override suspend fun exportPagesAsImages(
        pdfBytes: ByteArray,
        asPng: Boolean,
        quality: Int,
        password: String?
    ): AppResult<List<ByteArray>> = withContext(dispatchers.io) {
        ensureInitialized()
        val countCheck = getPageCount(pdfBytes, password)
        if (countCheck is AppResult.Error) return@withContext countCheck

        val tempFile = File.createTempFile("doxiva_export_imgs_", ".pdf", context.cacheDir)
        return@withContext try {
            if (password != null) {
                loadDocument(pdfBytes, password).use { doc ->
                    doc.isAllSecurityToBeRemoved = true
                    doc.save(tempFile)
                }
            } else {
                tempFile.writeBytes(pdfBytes)
            }
            val pfd = ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
            pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    val images = mutableListOf<ByteArray>()
                    val format = if (asPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                    for (i in 0 until renderer.pageCount) {
                        renderer.openPage(i).use { page ->
                            val bmp = Bitmap.createBitmap(page.width * 2, page.height * 2, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(android.graphics.Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            try {
                                val out = ByteArrayOutputStream()
                                bmp.compress(format, quality.coerceIn(50, 100), out)
                                images.add(out.toByteArray())
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                    AppResult.Success(images)
                }
            }
        } catch (t: Throwable) {
            AppResult.Error(AppError.Storage("Failed to export PDF pages as images", t))
        } finally {
            tempFile.delete()
        }
    }

    private fun loadDocument(bytes: ByteArray, password: String?): PDDocument {
        val stream = ByteArrayInputStream(bytes)
        return if (password != null) {
            PDDocument.load(stream, password, MemoryUsageSetting.setupTempFileOnly())
        } else {
            PDDocument.load(stream, MemoryUsageSetting.setupTempFileOnly())
        }
    }

    private fun applyProtection(document: PDDocument, userPass: String, ownerPass: String) {
        val accessPermission = AccessPermission()
        val policy = StandardProtectionPolicy(ownerPass, userPass, accessPermission).apply {
            encryptionKeyLength = 128
        }
        document.protect(policy)
    }

    private fun resolvePageRect(pageSize: PdfPageSize, widthPx: Int, heightPx: Int): PDRectangle {
        val wPt = pageSize.widthPt
        val hPt = pageSize.heightPt
        return if (wPt != null && hPt != null) {
            if (widthPx > heightPx) {
                PDRectangle(hPt, wPt)
            } else {
                PDRectangle(wPt, hPt)
            }
        } else {
            PDRectangle(widthPx.toFloat(), heightPx.toFloat())
        }
    }

    private fun decodeScaledBitmap(bytes: ByteArray, scaleFactor: Float): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val maxDim = (2200 * scaleFactor).roundToInt().coerceAtLeast(600)
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxDim * 2 || bounds.outHeight / sampleSize > maxDim * 2) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private inline fun <T> runPdfOperation(
        fallbackMessage: String,
        block: () -> T
    ): AppResult<T> = try {
        AppResult.Success(block())
    } catch (e: InvalidPasswordException) {
        AppResult.Error(AppError.Validation("PDF is password-protected or password is incorrect", e))
    } catch (e: IllegalArgumentException) {
        AppResult.Error(AppError.Validation(e.message ?: fallbackMessage, e))
    } catch (t: Throwable) {
        AppResult.Error(AppError.Storage(fallbackMessage, t))
    }
}
