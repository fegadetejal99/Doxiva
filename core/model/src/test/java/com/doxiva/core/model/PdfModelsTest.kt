package com.doxiva.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfModelsTest {

    @Test
    fun `pdf page sizes and quality presets have valid dimensions and bounds`() {
        assertEquals(595.28f, PdfPageSize.A4.widthPt!!, 0.01f)
        assertEquals(841.89f, PdfPageSize.A4.heightPt!!, 0.01f)
        assertNull(PdfPageSize.FIT_IMAGE.widthPt)
        assertNull(PdfPageSize.FIT_IMAGE.heightPt)

        assertTrue(PdfQualityPreset.HIGH.jpegQuality > PdfQualityPreset.MEDIUM.jpegQuality)
        assertTrue(PdfQualityPreset.MEDIUM.jpegQuality > PdfQualityPreset.COMPACT.jpegQuality)
    }

    @Test
    fun `pdf split range preserves 1-based inclusive bounds`() {
        val range = PdfSplitRange(startPage = 2, endPage = 5)
        assertEquals(2, range.startPage)
        assertEquals(5, range.endPage)
    }
}
