package com.doxiva.core.data.processing

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-Kotlin HD document enhancement engine for:
 * 1. Multi-scale illumination estimation & shadow removal (2-pass morphological dilation + box blur)
 * 2. Plain-white paper normalization that flattens gray/yellow paper to crisp white while preserving
 *    colored photos, seals, stamps, signatures, and header bands
 * 3. Ink-clarity darkening for printed/handwritten text (low-saturation dark strokes)
 * 4. Edge-aware HD unsharp masking with noise dead-zone and halo clamping
 */
object DocumentImageEnhancer {

    /**
     * Flattens uneven lighting/shadows using a 2-pass morphological max-filter illumination surface
     * smoothed with a separable box blur.
     *
     * When [plainWhiteMode] is enabled (used for Auto Enhance / Clean Document), near-white
     * low-saturation paper pixels are smoothly stretched to pure white (250..255) and dark
     * low-saturation ink strokes are crisply anchored — producing a flatbed-style plain HD scan
     * while keeping saturated colors (photos, headers, stamps, blue/red ink) vibrant.
     */
    fun removeShadowsAndFlatten(
        pixels: IntArray,
        w: Int,
        h: Int,
        shadowLift: Float,
        whitening: Float,
        removeColorCast: Boolean,
        plainWhiteMode: Boolean
    ): IntArray {
        if (w < 8 || h < 8 || pixels.size < w * h) return pixels

        val bgW = max(12, min(96, w / 8))
        val bgH = max(12, min(96, h / 8))
        val bgR = FloatArray(bgW * bgH)
        val bgG = FloatArray(bgW * bgH)
        val bgB = FloatArray(bgW * bgH)

        // Downsample with area averaging to prevent aliasing artifacts in the illumination map.
        val cellW = w.toFloat() / bgW
        val cellH = h.toFloat() / bgH
        for (by in 0 until bgH) {
            val y0 = (by * cellH).toInt().coerceIn(0, h - 1)
            val y1 = ((by + 1) * cellH).toInt().coerceIn(y0 + 1, h)
            for (bx in 0 until bgW) {
                val x0 = (bx * cellW).toInt().coerceIn(0, w - 1)
                val x1 = ((bx + 1) * cellW).toInt().coerceIn(x0 + 1, w)
                var sr = 0L
                var sg = 0L
                var sb = 0L
                var cnt = 0
                for (y in y0 until y1) {
                    val row = y * w
                    for (x in x0 until x1) {
                        val c = pixels[row + x]
                        sr += (c shr 16) and 0xFF
                        sg += (c shr 8) and 0xFF
                        sb += c and 0xFF
                        cnt++
                    }
                }
                val idx = by * bgW + bx
                bgR[idx] = sr.toFloat() / max(1, cnt)
                bgG[idx] = sg.toFloat() / max(1, cnt)
                bgB[idx] = sb.toFloat() / max(1, cnt)
            }
        }

        // Morphological closing (2x dilate -> 2x erode) suppresses thick dark headers, QR blocks,
        // and red/blue stamps while pulling steep shadow edges (book spines) back accurately.
        val dR1 = dilate3x3(bgR, bgW, bgH)
        val dG1 = dilate3x3(bgG, bgW, bgH)
        val dB1 = dilate3x3(bgB, bgW, bgH)
        val dR2 = dilate3x3(dR1, bgW, bgH)
        val dG2 = dilate3x3(dG1, bgW, bgH)
        val dB2 = dilate3x3(dB1, bgW, bgH)
        val cR = erode3x3(erode3x3(dR2, bgW, bgH), bgW, bgH)
        val cG = erode3x3(erode3x3(dG2, bgW, bgH), bgW, bgH)
        val cB = erode3x3(erode3x3(dB2, bgW, bgH), bgW, bgH)

        // Gentle smoothing removes blockiness without smearing bright pixels into steep shadow gutters.
        val smoothR = boxBlurSeparable(cR, bgW, bgH, radius = 1)
        val smoothG = boxBlurSeparable(cG, bgW, bgH, radius = 1)
        val smoothB = boxBlurSeparable(cB, bgW, bgH, radius = 1)

        // Check whether the document has a mostly light background (paper/card) vs dark/colored cover (passport).
        val bgLumaSamples = FloatArray(bgW * bgH) { i ->
            smoothR[i] * 0.299f + smoothG[i] * 0.587f + smoothB[i] * 0.114f
        }
        val bgSatSamples = FloatArray(bgW * bgH) { i ->
            val maxC = max(smoothR[i], max(smoothG[i], smoothB[i]))
            val minC = min(smoothR[i], min(smoothG[i], smoothB[i]))
            if (maxC > 1f) (maxC - minC) / maxC else 0f
        }
        val medianBgLuma = percentile(bgLumaSamples, 0.50f)
        val medianBgSat = percentile(bgSatSamples, 0.50f)
        val isDarkOrColoredCover = medianBgLuma < 85f || medianBgSat > 0.45f
        // Never bleach dark/saturated covers (e.g. navy passport) to white paper.
        if (isDarkOrColoredCover) {
            return pixels
        }
        val applyPlainWhite = plainWhiteMode

        val targetWhite = if (applyPlainWhite) {
            (242f + whitening.coerceIn(0f, 1f) * 13f) // 242..255 crisp plain white
        } else {
            (228f + whitening.coerceIn(0f, 1f) * 24f)
        }
        val baseBlend = max(shadowLift, whitening).coerceIn(0f, 1f)

        val out = IntArray(w * h)
        for (y in 0 until h) {
            val fy = (y.toFloat() / max(1, h - 1)) * (bgH - 1)
            val y0 = fy.toInt().coerceIn(0, bgH - 1)
            val y1 = min(bgH - 1, y0 + 1)
            val ty = fy - y0
            val row = y * w
            val bRow0 = y0 * bgW
            val bRow1 = y1 * bgW

            for (x in 0 until w) {
                val fx = (x.toFloat() / max(1, w - 1)) * (bgW - 1)
                val x0 = fx.toInt().coerceIn(0, bgW - 1)
                val x1 = min(bgW - 1, x0 + 1)
                val tx = fx - x0

                val sp = pixels[row + x]
                val sr = ((sp shr 16) and 0xFF).toFloat()
                val sg = ((sp shr 8) and 0xFF).toFloat()
                val sb = (sp and 0xFF).toFloat()

                // Detect pixel saturation so vivid stamps, logos, photos, and blue/red signatures aren't bleached.
                val srcMax = max(sr, max(sg, sb))
                val srcMin = min(sr, min(sg, sb))
                val srcSat = if (srcMax > 1f) (srcMax - srcMin) / srcMax else 0f

                // For saturated stamps/headers/photos, floor the illumination estimate so dividing
                // doesn't bleach a solid red stamp, dark navy header, or portrait face into white paper.
                val satBgFloor = if (srcSat > 0.24f) medianBgLuma * 0.80f else 24f
                val rawBr = max(24f, bilinear(smoothR, bRow0, bRow1, x0, x1, tx, ty))
                val rawBg = max(24f, bilinear(smoothG, bRow0, bRow1, x0, x1, tx, ty))
                val rawBb = max(24f, bilinear(smoothB, bRow0, bRow1, x0, x1, tx, ty))
                val br = max(rawBr, satBgFloor)
                val bg = max(rawBg, satBgFloor)
                val bb = max(rawBb, satBgFloor)

                val nr: Float
                val ng: Float
                val nb: Float
                if (removeColorCast) {
                    nr = min(255f, sr * (targetWhite / br))
                    ng = min(255f, sg * (targetWhite / bg))
                    nb = min(255f, sb * (targetWhite / bb))
                } else {
                    val bgL = max(24f, br * 0.299f + bg * 0.587f + bb * 0.114f)
                    val scale = targetWhite / bgL
                    nr = min(255f, sr * scale)
                    ng = min(255f, sg * scale)
                    nb = min(255f, sb * scale)
                }

                val srcLuma = sr * 0.299f + sg * 0.587f + sb * 0.114f
                val localBlend = when {
                    applyPlainWhite && srcSat < 0.22f -> min(1f, baseBlend * 1.15f)
                    srcLuma < 140f -> min(1f, baseBlend * 1.08f)
                    else -> baseBlend * (1f - srcSat * 0.45f)
                }

                var r = sr + (nr - sr) * localBlend
                var g = sg + (ng - sg) * localBlend
                var b = sb + (nb - sb) * localBlend

                if (applyPlainWhite) {
                    val nMax = max(r, max(g, b))
                    val nMin = min(r, min(g, b))
                    val nSat = if (nMax > 1f) (nMax - nMin) / nMax else 0f
                    val nLuma = r * 0.299f + g * 0.587f + b * 0.114f

                    if (nSat < 0.15f) {
                        // Soft-knee plain white paper push: neutral background >= 200 smoothly becomes crisp white (248..255).
                        if (nLuma >= 200f) {
                            val t = ((nLuma - 200f) / 55f).coerceIn(0f, 1f)
                            val push = t * t * (3f - 2f * t) // smoothstep
                            r += (255f - r) * push * 0.94f
                            g += (255f - g) * push * 0.94f
                            b += (255f - b) * push * 0.94f
                        } else if (nLuma <= 178f) {
                            // Rich dark ink punch for crisp text, QR codes, and faded thermal receipts.
                            val t = ((178f - nLuma) / 178f).coerceIn(0f, 1f)
                            val darken = 1f - (t * 0.48f + 0.16f)
                            r *= darken
                            g *= darken
                            b *= darken
                        }
                    } else if (nSat < 0.24f && nLuma >= 232f) {
                        // Very faint paper tint near highlights -> gentle nudge toward clean white.
                        val t = ((nLuma - 232f) / 23f).coerceIn(0f, 1f) * 0.38f
                        r += (255f - r) * t
                        g += (255f - g) * t
                        b += (255f - b) * t
                    }
                }

                val ri = r.roundToInt().coerceIn(0, 255)
                val gi = g.roundToInt().coerceIn(0, 255)
                val bi = b.roundToInt().coerceIn(0, 255)
                out[row + x] = (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
            }
        }
        return out
    }

    /**
     * Edge-aware HD Unsharp Mask using a 3x3 Gaussian-like reference blur.
     * - Dead-zone (|detail| <= 3) avoids amplifying subtle sensor grain on plain white paper.
     * - Clamping prevents harsh white ringing halos around dark text strokes.
     */
    fun applyEdgeAwareUnsharpMask(pixels: IntArray, w: Int, h: Int, amount: Float): IntArray {
        if (w < 3 || h < 3 || amount <= 0.02f || pixels.size < w * h) return pixels
        val out = pixels.copyOf()
        val gain = amount.coerceIn(0f, 1.2f) * 1.65f
        val maxDelta = 42f

        for (y in 1 until h - 1) {
            val r0 = (y - 1) * w
            val r1 = y * w
            val r2 = (y + 1) * w
            for (x in 1 until w - 1) {
                val idx = r1 + x
                val c = pixels[idx]
                val cr = (c shr 16) and 0xFF
                val cg = (c shr 8) and 0xFF
                val cb = c and 0xFF

                // 3x3 Gaussian weights: center 4, cardinal 2, diagonal 1 (sum = 16)
                val n0 = pixels[r0 + x - 1]; val n1 = pixels[r0 + x]; val n2 = pixels[r0 + x + 1]
                val n3 = pixels[r1 + x - 1];                          val n5 = pixels[r1 + x + 1]
                val n6 = pixels[r2 + x - 1]; val n7 = pixels[r2 + x]; val n8 = pixels[r2 + x + 1]

                val br = (
                    ((n0 shr 16) and 0xFF) + 2 * ((n1 shr 16) and 0xFF) + ((n2 shr 16) and 0xFF) +
                        2 * ((n3 shr 16) and 0xFF) + 4 * cr + 2 * ((n5 shr 16) and 0xFF) +
                        ((n6 shr 16) and 0xFF) + 2 * ((n7 shr 16) and 0xFF) + ((n8 shr 16) and 0xFF)
                    ) / 16f
                val bg = (
                    ((n0 shr 8) and 0xFF) + 2 * ((n1 shr 8) and 0xFF) + ((n2 shr 8) and 0xFF) +
                        2 * ((n3 shr 8) and 0xFF) + 4 * cg + 2 * ((n5 shr 8) and 0xFF) +
                        ((n6 shr 8) and 0xFF) + 2 * ((n7 shr 8) and 0xFF) + ((n8 shr 8) and 0xFF)
                    ) / 16f
                val bb = (
                    (n0 and 0xFF) + 2 * (n1 and 0xFF) + (n2 and 0xFF) +
                        2 * (n3 and 0xFF) + 4 * cb + 2 * (n5 and 0xFF) +
                        (n6 and 0xFF) + 2 * (n7 and 0xFF) + (n8 and 0xFF)
                    ) / 16f

                val dr = cr - br
                val dg = cg - bg
                val db = cb - bb
                val detailMag = max(abs(dr), max(abs(dg), abs(db)))
                if (detailMag <= 3f) continue

                val nr = (cr + (dr * gain).coerceIn(-maxDelta, maxDelta)).roundToInt().coerceIn(0, 255)
                val ng = (cg + (dg * gain).coerceIn(-maxDelta, maxDelta)).roundToInt().coerceIn(0, 255)
                val nb = (cb + (db * gain).coerceIn(-maxDelta, maxDelta)).roundToInt().coerceIn(0, 255)
                out[idx] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        return out
    }

    /**
     * Selectively restores and sharpens ONLY faint/faded lines and text (e.g. light pencil notes,
     * faded thermal receipts, weak photocopies, thin form gridlines):
     * - Plain paper / flat noise (drop <= 10) is left untouched.
     * - Already dark or already crisp/sharp lines (drop >= 125 or local gradient >= 115) receive
     *   zero extra sharpening or darkening, avoiding halos and over-sharpening.
     * - Faint strokes (drop 10..125 with soft edges) are smoothly darkened and sharpened.
     */
    fun enhanceFaintLinesSelectively(pixels: IntArray, w: Int, h: Int): IntArray {
        if (w < 5 || h < 5 || pixels.size < w * h) return pixels

        val luma = FloatArray(w * h) { i ->
            val c = pixels[i]
            ((c shr 16) and 0xFF) * 0.299f + ((c shr 8) and 0xFF) * 0.587f + (c and 0xFF) * 0.114f
        }
        // Local paper brightness via 5x5 max-filter (separable 1D max passes)
        val localBg = maxFilter5x5(luma, w, h)
        val out = pixels.copyOf()

        for (y in 1 until h - 1) {
            val r0 = (y - 1) * w
            val r1 = y * w
            val r2 = (y + 1) * w
            for (x in 1 until w - 1) {
                val idx = r1 + x
                val cLuma = luma[idx]
                val drop = localBg[idx] - cLuma
                // Ignore pure paper and tiny compression noise
                if (drop <= 10f) continue

                // Already very dark bold ink — leave completely untouched
                if (drop >= 125f) continue

                val upL = luma[r0 + x]
                val downL = luma[r2 + x]
                val leftL = luma[r1 + x - 1]
                val rightL = luma[r1 + x + 1]
                val maxGrad = max(
                    max(abs(cLuma - upL), abs(cLuma - downL)),
                    max(abs(cLuma - leftL), abs(cLuma - rightL))
                )
                // Already razor-sharp edge — leave untouched
                if (maxGrad >= 115f) continue

                // Smooth bell weight peaking on faint/faded strokes (drop ~28..72)
                val fadeIn = ((drop - 10f) / 18f).coerceIn(0f, 1f)
                val fadeOut = ((125f - drop) / 53f).coerceIn(0f, 1f)
                val sharpDamper = ((115f - maxGrad) / 50f).coerceIn(0f, 1f)
                val weight = fadeIn * fadeOut * sharpDamper
                if (weight <= 0.01f) continue

                val c = pixels[idx]
                val cr = ((c shr 16) and 0xFF).toFloat()
                val cg = ((c shr 8) and 0xFF).toFloat()
                val cb = (c and 0xFF).toFloat()

                // 3x3 Gaussian reference blur for halo-free selective unsharp masking
                val n0 = pixels[r0 + x - 1]; val n1 = pixels[r0 + x]; val n2 = pixels[r0 + x + 1]
                val n3 = pixels[r1 + x - 1];                          val n5 = pixels[r1 + x + 1]
                val n6 = pixels[r2 + x - 1]; val n7 = pixels[r2 + x]; val n8 = pixels[r2 + x + 1]

                val br = (
                    ((n0 shr 16) and 0xFF) + 2 * ((n1 shr 16) and 0xFF) + ((n2 shr 16) and 0xFF) +
                        2 * ((n3 shr 16) and 0xFF) + 4 * cr + 2 * ((n5 shr 16) and 0xFF) +
                        ((n6 shr 16) and 0xFF) + 2 * ((n7 shr 16) and 0xFF) + ((n8 shr 16) and 0xFF)
                    ) / 16f
                val bg = (
                    ((n0 shr 8) and 0xFF) + 2 * ((n1 shr 8) and 0xFF) + ((n2 shr 8) and 0xFF) +
                        2 * ((n3 shr 8) and 0xFF) + 4 * cg + 2 * ((n5 shr 8) and 0xFF) +
                        ((n6 shr 8) and 0xFF) + 2 * ((n7 shr 8) and 0xFF) + ((n8 shr 8) and 0xFF)
                    ) / 16f
                val bb = (
                    (n0 and 0xFF) + 2 * (n1 and 0xFF) + (n2 and 0xFF) +
                        2 * (n3 and 0xFF) + 4 * cb + 2 * (n5 and 0xFF) +
                        (n6 and 0xFF) + 2 * (n7 and 0xFF) + (n8 and 0xFF)
                    ) / 16f

                val sharpGain = 2.0f * weight
                val darken = (drop * 0.62f * weight).coerceIn(0f, 68f)

                val nr = (cr - darken + ((cr - br) * sharpGain).coerceIn(-38f, 38f)).roundToInt().coerceIn(0, 255)
                val ng = (cg - darken + ((cg - bg) * sharpGain).coerceIn(-38f, 38f)).roundToInt().coerceIn(0, 255)
                val nb = (cb - darken + ((cb - bb) * sharpGain).coerceIn(-38f, 38f)).roundToInt().coerceIn(0, 255)
                out[idx] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        return out
    }

    private fun maxFilter5x5(src: FloatArray, w: Int, h: Int): FloatArray {
        val tmp = FloatArray(src.size)
        val out = FloatArray(src.size)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var m = src[row + x]
                val x0 = max(0, x - 2)
                val x1 = min(w - 1, x + 2)
                for (ix in x0..x1) {
                    val v = src[row + ix]
                    if (v > m) m = v
                }
                tmp[row + x] = m
            }
        }
        for (y in 0 until h) {
            val y0 = max(0, y - 2)
            val y1 = min(h - 1, y + 2)
            val row = y * w
            for (x in 0 until w) {
                var m = tmp[row + x]
                for (iy in y0..y1) {
                    val v = tmp[iy * w + x]
                    if (v > m) m = v
                }
                out[row + x] = m
            }
        }
        return out
    }

    private fun dilate3x3(src: FloatArray, w: Int, h: Int): FloatArray {
        val out = src.copyOf()
        for (y in 0 until h) {
            val y0 = max(0, y - 1)
            val y1 = min(h - 1, y + 1)
            val row = y * w
            for (x in 0 until w) {
                val x0 = max(0, x - 1)
                val x1 = min(w - 1, x + 1)
                var maxV = src[row + x]
                for (iy in y0..y1) {
                    val iRow = iy * w
                    for (ix in x0..x1) {
                        val v = src[iRow + ix]
                        if (v > maxV) maxV = v
                    }
                }
                out[row + x] = maxV
            }
        }
        return out
    }

    private fun erode3x3(src: FloatArray, w: Int, h: Int): FloatArray {
        val out = src.copyOf()
        for (y in 0 until h) {
            val y0 = max(0, y - 1)
            val y1 = min(h - 1, y + 1)
            val row = y * w
            for (x in 0 until w) {
                val x0 = max(0, x - 1)
                val x1 = min(w - 1, x + 1)
                var minV = src[row + x]
                for (iy in y0..y1) {
                    val iRow = iy * w
                    for (ix in x0..x1) {
                        val v = src[iRow + ix]
                        if (v < minV) minV = v
                    }
                }
                out[row + x] = minV
            }
        }
        return out
    }

    private fun boxBlurSeparable(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        val tmp = FloatArray(src.size)
        val out = FloatArray(src.size)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var sum = 0f
                var cnt = 0
                val x0 = max(0, x - radius)
                val x1 = min(w - 1, x + radius)
                for (ix in x0..x1) {
                    sum += src[row + ix]
                    cnt++
                }
                tmp[row + x] = sum / cnt
            }
        }
        for (y in 0 until h) {
            val row = y * w
            val y0 = max(0, y - radius)
            val y1 = min(h - 1, y + radius)
            for (x in 0 until w) {
                var sum = 0f
                var cnt = 0
                for (iy in y0..y1) {
                    sum += tmp[iy * w + x]
                    cnt++
                }
                out[row + x] = sum / cnt
            }
        }
        return out
    }

    private fun bilinear(
        data: FloatArray,
        row0: Int,
        row1: Int,
        x0: Int,
        x1: Int,
        tx: Float,
        ty: Float
    ): Float {
        val top = data[row0 + x0] + (data[row0 + x1] - data[row0 + x0]) * tx
        val bot = data[row1 + x0] + (data[row1 + x1] - data[row1 + x0]) * tx
        return top + (bot - top) * ty
    }

    private fun percentile(values: FloatArray, q: Float): Float {
        if (values.isEmpty()) return 128f
        val sorted = values.copyOf()
        sorted.sort()
        val idx = ((sorted.size - 1) * q.coerceIn(0f, 1f)).roundToInt()
        return sorted[idx]
    }
}
