package com.doxiva.core.data.processing

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.common.DefaultDispatcherProvider
import com.doxiva.core.common.DispatcherProvider
import com.doxiva.core.model.DocumentQuad
import com.doxiva.core.model.EnhancementMode
import com.doxiva.core.model.ImageProcessingSettings
import com.doxiva.core.model.NormalizedPoint
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

private data class ImageCharacteristics(
    val meanLuma: Float,
    val p10Luma: Float,
    val p90Luma: Float,
    val illuminationUnevenness: Float,
    val warmTintRatio: Float
)

/**
 * Professional document & photo [DocumentImageProcessor]:
 * - Gradient-projection 4-corner boundary detection + [Matrix.setPolyToPoly] perspective warp
 * - Automatic image analysis (illumination unevenness, dynamic range, paper tint)
 * - Morphological background surface estimation for selective shadow & dark-corner removal
 * - Seven distinct enhancement pipelines + 11 manual adjustment controls
 */
class AndroidDocumentImageProcessor(
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider()
) : DocumentImageProcessor {

    override suspend fun detectDocumentQuad(imageBytes: ByteArray): AppResult<DocumentQuad> =
        withContext(dispatchers.default) {
            if (imageBytes.isEmpty()) {
                return@withContext AppResult.Error(AppError.Validation("Empty image data"))
            }
            runCatching {
                val bitmap = decodeBoundedBitmap(imageBytes, maxDim = 320)
                    ?: return@withContext AppResult.Error(AppError.Validation("Unable to decode image"))
                try {
                    detectQuadFromBitmap(bitmap)
                } finally {
                    bitmap.recycle()
                }
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(AppError.Storage("Boundary detection failed", it)) }
            )
        }

    override suspend fun processImage(
        imageBytes: ByteArray,
        settings: ImageProcessingSettings,
        maxDimensionPx: Int?
    ): AppResult<ProcessedImageResult> = withContext(dispatchers.default) {
        if (imageBytes.isEmpty()) {
            return@withContext AppResult.Error(AppError.Validation("Empty image data"))
        }

        runCatching {
            val targetMaxDim = maxDimensionPx ?: MAX_EXPORT_DIMENSION_PX
            // Decode at higher resolution when cropping so the cropped card/page itself retains full HD detail.
            val decodeMaxDim = if (!settings.cropQuad.isFullFrame()) {
                val q = settings.cropQuad
                val qMinX = minOf(q.topLeft.x, q.topRight.x, q.bottomRight.x, q.bottomLeft.x)
                val qMaxX = maxOf(q.topLeft.x, q.topRight.x, q.bottomRight.x, q.bottomLeft.x)
                val qMinY = minOf(q.topLeft.y, q.topRight.y, q.bottomRight.y, q.bottomLeft.y)
                val qMaxY = maxOf(q.topLeft.y, q.topRight.y, q.bottomRight.y, q.bottomLeft.y)
                val cropFrac = max(0.20f, min(qMaxX - qMinX, qMaxY - qMinY))
                min(MAX_DECODE_FOR_CROP_PX, (targetMaxDim / cropFrac).roundToInt().coerceAtLeast(targetMaxDim))
            } else {
                targetMaxDim
            }
            var working = decodeBoundedBitmap(imageBytes, maxDim = decodeMaxDim)
                ?: return@withContext AppResult.Error(AppError.Validation("Unable to decode image"))

            // 1. Perspective crop & warp (performed at high resolution before final resize)
            if (!settings.cropQuad.isFullFrame()) {
                val warped = warpPerspective(working, settings.cropQuad)
                if (warped !== working) {
                    working.recycle()
                    working = warped
                }
            }

            // Resize warped result down to targetMaxDim only if it exceeds the requested cap
            if (max(working.width, working.height) > targetMaxDim) {
                val s = targetMaxDim.toFloat() / max(working.width, working.height).toFloat()
                val rw = max(1, (working.width * s).roundToInt())
                val rh = max(1, (working.height * s).roundToInt())
                val resized = Bitmap.createScaledBitmap(working, rw, rh, true)
                if (resized !== working) {
                    working.recycle()
                    working = resized
                }
            }

            // 2. Rotation
            val normRotation = ((settings.rotationDegrees % 360) + 360) % 360
            if (normRotation != 0) {
                val rotated = rotateBitmap(working, normRotation)
                if (rotated !== working) {
                    working.recycle()
                    working = rotated
                }
            }

            // 3. Resolve effective parameters (Auto Enhance adapts from image analysis)
            val effective = if (settings.mode == EnhancementMode.AUTO_ENHANCE) {
                resolveAutoSettings(working, settings)
            } else {
                settings
            }

            // 4. Noise reduction (edge-preserving 3x3 smoothing)
            if (effective.noiseReduction > 0.04f) {
                val denoised = applyNoiseReduction(working, effective.noiseReduction)
                if (denoised !== working) {
                    working.recycle()
                    working = denoised
                }
            }

            // 5. Selective shadow removal & background whitening using morphological surface estimation
            val shadowStrength = max(effective.shadows, effective.backgroundWhitening)
            if (effective.mode != EnhancementMode.PHOTO_MODE &&
                effective.mode != EnhancementMode.BLACK_AND_WHITE &&
                shadowStrength > 0.04f
            ) {
                val corrected = removeShadowsAndWhitenBackground(
                    source = working,
                    shadowLift = effective.shadows,
                    whitening = effective.backgroundWhitening,
                    removeColorCast = effective.mode == EnhancementMode.CLEAN_DOCUMENT,
                    plainWhiteMode = effective.mode == EnhancementMode.CLEAN_DOCUMENT
                )
                if (corrected !== working) {
                    working.recycle()
                    working = corrected
                }
            }

            // 6. Mode-specific pipeline + tone curve (exposure, highlights, shadows, brightness, contrast, temperature, saturation)
            val toned = when (effective.mode) {
                EnhancementMode.BLACK_AND_WHITE -> applyLocalAdaptiveBlackAndWhite(
                    source = working,
                    threshold = effective.bwThreshold,
                    contrast = effective.contrast,
                    brightness = effective.brightness
                )
                EnhancementMode.GRAYSCALE -> {
                    val tone = applyToneAndColor(working, effective.copy(saturation = 0f))
                    tone
                }
                EnhancementMode.RESTORE_LINES -> {
                    val w = working.width
                    val h = working.height
                    val px = IntArray(w * h)
                    working.getPixels(px, 0, w, 0, 0, w, h)
                    val restored = DocumentImageEnhancer.enhanceFaintLinesSelectively(px, w, h)
                    Bitmap.createBitmap(restored, w, h, Bitmap.Config.ARGB_8888)
                }
                else -> applyToneAndColor(working, effective)
            }
            if (toned !== working) {
                working.recycle()
                working = toned
            }

            // 7. Text sharpening (unsharp mask)
            if (effective.sharpness > 0.04f) {
                val sharpened = applySharpen(working, amount = effective.sharpness)
                if (sharpened !== working) {
                    working.recycle()
                    working = sharpened
                }
            }

            val out = ByteArrayOutputStream()
            working.compress(Bitmap.CompressFormat.JPEG, EXPORT_JPEG_QUALITY, out)
            val result = ProcessedImageResult(
                bytes = out.toByteArray(),
                widthPx = working.width,
                heightPx = working.height
            )
            working.recycle()
            result
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(AppError.Storage("Image processing failed", it)) }
        )
    }

    private fun resolveAutoSettings(bitmap: Bitmap, base: ImageProcessingSettings): ImageProcessingSettings {
        val stats = analyzeImage(bitmap)
        val isDark = stats.meanLuma < 110f
        val isLowContrast = (stats.p90Luma - stats.p10Luma) < 95f
        val isBright = stats.p90Luma > 238f

        val autoExposure = if (base.exposure != 0f) base.exposure else if (isDark) 0.20f else 0f
        val autoContrast = if (base.contrast != 1f) base.contrast else if (isLowContrast) 1.24f else 1.15f
        val autoHighlights = if (base.highlights != 0f) base.highlights else if (isBright) -0.10f else 0f
        // Remove shadows via luminance-only leveling while retaining the document's original colors
        // (e.g. PAN card sky-blue tint, hologram, natural portrait skin tones).
        val autoShadows = if (base.shadows != 0f) base.shadows else {
            (0.45f + stats.illuminationUnevenness * 0.35f).coerceIn(0.45f, 0.78f)
        }
        val autoWhitening = if (base.backgroundWhitening != 0f) base.backgroundWhitening else {
            (0.28f + stats.illuminationUnevenness * 0.22f).coerceIn(0.28f, 0.50f)
        }
        val autoSaturation = if (base.saturation != 1f) base.saturation else 1.14f
        val autoTemp = if (base.temperature != 0f) base.temperature else 0f
        // Keep text razor-sharp: avoid blurring well-lit scans and apply crisp edge-aware HD sharpening.
        val autoSharpness = if (base.sharpness != 0f) base.sharpness else 0.58f
        val autoNoise = if (base.noiseReduction != 0f) base.noiseReduction else if (isDark) 0.14f else 0f

        return base.copy(
            exposure = autoExposure,
            contrast = autoContrast,
            highlights = autoHighlights,
            shadows = autoShadows,
            backgroundWhitening = autoWhitening,
            saturation = autoSaturation,
            temperature = autoTemp,
            sharpness = autoSharpness,
            noiseReduction = autoNoise
        )
    }

    private fun analyzeImage(bitmap: Bitmap): ImageCharacteristics {
        val sample = Bitmap.createScaledBitmap(bitmap, 64, 64, true)
        val pixels = IntArray(64 * 64)
        sample.getPixels(pixels, 0, 64, 0, 0, 64, 64)
        sample.recycle()

        val hist = IntArray(256)
        var sumLuma = 0L
        var sumR = 0L
        var sumB = 0L

        // 4x4 grid block averages to measure uneven illumination
        val blockSum = LongArray(16)
        val blockCount = IntArray(16)

        for (y in 0 until 64) {
            val by = y / 16
            for (x in 0 until 64) {
                val bx = x / 16
                val c = pixels[y * 64 + x]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val luma = ((r * 77 + g * 150 + b * 29) shr 8).coerceIn(0, 255)
                hist[luma]++
                sumLuma += luma
                sumR += r
                sumB += b
                val bIdx = by * 4 + bx
                blockSum[bIdx] += luma.toLong()
                blockCount[bIdx]++
            }
        }

        val total = pixels.size.toFloat()
        val p10 = percentileFromHistogram(hist, (total * 0.10f).toInt())
        val p90 = percentileFromHistogram(hist, (total * 0.90f).toInt())

        val blockMeans = (0 until 16).map { blockSum[it].toFloat() / max(1, blockCount[it]) }
        val minBlock = blockMeans.minOrNull() ?: 128f
        val maxBlock = blockMeans.maxOrNull() ?: 128f
        val unevenness = ((maxBlock - minBlock) / 180f).coerceIn(0f, 1f)
        val warmRatio = sumR.toFloat() / max(1L, sumB).toFloat()

        return ImageCharacteristics(
            meanLuma = sumLuma / total,
            p10Luma = p10.toFloat(),
            p90Luma = p90.toFloat(),
            illuminationUnevenness = unevenness,
            warmTintRatio = warmRatio
        )
    }

    private fun percentileFromHistogram(hist: IntArray, targetRank: Int): Int {
        var acc = 0
        for (i in hist.indices) {
            acc += hist[i]
            if (acc >= targetRank) return i
        }
        return 255
    }

    /**
     * Estimates the smooth paper illumination surface using a morphological max-filter
     * on a downsampled grid (ignoring dark ink/text strokes), then normalizes shadows & paper tint.
     */
    private fun removeShadowsAndWhitenBackground(
        source: Bitmap,
        shadowLift: Float,
        whitening: Float,
        removeColorCast: Boolean,
        plainWhiteMode: Boolean
    ): Bitmap {
        val w = source.width
        val h = source.height
        val srcPixels = IntArray(w * h)
        source.getPixels(srcPixels, 0, w, 0, 0, w, h)
        val enhanced = DocumentImageEnhancer.removeShadowsAndFlatten(
            pixels = srcPixels,
            w = w,
            h = h,
            shadowLift = shadowLift,
            whitening = whitening,
            removeColorCast = removeColorCast,
            plainWhiteMode = plainWhiteMode
        )
        return Bitmap.createBitmap(enhanced, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun applyLocalAdaptiveBlackAndWhite(
        source: Bitmap,
        threshold: Float,
        contrast: Float,
        brightness: Float
    ): Bitmap {
        val w = source.width
        val h = source.height
        val srcPixels = IntArray(w * h)
        source.getPixels(srcPixels, 0, w, 0, 0, w, h)

        // First flatten uneven lighting/shadows so monochrome B&W looks like a crisp office copier
        // with pure white paper and zero speckled gray shadow patches.
        val flatPixels = DocumentImageEnhancer.removeShadowsAndFlatten(
            pixels = srcPixels,
            w = w,
            h = h,
            shadowLift = 0.85f,
            whitening = 0.82f,
            removeColorCast = true,
            plainWhiteMode = true
        )

        val bgW = max(16, min(96, w / 10))
        val bgH = max(16, min(96, h / 10))
        val flatBitmap = Bitmap.createBitmap(flatPixels, w, h, Bitmap.Config.ARGB_8888)
        val low = Bitmap.createScaledBitmap(flatBitmap, bgW, bgH, true)
        val fullBg = Bitmap.createScaledBitmap(low, w, h, true)
        low.recycle()
        flatBitmap.recycle()

        val bgPixels = IntArray(w * h)
        fullBg.getPixels(bgPixels, 0, w, 0, 0, w, h)
        fullBg.recycle()

        // Local threshold ratio: higher bwThreshold makes more pixels black (darker text)
        val ratio = (0.98f - threshold.coerceIn(0.2f, 0.85f) * 0.28f - brightness * 0.14f)
            .coerceIn(0.58f, 0.96f)
        val steepness = contrast.coerceIn(0.8f, 2.2f)

        for (i in flatPixels.indices) {
            val sp = flatPixels[i]
            val bp = bgPixels[i]
            val sLuma = ((sp shr 16 and 0xFF) * 77 + (sp shr 8 and 0xFF) * 150 + (sp and 0xFF) * 29) shr 8
            val bLuma = max(32, ((bp shr 16 and 0xFF) * 77 + (bp shr 8 and 0xFF) * 150 + (bp and 0xFF) * 29) shr 8)
            val cutoff = bLuma * ratio
            val bw = if (sLuma < cutoff) {
                val dark = ((sLuma / cutoff) * 60f / steepness).roundToInt().coerceIn(0, 65)
                if (dark < 48) 0 else dark
            } else {
                255
            }
            flatPixels[i] = (0xFF shl 24) or (bw shl 16) or (bw shl 8) or bw
        }
        return Bitmap.createBitmap(flatPixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun applyToneAndColor(source: Bitmap, settings: ImageProcessingSettings): Bitmap {
        val w = source.width
        val h = source.height

        // Precompute fast 256-entry tone LUT (exposure, highlights, shadows, brightness, contrast)
        val lut = IntArray(256)
        val expGain = 2f.pow(settings.exposure.coerceIn(-1f, 1f))
        val cFactor = settings.contrast.coerceIn(0.5f, 2.2f)
        val bShift = settings.brightness * 110f

        for (v in 0..255) {
            var x = (v / 255f) * expGain
            // Highlight recovery / boost
            if (x > 0.6f && settings.highlights != 0f) {
                val weight = ((x - 0.6f) / 0.4f).coerceIn(0f, 1f)
                x += settings.highlights * 0.35f * weight
            }
            // Shadow lift for Photo Mode / manual shadows
            if (x < 0.45f && settings.shadows > 0f && settings.mode == EnhancementMode.PHOTO_MODE) {
                val weight = ((0.45f - x) / 0.45f).coerceIn(0f, 1f)
                x += settings.shadows * 0.25f * weight
            }
            val contrasted = ((x - 0.5f) * cFactor + 0.5f) * 255f + bShift
            lut[v] = contrasted.roundToInt().coerceIn(0, 255)
        }

        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val tempShift = settings.temperature.coerceIn(-0.5f, 0.5f) * 38f
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (lut[(c shr 16) and 0xFF] + tempShift).roundToInt().coerceIn(0, 255)
            val g = lut[(c shr 8) and 0xFF]
            val b = (lut[c and 0xFF] - tempShift).roundToInt().coerceIn(0, 255)
            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        val toned = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        if (abs(settings.saturation - 1f) < 0.02f) {
            return toned
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val cm = ColorMatrix().apply { setSaturation(settings.saturation.coerceIn(0f, 2f)) }
        val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(cm) }
        canvas.drawBitmap(toned, 0f, 0f, paint)
        toned.recycle()
        return out
    }

    private fun applyNoiseReduction(source: Bitmap, strength: Float): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 3 || h < 3) return source

        val src = IntArray(w * h)
        val dst = src.copyOf()
        source.getPixels(src, 0, w, 0, 0, w, h)
        val alpha = (strength.coerceIn(0f, 1f) * 0.65f)

        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                val c = src[idx]
                val cr = (c shr 16) and 0xFF
                val cg = (c shr 8) and 0xFF
                val cb = c and 0xFF

                val n1 = src[idx - 1]
                val n2 = src[idx + 1]
                val n3 = src[idx - w]
                val n4 = src[idx + w]

                val avgR = (((n1 shr 16) and 0xFF) + ((n2 shr 16) and 0xFF) + ((n3 shr 16) and 0xFF) + ((n4 shr 16) and 0xFF)) / 4
                val avgG = (((n1 shr 8) and 0xFF) + ((n2 shr 8) and 0xFF) + ((n3 shr 8) and 0xFF) + ((n4 shr 8) and 0xFF)) / 4
                val avgB = ((n1 and 0xFF) + (n2 and 0xFF) + (n3 and 0xFF) + (n4 and 0xFF)) / 4

                // Edge-preserving: reduce blur strength on high-contrast text edges
                val diff = abs(cr - avgR) + abs(cg - avgG) + abs(cb - avgB)
                val localAlpha = if (diff > 90) alpha * 0.15f else alpha

                val r = (cr + (avgR - cr) * localAlpha).roundToInt().coerceIn(0, 255)
                val g = (cg + (avgG - cg) * localAlpha).roundToInt().coerceIn(0, 255)
                val b = (cb + (avgB - cb) * localAlpha).roundToInt().coerceIn(0, 255)
                dst[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return Bitmap.createBitmap(dst, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun decodeBoundedBitmap(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxDim * 2 || bounds.outHeight / sampleSize > maxDim * 2) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        val oriented = applyExifOrientation(bytes, decoded)
        val scale = minOf(maxDim.toFloat() / oriented.width, maxDim.toFloat() / oriented.height, 1f)
        if (scale >= 0.99f) return oriented
        val targetW = max(1, (oriented.width * scale).roundToInt())
        val targetH = max(1, (oriented.height * scale).roundToInt())
        val scaled = Bitmap.createScaledBitmap(oriented, targetW, targetH, true)
        if (scaled !== oriented) oriented.recycle()
        return scaled
    }

    private fun applyExifOrientation(bytes: ByteArray, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            android.media.ExifInterface(java.io.ByteArrayInputStream(bytes))
                .getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION,
                    android.media.ExifInterface.ORIENTATION_NORMAL
                )
        }.getOrDefault(android.media.ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            android.media.ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            android.media.ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (transformed !== bitmap) bitmap.recycle()
        return transformed
    }

    private fun detectQuadFromBitmap(bitmap: Bitmap): DocumentQuad {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 16 || h < 16) return DocumentQuad.DEFAULT_FULL_FRAME
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        return DocumentQuadDetector.detectFromArgb(pixels, w, h)
    }

    private fun warpPerspective(source: Bitmap, quad: DocumentQuad): Bitmap {
        val w = source.width.toFloat()
        val h = source.height.toFloat()

        // Slight inward inset toward the quad centroid prevents sub-pixel background slivers
        // caused by rounded card corners, slight lens distortion, or thumb placement on edges.
        val cx = (quad.topLeft.x + quad.topRight.x + quad.bottomRight.x + quad.bottomLeft.x) * 0.25f
        val cy = (quad.topLeft.y + quad.topRight.y + quad.bottomRight.y + quad.bottomLeft.y) * 0.25f
        fun inset(px: Float, py: Float): Pair<Float, Float> {
            val ix = px + (cx - px) * CROP_INSET_FRACTION
            val iy = py + (cy - py) * CROP_INSET_FRACTION
            return Pair((ix.coerceIn(0f, 1f)) * w, (iy.coerceIn(0f, 1f)) * h)
        }

        val (tlX, tlY) = inset(quad.topLeft.x, quad.topLeft.y)
        val (trX, trY) = inset(quad.topRight.x, quad.topRight.y)
        val (brX, brY) = inset(quad.bottomRight.x, quad.bottomRight.y)
        val (blX, blY) = inset(quad.bottomLeft.x, quad.bottomLeft.y)

        val topWidth = hypot(trX - tlX, trY - tlY)
        val bottomWidth = hypot(brX - blX, brY - blY)
        val leftHeight = hypot(blX - tlX, blY - tlY)
        val rightHeight = hypot(brX - trX, brY - trY)

        val outW = max(32, max(topWidth, bottomWidth).roundToInt())
        val outH = max(32, max(leftHeight, rightHeight).roundToInt())

        val srcPoints = floatArrayOf(tlX, tlY, trX, trY, brX, brY, blX, blY)
        val dstPoints = floatArrayOf(
            0f, 0f,
            outW.toFloat(), 0f,
            outW.toFloat(), outH.toFloat(),
            0f, outH.toFloat()
        )

        val matrix = Matrix()
        if (!matrix.setPolyToPoly(srcPoints, 0, dstPoints, 0, 4)) {
            // Fallback to bounding-box crop rather than returning the entire uncropped frame.
            val minX = minOf(tlX, trX, brX, blX).roundToInt().coerceIn(0, source.width - 1)
            val minY = minOf(tlY, trY, brY, blY).roundToInt().coerceIn(0, source.height - 1)
            val maxX = maxOf(tlX, trX, brX, blX).roundToInt().coerceIn(minX + 1, source.width)
            val maxY = maxOf(tlY, trY, brY, blY).roundToInt().coerceIn(minY + 1, source.height)
            return Bitmap.createBitmap(source, minX, minY, maxX - minX, maxY - minY)
        }

        val output = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawColor(android.graphics.Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, matrix, paint)
        return output
    }

    private fun rotateBitmap(source: Bitmap, degrees: Int): Bitmap {
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    private fun applySharpen(source: Bitmap, amount: Float): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 3 || h < 3) return source
        val src = IntArray(w * h)
        source.getPixels(src, 0, w, 0, 0, w, h)
        val sharpened = DocumentImageEnhancer.applyEdgeAwareUnsharpMask(src, w, h, amount)
        return Bitmap.createBitmap(sharpened, w, h, Bitmap.Config.ARGB_8888)
    }

    companion object {
        private const val MAX_EXPORT_DIMENSION_PX = 3000
        private const val MAX_DECODE_FOR_CROP_PX = 4096
        private const val EXPORT_JPEG_QUALITY = 95
        private const val CROP_INSET_FRACTION = 0.012f
    }
}
