package com.doxiva.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageProcessingSettingsTest {

    @Test fun smallEdgeCorrectionsAreNotDiscarded() {
        val quad = DocumentQuad.DEFAULT_FULL_FRAME.copy(
            topLeft = NormalizedPoint(0.003f, 0f),
            bottomLeft = NormalizedPoint(0.003f, 1f)
        )
        assertFalse(quad.isFullFrame())
        assertFalse(ImageProcessingSettings.original().copy(cropQuad = quad).isIdentity)
    }

    @Test
    fun `settings with all 11 controls round trip to and from json`() {
        val quad = DocumentQuad(
            topLeft = NormalizedPoint(0.1f, 0.12f),
            topRight = NormalizedPoint(0.92f, 0.08f),
            bottomRight = NormalizedPoint(0.89f, 0.94f),
            bottomLeft = NormalizedPoint(0.11f, 0.91f)
        )
        val settings = ImageProcessingSettings(
            mode = EnhancementMode.CLEAN_DOCUMENT,
            cropQuad = quad,
            rotationDegrees = 90,
            brightness = 0.2f,
            contrast = 1.35f,
            exposure = 0.4f,
            highlights = -0.2f,
            shadows = 0.55f,
            sharpness = 0.45f,
            saturation = 1.25f,
            temperature = -0.15f,
            noiseReduction = 0.35f,
            backgroundWhitening = 0.85f,
            bwThreshold = 0.62f
        )

        val decoded = ImageProcessingSettings.fromJson(settings.toJson())
        assertEquals(EnhancementMode.CLEAN_DOCUMENT, decoded.mode)
        assertEquals(90, decoded.rotationDegrees)
        assertEquals(0.2f, decoded.brightness, 0.001f)
        assertEquals(1.35f, decoded.contrast, 0.001f)
        assertEquals(0.4f, decoded.exposure, 0.001f)
        assertEquals(-0.2f, decoded.highlights, 0.001f)
        assertEquals(0.55f, decoded.shadows, 0.001f)
        assertEquals(0.45f, decoded.sharpness, 0.001f)
        assertEquals(1.25f, decoded.saturation, 0.001f)
        assertEquals(-0.15f, decoded.temperature, 0.001f)
        assertEquals(0.35f, decoded.noiseReduction, 0.001f)
        assertEquals(0.85f, decoded.backgroundWhitening, 0.001f)
        assertEquals(0.62f, decoded.bwThreshold, 0.001f)
        assertFalse(decoded.isIdentity)
    }

    @Test
    fun `all 7 enhancement presets are defined and original is identity`() {
        assertEquals(8, EnhancementMode.entries.size)
        val original = ImageProcessingSettings.original()
        assertTrue(original.isIdentity)
        assertTrue(original.cropQuad.isFullFrame())
    }
}
