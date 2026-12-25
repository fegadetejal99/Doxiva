package com.doxiva.core.data.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfPageImporterTest {

    @Test
    fun `computeBoundedDimensions keeps output bounded and positive`() {
        val (w1, h1) = computeBoundedDimensions(612, 792, maxDimPx = 2048)
        assertTrue(w1 in 1..2048)
        assertTrue(h1 in 1..2048)
        assertEquals(1980, h1)

        val (w2, h2) = computeBoundedDimensions(4000, 6000, maxDimPx = 2048)
        assertTrue(w2 <= 2048)
        assertTrue(h2 <= 2048)

        val (w3, h3) = computeBoundedDimensions(0, 0, maxDimPx = 1024)
        assertTrue(w3 >= 1)
        assertTrue(h3 >= 1)
    }
}
