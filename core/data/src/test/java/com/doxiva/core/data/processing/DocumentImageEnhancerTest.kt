package com.doxiva.core.data.processing

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class DocumentImageEnhancerTest {

    private fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r.coerceIn(0, 255)) shl 16) or ((g.coerceIn(0, 255)) shl 8) or b.coerceIn(0, 255)

    private fun luma(c: Int): Float =
        ((c shr 16) and 0xFF) * 0.299f + ((c shr 8) and 0xFF) * 0.587f + (c and 0xFF) * 0.114f

    private fun rCh(c: Int): Int = (c shr 16) and 0xFF
    private fun gCh(c: Int): Int = (c shr 8) and 0xFF
    private fun bCh(c: Int): Int = c and 0xFF

    private fun fillRect(
        pixels: IntArray,
        w: Int,
        h: Int,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        color: Int
    ) {
        for (y in y0.coerceIn(0, h - 1)..y1.coerceIn(0, h - 1)) {
            val row = y * w
            for (x in x0.coerceIn(0, w - 1)..x1.coerceIn(0, w - 1)) {
                pixels[row + x] = color
            }
        }
    }

    private fun regionMeanLuma(pixels: IntArray, w: Int, x0: Int, y0: Int, x1: Int, y1: Int): Float {
        var sum = 0f
        var cnt = 0
        for (y in y0..y1) {
            val row = y * w
            for (x in x0..x1) {
                sum += luma(pixels[row + x])
                cnt++
            }
        }
        return sum / max(1, cnt)
    }

    private fun edgeSharpnessEnergy(pixels: IntArray, w: Int, h: Int): Double {
        var sum = 0.0
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val c = luma(pixels[row + x])
                val lap = 4f * c - luma(pixels[row + x - 1]) - luma(pixels[row + x + 1]) -
                    luma(pixels[row - w + x]) - luma(pixels[row + w + x])
                sum += (lap * lap).toDouble()
            }
        }
        return sum / max(1, (w - 2) * (h - 2))
    }

    private fun enhanceAutoPlain(pixels: IntArray, w: Int, h: Int): IntArray {
        val flattened = DocumentImageEnhancer.removeShadowsAndFlatten(
            pixels = pixels,
            w = w,
            h = h,
            shadowLift = 0.85f,
            whitening = 0.88f,
            removeColorCast = true,
            plainWhiteMode = true
        )
        return DocumentImageEnhancer.applyEdgeAwareUnsharpMask(flattened, w, h, amount = 0.62f)
    }

    private fun applyDiagonalShadow(w: Int, h: Int, baseR: Int, baseG: Int, baseB: Int, strength: Float): IntArray {
        val out = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val t = ((x.toFloat() / w) + (y.toFloat() / h)) * 0.5f // 0=bright top-left, 1=shadow bottom-right
                val gain = 1f - t * strength
                out[y * w + x] = rgb((baseR * gain).toInt(), (baseG * gain).toInt(), (baseB * gain).toInt())
            }
        }
        return out
    }

    @Test
    fun doc01_invoiceWithHeavyDiagonalShadowTurnsPlainWhiteAndFlat() {
        val w = 240; val h = 320
        val img = applyDiagonalShadow(w, h, 244, 242, 236, strength = 0.48f)
        fillRect(img, w, h, 30, 80, 200, 84, rgb(42, 42, 45))
        fillRect(img, w, h, 30, 120, 190, 124, rgb(42, 42, 45))
        val out = enhanceAutoPlain(img, w, h)
        val litBg = regionMeanLuma(out, w, 10, 10, 50, 40)
        val shadowBg = regionMeanLuma(out, w, 180, 260, 230, 300)
        assertTrue("Lit bg should be crisp plain white: $litBg", litBg >= 245f)
        assertTrue("Shadow bg should be crisp plain white: $shadowBg", shadowBg >= 240f)
        assertTrue("Shadow gradient should flatten (<12): diff=${abs(litBg - shadowBg)}", abs(litBg - shadowBg) < 12f)
    }

    @Test
    fun doc02_aadhaarCardRemovesShadowAndPreservesTricolorAndDarkText() {
        val w = 240; val h = 160
        val img = applyDiagonalShadow(w, h, 240, 240, 238, strength = 0.35f)
        fillRect(img, w, h, 0, 0, 239, 14, rgb(230, 124, 42)) // saffron
        fillRect(img, w, h, 0, 15, 239, 28, rgb(42, 148, 68)) // green
        fillRect(img, w, h, 40, 80, 180, 84, rgb(38, 38, 42)) // black text
        val out = enhanceAutoPlain(img, w, h)
        val whiteArea = regionMeanLuma(out, w, 150, 110, 220, 145)
        val saffron = out[7 * w + 120]
        val text = out[82 * w + 100]
        assertTrue("Aadhaar white area should be plain white: $whiteArea", whiteArea >= 242f)
        assertTrue("Saffron stripe must stay warm orange: r=${rCh(saffron)} b=${bCh(saffron)}", rCh(saffron) > bCh(saffron) + 80)
        assertTrue("Text must remain dark: ${luma(text)}", luma(text) < 75f)
    }

    @Test
    fun doc03_panCardRemovesWarmYellowCastAndSharpensText() {
        val w = 240; val h = 160
        val img = applyDiagonalShadow(w, h, 224, 214, 182, strength = 0.25f) // warm yellow cast
        fillRect(img, w, h, 35, 70, 175, 73, rgb(40, 40, 44))
        fillRect(img, w, h, 35, 90, 165, 93, rgb(40, 40, 44))
        val sharpBefore = edgeSharpnessEnergy(img, w, h)
        val out = enhanceAutoPlain(img, w, h)
        val sharpAfter = edgeSharpnessEnergy(out, w, h)
        assertTrue("Sharpness should improve dramatically: before=$sharpBefore after=$sharpAfter", sharpAfter > sharpBefore * 1.4)
        assertTrue("Yellow cast removed to clean white", regionMeanLuma(out, w, 180, 110, 225, 145) >= 242f)
    }

    @Test
    fun doc04_drivingLicencePreservesBlueHeaderAndGoldChip() {
        val w = 240; val h = 160
        val img = applyDiagonalShadow(w, h, 228, 234, 226, strength = 0.30f)
        fillRect(img, w, h, 0, 0, 239, 24, rgb(40, 82, 164)) // blue header
        fillRect(img, w, h, 24, 52, 60, 84, rgb(212, 172, 66)) // gold chip
        val out = enhanceAutoPlain(img, w, h)
        val header = out[12 * w + 120]
        val chip = out[68 * w + 42]
        assertTrue("Blue header preserved: b=${bCh(header)} r=${rCh(header)}", bCh(header) > rCh(header) + 60)
        assertTrue("Gold chip preserved: r=${rCh(chip)} b=${bCh(chip)}", rCh(chip) > bCh(chip) + 60)
        assertTrue("DL body flattened white", regionMeanLuma(out, w, 120, 110, 210, 145) >= 240f)
    }

    @Test
    fun doc05_fadedThermalReceiptTurnsCrispWhiteAndDarkInk() {
        val w = 180; val h = 300
        val img = applyDiagonalShadow(w, h, 226, 224, 216, strength = 0.28f)
        fillRect(img, w, h, 30, 80, 150, 83, rgb(105, 105, 108)) // faded thermal ink
        val out = enhanceAutoPlain(img, w, h)
        assertTrue("Receipt paper plain white", regionMeanLuma(out, w, 20, 200, 160, 260) >= 245f)
        assertTrue("Faded thermal ink darker & readable", luma(out[81 * w + 90]) < luma(img[81 * w + 90]))
    }

    @Test
    fun doc06_handwrittenBlueInkOnYellowedPaper() {
        val w = 240; val h = 240
        val img = applyDiagonalShadow(w, h, 232, 220, 178, strength = 0.22f)
        fillRect(img, w, h, 40, 100, 180, 104, rgb(28, 66, 176)) // blue pen
        val out = enhanceAutoPlain(img, w, h)
        val pen = out[102 * w + 100]
        assertTrue("Paper turned white", regionMeanLuma(out, w, 20, 20, 80, 60) >= 242f)
        assertTrue("Blue pen ink preserved: b=${bCh(pen)} r=${rCh(pen)}", bCh(pen) > rCh(pen) + 70)
    }

    @Test
    fun doc07_contractWithRedOfficialStamp() {
        val w = 240; val h = 240
        val img = applyDiagonalShadow(w, h, 238, 236, 230, strength = 0.32f)
        fillRect(img, w, h, 140, 140, 195, 195, rgb(196, 36, 42)) // red stamp
        fillRect(img, w, h, 24, 60, 200, 64, rgb(32, 32, 35)) // black text
        val out = enhanceAutoPlain(img, w, h)
        val stamp = out[168 * w + 168]
        assertTrue("Red stamp stays vividly red: r=${rCh(stamp)} g=${gCh(stamp)}", rCh(stamp) > gCh(stamp) + 90)
        assertTrue("Black text stays dark", luma(out[62 * w + 100]) < 60f)
    }

    @Test
    fun doc08_bookPageWithSpineGutterShadow() {
        val w = 240; val h = 280
        val img = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                // Dark spine shadow along the left edge
                val shadow = if (x < 60) 0.50f + (x / 60f) * 0.50f else 1f
                img[y * w + x] = rgb((236 * shadow).toInt(), (234 * shadow).toInt(), (228 * shadow).toInt())
            }
        }
        val out = enhanceAutoPlain(img, w, h)
        val gutter = regionMeanLuma(out, w, 6, 40, 26, 240)
        val right = regionMeanLuma(out, w, 160, 40, 220, 240)
        assertTrue("Gutter shadow lifted (<15 diff): gutter=$gutter right=$right", abs(right - gutter) < 15f)
    }

    @Test
    fun doc09_businessCardSharpnessBoostOnSmallText() {
        val w = 220; val h = 130
        val img = IntArray(w * h) { rgb(232, 232, 230) }
        var y = 30
        while (y < 100) {
            fillRect(img, w, h, 24, y, 180, y + 2, rgb(70, 72, 76))
            y += 10
        }
        val before = edgeSharpnessEnergy(img, w, h)
        val out = enhanceAutoPlain(img, w, h)
        val after = edgeSharpnessEnergy(out, w, h)
        assertTrue("Business card text sharpened: before=$before after=$after", after > before * 1.35)
    }

    @Test
    fun doc10_dimlyLitWhiteFormBrightenedCleanly() {
        val w = 220; val h = 280
        val img = IntArray(w * h) { rgb(124, 122, 118) }
        fillRect(img, w, h, 30, 80, 190, 84, rgb(42, 42, 44))
        val out = enhanceAutoPlain(img, w, h)
        assertTrue("Dimly lit form becomes bright white", regionMeanLuma(out, w, 20, 20, 100, 60) >= 242f)
        assertTrue("Text stays dark", luma(out[82 * w + 100]) < 80f)
    }

    @Test
    fun doc11_coolFluorescentCastNeutralizedToCleanWhite() {
        val w = 200; val h = 260
        val img = IntArray(w * h) { rgb(206, 218, 236) } // blue fluorescent cast
        val out = enhanceAutoPlain(img, w, h)
        val c = out[100 * w + 100]
        assertTrue("Fluorescent blue cast removed: r=${rCh(c)} b=${bCh(c)}", abs(rCh(c) - bCh(c)) <= 10)
        assertTrue("Paper white >= 245", luma(c) >= 245f)
    }

    @Test
    fun doc12_denseInvoiceWithThickDarkHeaderNoHalo() {
        val w = 240; val h = 280
        val img = applyDiagonalShadow(w, h, 236, 236, 234, strength = 0.25f)
        fillRect(img, w, h, 0, 0, 239, 32, rgb(28, 52, 98)) // thick dark header
        val out = enhanceAutoPlain(img, w, h)
        val header = out[16 * w + 120]
        val belowHeader = regionMeanLuma(out, w, 40, 50, 200, 120)
        assertTrue("Header stays dark navy", luma(header) < 120f)
        assertTrue("Body below header is plain white", belowHeader >= 244f)
    }

    @Test
    fun doc13_formWithTableGridlinesPreserved() {
        val w = 220; val h = 260
        val img = applyDiagonalShadow(w, h, 238, 238, 234, strength = 0.28f)
        fillRect(img, w, h, 20, 60, 200, 62, rgb(120, 122, 126))
        fillRect(img, w, h, 20, 120, 200, 122, rgb(120, 122, 126))
        fillRect(img, w, h, 20, 60, 22, 180, rgb(120, 122, 126))
        val out = enhanceAutoPlain(img, w, h)
        assertTrue("Gridlines remain visible and crisp", luma(out[61 * w + 100]) < 180f)
        assertTrue("Cells are clean plain white", regionMeanLuma(out, w, 50, 75, 180, 105) >= 244f)
    }

    @Test
    fun doc14_darkNavyPassportCoverIsNotBleachedWhite() {
        val w = 200; val h = 260
        val img = IntArray(w * h) { rgb(24, 42, 92) } // navy passport cover
        fillRect(img, w, h, 60, 90, 140, 160, rgb(212, 178, 86)) // gold emblem
        val out = enhanceAutoPlain(img, w, h)
        val cover = out[20 * w + 20]
        assertTrue("Dark passport cover must stay dark navy, not bleached: luma=${luma(cover)}", luma(cover) < 110f)
        assertTrue("Blue dominates red on cover", bCh(cover) > rCh(cover) + 30)
    }

    @Test
    fun doc15_certificateWithGoldSealAndCornerShadow() {
        val w = 240; val h = 180
        val img = applyDiagonalShadow(w, h, 240, 236, 224, strength = 0.36f)
        fillRect(img, w, h, 160, 100, 210, 150, rgb(214, 174, 62)) // gold seal
        fillRect(img, w, h, 30, 65, 190, 68, rgb(36, 36, 40)) // title text
        val out = enhanceAutoPlain(img, w, h)
        val seal = out[125 * w + 185]
        val topWhite = regionMeanLuma(out, w, 20, 15, 100, 45)
        val botWhite = regionMeanLuma(out, w, 20, 140, 120, 170)
        assertTrue("Gold seal preserved: r=${rCh(seal)} b=${bCh(seal)}", rCh(seal) > bCh(seal) + 60)
        assertTrue("Even plain white across certificate: diff=${abs(topWhite - botWhite)}", abs(topWhite - botWhite) < 12f)
    }

    @Test
    fun autoModeRetainsOriginalPanCardBlueColorWhileRemovingShadow() {
        val w = 240; val h = 160
        // Sky-blue PAN card with uneven shadow
        val img = applyDiagonalShadow(w, h, 178, 206, 228, strength = 0.28f)
        fillRect(img, w, h, 35, 70, 175, 74, rgb(32, 34, 38)) // crisp dark text
        val leveled = DocumentImageEnhancer.removeShadowsAndFlatten(
            pixels = img,
            w = w,
            h = h,
            shadowLift = 0.62f,
            whitening = 0.35f,
            removeColorCast = false,
            plainWhiteMode = false
        )
        val out = DocumentImageEnhancer.applyEdgeAwareUnsharpMask(leveled, w, h, amount = 0.58f)
        val litCard = out[20 * w + 20]
        val shadowCard = out[140 * w + 220]
        val text = out[72 * w + 100]
        assertTrue("PAN card must keep blue > red tint (lit): r=${rCh(litCard)} b=${bCh(litCard)}", bCh(litCard) > rCh(litCard) + 25)
        assertTrue("PAN card must keep blue > red tint (shadow): r=${rCh(shadowCard)} b=${bCh(shadowCard)}", bCh(shadowCard) > rCh(shadowCard) + 20)
        assertTrue("Card must not be bleached pure white: luma=${luma(litCard)}", luma(litCard) < 245f)
        assertTrue("Shadow flattened: diff=${abs(luma(litCard) - luma(shadowCard))}", abs(luma(litCard) - luma(shadowCard)) < 25f)
        assertTrue("Text stays crisp dark: luma=${luma(text)}", luma(text) < 75f)
    }

    @Test
    fun restoreLinesEnhancesFaintLineWithoutOverSharpeningSharpLine() {
        val w = 240; val h = 180
        val img = IntArray(w * h) { rgb(246, 246, 244) }
        // Faint soft line at y=50..53 (light gray, low contrast ~50 drop)
        fillRect(img, w, h, 30, 50, 210, 50, rgb(214, 214, 212))
        fillRect(img, w, h, 30, 51, 210, 52, rgb(190, 190, 188))
        fillRect(img, w, h, 30, 53, 210, 53, rgb(214, 214, 212))
        // Already razor-sharp dark line at y=120..122 (very dark ink, ~220 drop)
        fillRect(img, w, h, 30, 120, 210, 122, rgb(22, 22, 24))

        val out = DocumentImageEnhancer.enhanceFaintLinesSelectively(img, w, h)

        val faintBefore = luma(img[51 * w + 120])
        val faintAfter = luma(out[51 * w + 120])
        val sharpBefore = luma(img[121 * w + 120])
        val sharpAfter = luma(out[121 * w + 120])
        val paperBefore = luma(img[15 * w + 120])
        val paperAfter = luma(out[15 * w + 120])

        assertTrue(
            "Faint line should become noticeably darker & crisper: before=$faintBefore after=$faintAfter",
            faintAfter < faintBefore - 20f
        )
        assertTrue(
            "Already-sharp dark line must stay untouched: before=$sharpBefore after=$sharpAfter",
            abs(sharpAfter - sharpBefore) < 2f
        )
        assertTrue(
            "Plain paper must stay untouched: before=$paperBefore after=$paperAfter",
            abs(paperAfter - paperBefore) < 1f
        )
    }
}
