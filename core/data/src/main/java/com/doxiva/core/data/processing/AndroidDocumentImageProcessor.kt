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
                val bitmap = decodeBoundedBitmap(imageBytes, maxDim = 256)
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
            var working = decodeBoundedBitmap(imageBytes, maxDim = targetMaxDim)
                ?: return@withContext AppResult.Error(AppError.Validation("Unable to decode image"))

            // 1. Perspective crop & warp
            if (!settings.cropQuad.isFullFrame()) {
                val warped = warpPerspective(working, settings.cropQuad)
                if (warped !== working) {
                    working.recycle()
                    working = warped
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
                    removeColorCast = effective.mode == EnhancementMode.MAGIC_COLOR ||
                        effective.mode == EnhancementMode.CLEAN_DOCUMENT ||
                        effective.mode == EnhancementMode.AUTO_ENHANCE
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

        val autoExposure = if (base.exposure != 0f) base.exposure else if (isDark) 0.28f else 0f
        val autoContrast = if (base.contrast != 1f) base.contrast else if (isLowContrast) 1.28f else 1.14f
        val autoHighlights = if (base.highlights != 0f) base.highlights else if (isBright) -0.18f else 0f
        val autoShadows = if (base.shadows != 0f) base.shadows else {
            (0.35f + stats.illuminationUnevenness * 0.5f).coerceIn(0.35f, 0.85f)
        }
        val autoWhitening = if (base.backgroundWhitening != 0f) base.backgroundWhitening else {
            (0.45f + stats.illuminationUnevenness * 0.4f).coerceIn(0.45f, 0.85f)
        }
        val autoTemp = if (base.temperature != 0f) base.temperature else {
            // Counteract warm/yellow paper tint gently
            if (stats.warmTintRatio > 1.08f) -0.12f else 0f
        }
        val autoSharpness = if (base.sharpness != 0f) base.sharpness else 0.30f
        val autoNoise = if (base.noiseReduction != 0f) base.noiseReduction else if (isDark) 0.25f else 0.10f

        return base.copy(
            exposure = autoExposure,
            contrast = autoContrast,
            highlights = autoHighlights,
            shadows = autoShadows,
            backgroundWhitening = autoWhitening,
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
        removeColorCast: Boolean
    ): Bitmap {
        val w = source.width
        val h = source.height
        val bgW = max(16, min(128, w / 8))
        val bgH = max(16, min(128, h / 8))
        val down = Bitmap.createScaledBitmap(source, bgW, bgH, true)
        val bgPixels = IntArray(bgW * bgH)
        down.getPixels(bgPixels, 0, bgW, 0, 0, bgW, bgH)
        down.recycle()

        // 3x3 morphological dilation (max filter) suppresses thin dark text strokes
        val dilated = bgPixels.copyOf()
        for (y in 1 until bgH - 1) {
            for (x in 1 until bgW - 1) {
                var maxR = 0
                var maxG = 0
                var maxB = 0
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        val c = bgPixels[(y + dy) * bgW + (x + dx)]
                        maxR = max(maxR, (c shr 16) and 0xFF)
                        maxG = max(maxG, (c shr 8) and 0xFF)
                        maxB = max(maxB, c and 0xFF)
                    }
                }
                dilated[y * bgW + x] = (0xFF shl 24) or (maxR shl 16) or (maxG shl 8) or maxB
            }
        }

        val bgBitmap = Bitmap.createBitmap(dilated, bgW, bgH, Bitmap.Config.ARGB_8888)
        val fullBg = Bitmap.createScaledBitmap(bgBitmap, w, h, true)
        bgBitmap.recycle()

        val srcPixels = IntArray(w * h)
        val fullBgPixels = IntArray(w * h)
        source.getPixels(srcPixels, 0, w, 0, 0, w, h)
        fullBg.getPixels(fullBgPixels, 0, w, 0, 0, w, h)
        fullBg.recycle()

        val targetWhite = (228 + (whitening.coerceIn(0f, 1f) * 25)).roundToInt()
        val blend = max(shadowLift, whitening).coerceIn(0f, 1f)

        for (i in srcPixels.indices) {
            val sp = srcPixels[i]
            val bp = fullBgPixels[i]

            val sr = (sp shr 16) and 0xFF
            val sg = (sp shr 8) and 0xFF
            val sb = sp and 0xFF

            val br = max(24, (bp shr 16) and 0xFF)
            val bg = max(24, (bp shr 8) and 0xFF)
            val bb = max(24, bp and 0xFF)

            val nr: Int
            val ng: Int
            val nb: Int
            if (removeColorCast) {
                nr = min(255, (sr * targetWhite) / br)
                ng = min(255, (sg * targetWhite) / bg)
                nb = min(255, (sb * targetWhite) / bb)
            } else {
                val bgLuma = max(24, (br * 77 + bg * 150 + bb * 29) shr 8)
                val scale = targetWhite.toFloat() / bgLuma.toFloat()
                nr = min(255, (sr * scale).roundToInt())
                ng = min(255, (sg * scale).roundToInt())
                nb = min(255, (sb * scale).roundToInt())
            }

            // Lift dark regions slightly stronger than already-bright areas
            val pixelLuma = (sr * 77 + sg * 150 + sb * 29) shr 8
            val localBlend = if (pixelLuma < 140) min(1f, blend * 1.15f) else blend

            val r = (sr + (nr - sr) * localBlend).roundToInt().coerceIn(0, 255)
            val g = (sg + (ng - sg) * localBlend).roundToInt().coerceIn(0, 255)
            val b = (sb + (nb - sb) * localBlend).roundToInt().coerceIn(0, 255)
            srcPixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        return Bitmap.createBitmap(srcPixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun applyLocalAdaptiveBlackAndWhite(
        source: Bitmap,
        threshold: Float,
        contrast: Float,
        brightness: Float
    ): Bitmap {
        val w = source.width
        val h = source.height
        val bgW = max(16, min(96, w / 10))
        val bgH = max(16, min(96, h / 10))
        val low = Bitmap.createScaledBitmap(source, bgW, bgH, true)
        val fullBg = Bitmap.createScaledBitmap(low, w, h, true)
        low.recycle()

        val srcPixels = IntArray(w * h)
        val bgPixels = IntArray(w * h)
        source.getPixels(srcPixels, 0, w, 0, 0, w, h)
        fullBg.getPixels(bgPixels, 0, w, 0, 0, w, h)
        fullBg.recycle()

        // Local threshold ratio: higher bwThreshold makes more pixels black (darker text)
        val ratio = (0.98f - threshold.coerceIn(0.2f, 0.85f) * 0.30f - brightness * 0.15f)
            .coerceIn(0.55f, 0.96f)
        val steepness = contrast.coerceIn(0.8f, 2.2f)

        for (i in srcPixels.indices) {
            val sp = srcPixels[i]
            val bp = bgPixels[i]
            val sLuma = ((sp shr 16 and 0xFF) * 77 + (sp shr 8 and 0xFF) * 150 + (sp and 0xFF) * 29) shr 8
            val bLuma = max(32, ((bp shr 16 and 0xFF) * 77 + (bp shr 8 and 0xFF) * 150 + (bp and 0xFF) * 29) shr 8)
            val cutoff = bLuma * ratio
            val bw = if (sLuma < cutoff) {
                val dark = ((sLuma / cutoff) * 70f / steepness).roundToInt().coerceIn(0, 80)
                if (dark < 55) 0 else dark
            } else {
                255
            }
            srcPixels[i] = (0xFF shl 24) or (bw shl 16) or (bw shl 8) or bw
        }
        return Bitmap.createBitmap(srcPixels, w, h, Bitmap.Config.ARGB_8888)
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
        val scale = minOf(maxDim.toFloat() / decoded.width, maxDim.toFloat() / decoded.height, 1f)
        if (scale >= 0.99f) return decoded
        val targetW = max(1, (decoded.width * scale).roundToInt())
        val targetH = max(1, (decoded.height * scale).roundToInt())
        val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    private fun detectQuadFromBitmap(bitmap: Bitmap): DocumentQuad {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 16 || h < 16) return DocumentQuad.DEFAULT_FULL_FRAME

        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val luma = IntArray(w * h)
        for (i in pixels.indices) {
            val c = pixels[i]
            luma[i] = ((c shr 16 and 0xFF) * 77 + (c shr 8 and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
        }

        val colEnergy = LongArray(w)
        val rowEnergy = LongArray(h)
        for (y in 1 until h - 1) {
            val rowOffset = y * w
            for (x in 1 until w - 1) {
                val gx = abs(luma[rowOffset + x + 1] - luma[rowOffset + x - 1])
                val gy = abs(luma[(y + 1) * w + x] - luma[(y - 1) * w + x])
                val mag = gx + gy
                if (mag > 24) {
                    colEnergy[x] += mag.toLong()
                    rowEnergy[y] += mag.toLong()
                }
            }
        }

        val leftIdx = findStrongEdgeIndex(colEnergy, start = 2, end = w / 3, fromStart = true)
        val rightIdx = findStrongEdgeIndex(colEnergy, start = (2 * w) / 3, end = w - 3, fromStart = false)
        val topIdx = findStrongEdgeIndex(rowEnergy, start = 2, end = h / 3, fromStart = true)
        val bottomIdx = findStrongEdgeIndex(rowEnergy, start = (2 * h) / 3, end = h - 3, fromStart = false)

        val left = (leftIdx.toFloat() / w).coerceIn(0f, 0.35f)
        val right = (rightIdx.toFloat() / w).coerceIn(0.65f, 1f)
        val top = (topIdx.toFloat() / h).coerceIn(0f, 0.35f)
        val bottom = (bottomIdx.toFloat() / h).coerceIn(0.65f, 1f)

        if ((right - left) < 0.35f || (bottom - top) < 0.35f) {
            return DocumentQuad.DEFAULT_FULL_FRAME
        }

        return DocumentQuad(
            topLeft = NormalizedPoint(left, top),
            topRight = NormalizedPoint(right, top),
            bottomRight = NormalizedPoint(right, bottom),
            bottomLeft = NormalizedPoint(left, bottom)
        )
    }

    private fun findStrongEdgeIndex(energy: LongArray, start: Int, end: Int, fromStart: Boolean): Int {
        if (start >= end) return if (fromStart) 0 else energy.lastIndex
        var maxVal = 0L
        var bestIdx = if (fromStart) 0 else energy.lastIndex
        val avg = energy.slice(start..end).average()
        if (fromStart) {
            for (i in start..end) {
                if (energy[i] > maxVal && energy[i] > avg * 1.6) {
                    maxVal = energy[i]
                    bestIdx = i
                }
            }
        } else {
            for (i in end downTo start) {
                if (energy[i] > maxVal && energy[i] > avg * 1.6) {
                    maxVal = energy[i]
                    bestIdx = i
                }
            }
        }
        return bestIdx
    }

    private fun warpPerspective(source: Bitmap, quad: DocumentQuad): Bitmap {
        val w = source.width.toFloat()
        val h = source.height.toFloat()

        val tlX = quad.topLeft.x * w
        val tlY = quad.topLeft.y * h
        val trX = quad.topRight.x * w
        val trY = quad.topRight.y * h
        val brX = quad.bottomRight.x * w
        val brY = quad.bottomRight.y * h
        val blX = quad.bottomLeft.x * w
        val blY = quad.bottomLeft.y * h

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
        val dst = src.copyOf()
        source.getPixels(src, 0, w, 0, 0, w, h)

        val weight = amount.coerceIn(0f, 1f) * 0.75f
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                val c = src[idx]
                val up = src[idx - w]
                val down = src[idx + w]
                val left = src[idx - 1]
                val right = src[idx + 1]

                val r = sharpenChannel((c shr 16) and 0xFF, (up shr 16) and 0xFF, (down shr 16) and 0xFF, (left shr 16) and 0xFF, (right shr 16) and 0xFF, weight)
                val g = sharpenChannel((c shr 8) and 0xFF, (up shr 8) and 0xFF, (down shr 8) and 0xFF, (left shr 8) and 0xFF, (right shr 8) and 0xFF, weight)
                val b = sharpenChannel(c and 0xFF, up and 0xFF, down and 0xFF, left and 0xFF, right and 0xFF, weight)

                dst[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return Bitmap.createBitmap(dst, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun sharpenChannel(c: Int, up: Int, down: Int, left: Int, right: Int, weight: Float): Int {
        val laplacian = 4 * c - up - down - left - right
        return (c + laplacian * weight).roundToInt().coerceIn(0, 255)
    }

    companion object {
        private const val MAX_EXPORT_DIMENSION_PX = 2400
        private const val EXPORT_JPEG_QUALITY = 92
    }
}
