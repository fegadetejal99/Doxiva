package com.doxiva.core.data.processing

import com.doxiva.core.model.DocumentQuad
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class DocumentQuadDetectorTest {

    private fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private fun makeCanvas(w: Int, h: Int, color: Int): IntArray = IntArray(w * h) { color }

    private fun fillRect(
        pixels: IntArray,
        w: Int,
        h: Int,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        color: Int
    ) {
        val lx = (x0 * w).toInt().coerceIn(0, w - 1)
        val rx = (x1 * w).toInt().coerceIn(0, w - 1)
        val ty = (y0 * h).toInt().coerceIn(0, h - 1)
        val by = (y1 * h).toInt().coerceIn(0, h - 1)
        for (y in ty..by) {
            val row = y * w
            for (x in lx..rx) pixels[row + x] = color
        }
    }

    private fun fillQuad(
        pixels: IntArray,
        w: Int,
        h: Int,
        tl: Pair<Float, Float>,
        tr: Pair<Float, Float>,
        br: Pair<Float, Float>,
        bl: Pair<Float, Float>,
        color: Int
    ) {
        val pts = listOf(
            Pair(tl.first * w, tl.second * h),
            Pair(tr.first * w, tr.second * h),
            Pair(br.first * w, br.second * h),
            Pair(bl.first * w, bl.second * h)
        )
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (pointInConvexQuad(x.toFloat(), y.toFloat(), pts)) {
                    pixels[y * w + x] = color
                }
            }
        }
    }

    private fun pointInConvexQuad(px: Float, py: Float, q: List<Pair<Float, Float>>): Boolean {
        for (i in 0 until 4) {
            val a = q[i]
            val b = q[(i + 1) % 4]
            val cross = (b.first - a.first) * (py - a.second) - (b.second - a.second) * (px - a.first)
            if (cross < 0f) return false
        }
        return true
    }

    private fun assertNear(expected: Float, actual: Float, tol: Float, label: String) {
        assertTrue(
            "$label expected=$expected actual=$actual diff=${abs(expected - actual)} tol=$tol",
            abs(expected - actual) <= tol
        )
    }

    @Test
    fun detectsWhiteDocumentWithTextOnDarkDesk() {
        val w = 240
        val h = 320
        val pixels = makeCanvas(w, h, rgb(55, 42, 34)) // dark brown desk
        fillRect(pixels, w, h, 0.16f, 0.14f, 0.84f, 0.86f, rgb(245, 245, 242))
        // Add dark horizontal text bars inside the page
        var ty = 0.22f
        while (ty < 0.78f) {
            fillRect(pixels, w, h, 0.24f, ty, 0.74f, ty + 0.012f, rgb(35, 35, 38))
            ty += 0.045f
        }

        val quad = DocumentQuadDetector.detectFromArgb(pixels, w, h)
        assertFalse("Should not fall back to full frame", quad.isFullFrame())
        assertNear(0.16f, quad.topLeft.x, 0.05f, "TL.x")
        assertNear(0.14f, quad.topLeft.y, 0.05f, "TL.y")
        assertNear(0.84f, quad.bottomRight.x, 0.05f, "BR.x")
        assertNear(0.86f, quad.bottomRight.y, 0.05f, "BR.y")
    }

    @Test
    fun detectsSmallCenteredIdCardWithoutOverSelectingFrame() {
        val w = 240
        val h = 320
        val pixels = makeCanvas(w, h, rgb(110, 82, 58)) // wooden table
        // ID card occupies ~25% of the frame area (well inside the old 1/3 search blind spot!)
        fillRect(pixels, w, h, 0.22f, 0.34f, 0.78f, 0.64f, rgb(238, 242, 248))
        fillRect(pixels, w, h, 0.26f, 0.40f, 0.40f, 0.54f, rgb(90, 120, 160)) // photo box

        val quad = DocumentQuadDetector.detectFromArgb(pixels, w, h)
        assertFalse("Should detect small ID card", quad.isFullFrame())
        assertNear(0.22f, quad.topLeft.x, 0.05f, "TL.x")
        assertNear(0.34f, quad.topLeft.y, 0.05f, "TL.y")
        assertNear(0.78f, quad.bottomRight.x, 0.05f, "BR.x")
        assertNear(0.64f, quad.bottomRight.y, 0.05f, "BR.y")
    }

    @Test
    fun detectsPerspectiveTiltedQuad() {
        val w = 240
        val h = 320
        val pixels = makeCanvas(w, h, rgb(42, 48, 56))
        val tl = 0.22f to 0.16f
        val tr = 0.78f to 0.22f
        val br = 0.86f to 0.84f
        val bl = 0.14f to 0.78f
        fillQuad(pixels, w, h, tl, tr, br, bl, rgb(246, 246, 244))

        val quad = DocumentQuadDetector.detectFromArgb(pixels, w, h)
        assertFalse("Should detect tilted document", quad.isFullFrame())
        assertNear(tl.first, quad.topLeft.x, 0.06f, "TL.x")
        assertNear(tl.second, quad.topLeft.y, 0.06f, "TL.y")
        assertNear(tr.first, quad.topRight.x, 0.06f, "TR.x")
        assertNear(tr.second, quad.topRight.y, 0.06f, "TR.y")
        assertNear(br.first, quad.bottomRight.x, 0.06f, "BR.x")
        assertNear(br.second, quad.bottomRight.y, 0.06f, "BR.y")
        assertNear(bl.first, quad.bottomLeft.x, 0.06f, "BL.x")
        assertNear(bl.second, quad.bottomLeft.y, 0.06f, "BL.y")
    }

    @Test
    fun ignoresBorderClutterAndStillDetectsDocument() {
        val w = 240
        val h = 320
        val pixels = makeCanvas(w, h, rgb(65, 58, 50))
        // Add a bright thin stripe near the outer frame border (clutter / desk edge)
        fillRect(pixels, w, h, 0.01f, 0.02f, 0.99f, 0.04f, rgb(210, 200, 185))
        // Actual centered document
        fillRect(pixels, w, h, 0.18f, 0.20f, 0.82f, 0.80f, rgb(248, 248, 246))

        val quad = DocumentQuadDetector.detectFromArgb(pixels, w, h)
        assertFalse("Should detect actual document", quad.isFullFrame())
        assertNear(0.18f, quad.topLeft.x, 0.05f, "TL.x")
        assertNear(0.20f, quad.topLeft.y, 0.05f, "TL.y")
        assertNear(0.82f, quad.bottomRight.x, 0.05f, "BR.x")
        assertNear(0.80f, quad.bottomRight.y, 0.05f, "BR.y")
    }

    @Test
    fun detectsDarkColoredCardOnLightSurface() {
        val w = 240
        val h = 320
        val pixels = makeCanvas(w, h, rgb(235, 232, 226)) // light desk
        fillRect(pixels, w, h, 0.20f, 0.30f, 0.80f, 0.70f, rgb(32, 68, 128)) // dark blue card

        val quad = DocumentQuadDetector.detectFromArgb(pixels, w, h)
        assertFalse("Should detect dark card on light surface", quad.isFullFrame())
        assertNear(0.20f, quad.topLeft.x, 0.05f, "TL.x")
        assertNear(0.30f, quad.topLeft.y, 0.05f, "TL.y")
        assertNear(0.80f, quad.bottomRight.x, 0.05f, "BR.x")
        assertNear(0.70f, quad.bottomRight.y, 0.05f, "BR.y")
    }

    @Test
    fun detectsCoolIdCardHeldInHandOverClutteredBackground() {
        // Mirrors real-world hand-held PAN card photo:
        // dark shirt/chair in top corners, bright floor at bottom, warm skin palm/fingers,
        // cool blue/white vertical card in center (~9% area).
        val w = 240
        val h = 240
        val pixels = makeCanvas(w, h, rgb(210, 212, 200)) // bright floor
        fillRect(pixels, w, h, 0.0f, 0.0f, 0.36f, 0.48f, rgb(22, 22, 26)) // dark cloth top-left
        fillRect(pixels, w, h, 0.56f, 0.0f, 1.0f, 0.42f, rgb(34, 36, 40)) // dark chair top-right
        // Warm skin-tone palm + fingers behind the card
        fillQuad(
            pixels, w, h,
            tl = 0.25f to 0.08f,
            tr = 0.85f to 0.40f,
            br = 0.96f to 0.96f,
            bl = 0.36f to 0.94f,
            color = rgb(198, 152, 132)
        )
        // Vertical light blue/cyan ID card resting on the palm
        fillRect(pixels, w, h, 0.42f, 0.22f, 0.65f, 0.78f, rgb(168, 202, 226))
        fillRect(pixels, w, h, 0.46f, 0.26f, 0.61f, 0.36f, rgb(118, 146, 178)) // photo/header

        val quad = DocumentQuadDetector.detectFromArgb(pixels, w, h)
        assertFalse("Should lock onto ID card, not hand/floor", quad.isFullFrame())
        assertNear(0.42f, quad.topLeft.x, 0.05f, "TL.x")
        assertNear(0.22f, quad.topLeft.y, 0.05f, "TL.y")
        assertNear(0.65f, quad.bottomRight.x, 0.05f, "BR.x")
        assertNear(0.78f, quad.bottomRight.y, 0.05f, "BR.y")
    }

    @Test
    fun detectsAadhaarCardHeldInHand() {
        // White PVC Aadhaar card with tricolor header, photo, and QR code held over warm palm
        val w = 240
        val h = 320
        val pixels = makeCanvas(w, h, rgb(36, 38, 44)) // dark background
        fillRect(pixels, w, h, 0.0f, 0.65f, 1.0f, 1.0f, rgb(212, 208, 198)) // light floor bottom
        fillQuad(
            pixels, w, h,
            tl = 0.20f to 0.14f,
            tr = 0.86f to 0.34f,
            br = 0.94f to 0.92f,
            bl = 0.28f to 0.92f,
            color = rgb(196, 148, 126) // skin
        )
        // Horizontal white Aadhaar card
        fillRect(pixels, w, h, 0.20f, 0.34f, 0.80f, 0.66f, rgb(246, 246, 244))
        fillRect(pixels, w, h, 0.20f, 0.34f, 0.80f, 0.38f, rgb(230, 128, 52)) // saffron band
        fillRect(pixels, w, h, 0.20f, 0.38f, 0.80f, 0.41f, rgb(52, 148, 72)) // green band
        fillRect(pixels, w, h, 0.24f, 0.44f, 0.37f, 0.57f, rgb(88, 92, 108)) // photo
        fillRect(pixels, w, h, 0.65f, 0.45f, 0.76f, 0.58f, rgb(38, 38, 42)) // QR box
        fillRect(pixels, w, h, 0.24f, 0.60f, 0.74f, 0.63f, rgb(186, 48, 48)) // red footer line

        val quad = DocumentQuadDetector.detectFromArgb(pixels, w, h)
        assertFalse("Should detect Aadhaar card", quad.isFullFrame())
        assertNear(0.20f, quad.topLeft.x, 0.06f, "TL.x")
        assertNear(0.34f, quad.topLeft.y, 0.06f, "TL.y")
        assertNear(0.80f, quad.bottomRight.x, 0.06f, "BR.x")
        assertNear(0.66f, quad.bottomRight.y, 0.06f, "BR.y")
    }

    @Test
    fun keepsWarmHeaderOnHandHeldCard() {
        val w = 360
        val h = 480
        val pixels = makeCanvas(w, h, rgb(154, 105, 92))
        fillRect(pixels, w, h, .21f, .32f, .80f, .60f, rgb(174, 131, 111))
        fillRect(pixels, w, h, .21f, .38f, .80f, .60f, rgb(176, 202, 193))
        fillRect(pixels, w, h, .34f, .35f, .60f, .36f, rgb(31, 82, 60))
        fillRect(pixels, w, h, .57f, .39f, .77f, .52f, rgb(43, 45, 42))

        val quad = DocumentQuadDetector.detectFromArgb(pixels, w, h)
        assertNear(.32f, quad.topLeft.y, .012f, "TL.y")
        assertNear(.32f, quad.topRight.y, .012f, "TR.y")
        assertNear(.60f, quad.bottomRight.y, .012f, "BR.y")
        assertNear(.21f, quad.topLeft.x, .012f, "TL.x")
        assertNear(.80f, quad.bottomRight.x, .012f, "BR.x")
    }

    @Test
    fun keepsFullColoredCardBandAgainstSimilarBeigeBackground() {
        val w = 320
        val h = 240
        val pixels = makeCanvas(w, h, rgb(174, 158, 137))
        // Card face is only subtly different from the tabletop. Its blue edge and
        // colored header/footer identify the complete physical card boundary.
        fillRect(pixels, w, h, 0.18f, 0.30f, 0.82f, 0.70f, rgb(181, 166, 148))
        fillRect(pixels, w, h, 0.18f, 0.30f, 0.82f, 0.33f, rgb(54, 117, 166))
        fillRect(pixels, w, h, 0.18f, 0.67f, 0.82f, 0.70f, rgb(56, 122, 170))
        fillRect(pixels, w, h, 0.30f, 0.41f, 0.60f, 0.44f, rgb(42, 44, 46))
        fillRect(pixels, w, h, 0.60f, 0.40f, 0.77f, 0.60f, rgb(35, 39, 40))

        val quad = DocumentQuadDetector.detectFromArgb(pixels, w, h)
        assertFalse("Should detect the card", quad.isFullFrame())
        assertNear(0.18f, quad.topLeft.x, 0.055f, "TL.x")
        assertNear(0.30f, quad.topLeft.y, 0.055f, "TL.y")
        assertNear(0.82f, quad.bottomRight.x, 0.055f, "BR.x")
        assertNear(0.70f, quad.bottomRight.y, 0.055f, "BR.y")
    }

    @Test
    fun detectsAadhaarCardOnLightWoodTable() {
        // Low-luma-contrast case: white card on light beige wooden desk
        val w = 240
        val h = 320
        val pixels = makeCanvas(w, h, rgb(206, 186, 158)) // light beige wood
        // subtle wood grain lines
        var gy = 0
        while (gy < h) {
            fillRect(pixels, w, h, 0f, gy.toFloat() / h, 1f, (gy + 2).toFloat() / h, rgb(194, 174, 146))
            gy += 14
        }
        fillRect(pixels, w, h, 0.18f, 0.35f, 0.82f, 0.65f, rgb(248, 249, 250))
        fillRect(pixels, w, h, 0.22f, 0.42f, 0.36f, 0.56f, rgb(70, 96, 128)) // photo
        fillRect(pixels, w, h, 0.40f, 0.44f, 0.74f, 0.46f, rgb(42, 42, 48)) // text
        fillRect(pixels, w, h, 0.40f, 0.50f, 0.70f, 0.52f, rgb(42, 42, 48)) // text

        val quad = DocumentQuadDetector.detectFromArgb(pixels, w, h)
        assertFalse("Should detect Aadhaar on light wood", quad.isFullFrame())
        assertNear(0.18f, quad.topLeft.x, 0.06f, "TL.x")
        assertNear(0.35f, quad.topLeft.y, 0.06f, "TL.y")
        assertNear(0.82f, quad.bottomRight.x, 0.06f, "BR.x")
        assertNear(0.65f, quad.bottomRight.y, 0.06f, "BR.y")
    }

    @Test
    fun detectsDrivingLicenceOnDarkDesk() {
        // Smart card Driving Licence (soft mint/cream with blue/red header and chip)
        val w = 240
        val h = 320
        val pixels = makeCanvas(w, h, rgb(44, 46, 52))
        fillRect(pixels, w, h, 0.16f, 0.34f, 0.84f, 0.66f, rgb(224, 238, 222))
        fillRect(pixels, w, h, 0.16f, 0.34f, 0.84f, 0.40f, rgb(52, 92, 168)) // header
        fillRect(pixels, w, h, 0.21f, 0.44f, 0.31f, 0.52f, rgb(212, 178, 86)) // gold chip
        fillRect(pixels, w, h, 0.66f, 0.43f, 0.79f, 0.59f, rgb(104, 108, 122)) // photo

        val quad = DocumentQuadDetector.detectFromArgb(pixels, w, h)
        assertFalse("Should detect Driving Licence", quad.isFullFrame())
        assertNear(0.16f, quad.topLeft.x, 0.06f, "TL.x")
        assertNear(0.34f, quad.topLeft.y, 0.06f, "TL.y")
        assertNear(0.84f, quad.bottomRight.x, 0.06f, "BR.x")
        assertNear(0.66f, quad.bottomRight.y, 0.06f, "BR.y")
    }

    @Test
    fun detectsDrivingLicenceHeldInHand() {
        val w = 240
        val h = 320
        val pixels = makeCanvas(w, h, rgb(32, 34, 38))
        fillQuad(
            pixels, w, h,
            tl = 0.22f to 0.15f,
            tr = 0.88f to 0.32f,
            br = 0.92f to 0.92f,
            bl = 0.24f to 0.90f,
            color = rgb(192, 144, 122)
        )
        fillRect(pixels, w, h, 0.20f, 0.36f, 0.80f, 0.66f, rgb(218, 236, 214)) // mint/cream DL
        fillRect(pixels, w, h, 0.20f, 0.36f, 0.80f, 0.41f, rgb(48, 86, 158)) // header
        fillRect(pixels, w, h, 0.25f, 0.46f, 0.36f, 0.54f, rgb(214, 180, 82)) // chip
        fillRect(pixels, w, h, 0.64f, 0.45f, 0.76f, 0.60f, rgb(92, 98, 114)) // photo

        val quad = DocumentQuadDetector.detectFromArgb(pixels, w, h)
        assertFalse("Should detect Driving Licence in hand", quad.isFullFrame())
        assertNear(0.20f, quad.topLeft.x, 0.06f, "TL.x")
        assertNear(0.36f, quad.topLeft.y, 0.06f, "TL.y")
        assertNear(0.80f, quad.bottomRight.x, 0.06f, "BR.x")
        assertNear(0.66f, quad.bottomRight.y, 0.06f, "BR.y")
    }

    @Test
    fun detectsNarrowThermalReceiptOnCounter() {
        val w = 240
        val h = 320
        val pixels = makeCanvas(w, h, rgb(76, 62, 48)) // shop counter
        fillRect(pixels, w, h, 0.33f, 0.10f, 0.67f, 0.90f, rgb(244, 243, 240))
        var ty = 0.16f
        while (ty < 0.84f) {
            fillRect(pixels, w, h, 0.37f, ty, 0.63f, ty + 0.01f, rgb(48, 48, 52))
            ty += 0.038f
        }

        val quad = DocumentQuadDetector.detectFromArgb(pixels, w, h)
        assertFalse("Should detect thermal receipt", quad.isFullFrame())
        assertNear(0.33f, quad.topLeft.x, 0.05f, "TL.x")
        assertNear(0.10f, quad.topLeft.y, 0.05f, "TL.y")
        assertNear(0.67f, quad.bottomRight.x, 0.05f, "BR.x")
        assertNear(0.90f, quad.bottomRight.y, 0.05f, "BR.y")
    }

    @Test
    fun detectsInvoiceWithDarkHeaderAndShadowGradient() {
        val w = 240
        val h = 320
        // Uneven lighting gradient across desk and paper
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val shade = ((y.toFloat() / h) * 35).toInt()
            for (x in 0 until w) {
                val xShade = ((x.toFloat() / w) * 30).toInt()
                pixels[y * w + x] = rgb(58 + shade, 48 + shade, 42 + xShade)
            }
        }
        // Paper with gentle diagonal lighting gradient
        val lx = (0.14f * w).toInt()
        val rx = (0.86f * w).toInt()
        val ty = (0.12f * h).toInt()
        val by = (0.88f * h).toInt()
        for (y in ty..by) {
            val shade = ((y - ty).toFloat() / (by - ty) * 28).toInt()
            for (x in lx..rx) {
                pixels[y * w + x] = rgb(246 - shade, 246 - shade, 242 - shade)
            }
        }
        // Dark logo header bar at top of invoice
        fillRect(pixels, w, h, 0.14f, 0.12f, 0.86f, 0.20f, rgb(32, 62, 118))
        // Dense table rows
        var rowY = 0.26f
        while (rowY < 0.80f) {
            fillRect(pixels, w, h, 0.19f, rowY, 0.81f, rowY + 0.012f, rgb(55, 58, 62))
            rowY += 0.05f
        }

        val quad = DocumentQuadDetector.detectFromArgb(pixels, w, h)
        assertFalse("Should detect invoice with dark header and shadow", quad.isFullFrame())
        assertNear(0.14f, quad.topLeft.x, 0.06f, "TL.x")
        assertNear(0.12f, quad.topLeft.y, 0.06f, "TL.y")
        assertNear(0.86f, quad.bottomRight.x, 0.06f, "BR.x")
        assertNear(0.88f, quad.bottomRight.y, 0.06f, "BR.y")
    }

    @Test
    fun detectsOffCenterTiltedDocument() {
        val w = 240
        val h = 320
        val pixels = makeCanvas(w, h, rgb(50, 56, 66))
        val tl = 0.10f to 0.18f
        val tr = 0.68f to 0.24f
        val br = 0.72f to 0.82f
        val bl = 0.08f to 0.76f
        fillQuad(pixels, w, h, tl, tr, br, bl, rgb(244, 244, 242))

        val quad = DocumentQuadDetector.detectFromArgb(pixels, w, h)
        assertFalse("Should detect off-center tilted document", quad.isFullFrame())
        assertNear(tl.first, quad.topLeft.x, 0.06f, "TL.x")
        assertNear(tl.second, quad.topLeft.y, 0.06f, "TL.y")
        assertNear(br.first, quad.bottomRight.x, 0.06f, "BR.x")
        assertNear(br.second, quad.bottomRight.y, 0.06f, "BR.y")
    }

    @Test
    fun detectsPassportCoverOnLightSurface() {
        val w = 240
        val h = 320
        val pixels = makeCanvas(w, h, rgb(232, 228, 220))
        fillRect(pixels, w, h, 0.20f, 0.18f, 0.80f, 0.82f, rgb(22, 38, 86)) // navy passport
        fillRect(pixels, w, h, 0.38f, 0.36f, 0.62f, 0.56f, rgb(206, 178, 92)) // gold emblem

        val quad = DocumentQuadDetector.detectFromArgb(pixels, w, h)
        assertFalse("Should detect navy passport cover", quad.isFullFrame())
        assertNear(0.20f, quad.topLeft.x, 0.06f, "TL.x")
        assertNear(0.18f, quad.topLeft.y, 0.06f, "TL.y")
        assertNear(0.80f, quad.bottomRight.x, 0.06f, "BR.x")
        assertNear(0.82f, quad.bottomRight.y, 0.06f, "BR.y")
    }

    @Test
    fun uniformImageFallsBackToFullFrame() {
        val w = 200
        val h = 200
        val pixels = makeCanvas(w, h, rgb(120, 120, 120))
        val quad = DocumentQuadDetector.detectFromArgb(pixels, w, h)
        assertEquals(DocumentQuad.DEFAULT_FULL_FRAME, quad)
    }
}
