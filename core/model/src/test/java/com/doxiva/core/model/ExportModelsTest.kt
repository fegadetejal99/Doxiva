package com.doxiva.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportModelsTest {

    @Test
    fun `sanitizeBaseName strips invalid characters and falls back when blank`() {
        assertEquals("Electricity_Bill_Dec_2026", ExportFileNaming.sanitizeBaseName("Electricity Bill / Dec 2026!"))
        assertEquals("Doxiva_Document", ExportFileNaming.sanitizeBaseName("   ///   "))
    }

    @Test
    fun `isPdfMimeType detects pdf mime type and extension fallback`() {
        assertTrue(ExportFileNaming.isPdfMimeType("application/pdf", null))
        assertTrue(ExportFileNaming.isPdfMimeType("APPLICATION/PDF", "doc.bin"))
        assertTrue(ExportFileNaming.isPdfMimeType(null, "statement.PDF"))
        assertFalse(ExportFileNaming.isPdfMimeType("image/jpeg", "photo.jpg"))
        assertFalse(ExportFileNaming.isPdfMimeType(null, null))
    }

    @Test
    fun `single page export resolves filename and mime type for JPG PNG and PDF`() {
        val jpg = ExportRequest(
            documentId = "d1",
            documentTitle = "Electricity Bill Dec 2026",
            scope = ExportScope.SINGLE_PAGE,
            pageIndex = 0,
            singlePageFormat = SinglePageExportFormat.JPG
        )
        assertEquals("Electricity_Bill_Dec_2026_page_1.jpg", jpg.fileName)
        assertEquals("image/jpeg", jpg.mimeType)

        val png = jpg.copy(pageIndex = 2, singlePageFormat = SinglePageExportFormat.PNG)
        assertEquals("Electricity_Bill_Dec_2026_page_3.png", png.fileName)
        assertEquals("image/png", png.mimeType)

        val pdf = jpg.copy(pageIndex = 1, singlePageFormat = SinglePageExportFormat.PDF)
        assertEquals("Electricity_Bill_Dec_2026_page_2.pdf", pdf.fileName)
        assertEquals("application/pdf", pdf.mimeType)
    }

    @Test
    fun `whole document export resolves normal and compressed pdf presets`() {
        val normal = ExportRequest(
            documentId = "d1",
            documentTitle = "Electricity Bill Dec 2026",
            scope = ExportScope.WHOLE_DOCUMENT,
            pdfPreset = DocumentPdfExportPreset.NORMAL
        )
        assertEquals("Electricity_Bill_Dec_2026.pdf", normal.fileName)
        assertEquals("application/pdf", normal.mimeType)
        assertEquals(PdfQualityPreset.HIGH, normal.pdfPreset.qualityPreset)

        val compressed = normal.copy(pdfPreset = DocumentPdfExportPreset.COMPRESSED)
        assertEquals("Electricity_Bill_Dec_2026_compressed.pdf", compressed.fileName)
        assertEquals("application/pdf", compressed.mimeType)
        assertEquals(PdfQualityPreset.COMPACT, compressed.pdfPreset.qualityPreset)
    }
}
