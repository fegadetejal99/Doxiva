package com.doxiva.core.model

/**
 * Scope for exporting a document from the Export sheet.
 */
enum class ExportScope(val label: String) {
    SINGLE_PAGE("Current Page"),
    WHOLE_DOCUMENT("Whole Document")
}

/**
 * Output formats supported when exporting a single page.
 */
enum class SinglePageExportFormat(
    val extension: String,
    val mimeType: String,
    val label: String
) {
    JPG("jpg", "image/jpeg", "JPG"),
    PNG("png", "image/png", "PNG"),
    PDF("pdf", "application/pdf", "PDF")
}

/**
 * PDF quality/size presets for whole-document export.
 */
enum class DocumentPdfExportPreset(
    val qualityPreset: PdfQualityPreset,
    val suffix: String,
    val label: String
) {
    NORMAL(PdfQualityPreset.HIGH, "", "Normal"),
    COMPRESSED(PdfQualityPreset.COMPACT, "_compressed", "Compressed")
}

/**
 * Resolved export request describing scope, format, quality, and output filename.
 */
data class ExportRequest(
    val documentId: String,
    val documentTitle: String,
    val scope: ExportScope,
    val pageIndex: Int = 0,
    val singlePageFormat: SinglePageExportFormat = SinglePageExportFormat.PDF,
    val pdfPreset: DocumentPdfExportPreset = DocumentPdfExportPreset.NORMAL,
    val compressionPercent: Int = 50,
    val watermarkText: String? = null
) {
    val mimeType: String
        get() = when (scope) {
            ExportScope.SINGLE_PAGE -> singlePageFormat.mimeType
            ExportScope.WHOLE_DOCUMENT -> "application/pdf"
        }

    val fileName: String
        get() = ExportFileNaming.buildFileName(
            documentTitle = documentTitle,
            scope = scope,
            pageIndex = pageIndex,
            singlePageFormat = singlePageFormat,
            pdfPreset = pdfPreset
        )
}

object ExportFileNaming {
    private val INVALID_CHARS = Regex("""[^A-Za-z0-9._-]+""")

    fun sanitizeBaseName(title: String): String {
        val cleaned = title.trim()
            .replace(INVALID_CHARS, "_")
            .trim('_', '.')
        return cleaned.ifEmpty { "Doxiva_Document" }
    }

    fun buildFileName(
        documentTitle: String,
        scope: ExportScope,
        pageIndex: Int = 0,
        singlePageFormat: SinglePageExportFormat = SinglePageExportFormat.PDF,
        pdfPreset: DocumentPdfExportPreset = DocumentPdfExportPreset.NORMAL
    ): String {
        val base = sanitizeBaseName(documentTitle)
        return when (scope) {
            ExportScope.SINGLE_PAGE -> "${base}_page_${pageIndex + 1}.${singlePageFormat.extension}"
            ExportScope.WHOLE_DOCUMENT -> "${base}${pdfPreset.suffix}.pdf"
        }
    }

    fun isPdfMimeType(mimeType: String?, fileName: String? = null): Boolean {
        if (mimeType != null && mimeType.equals("application/pdf", ignoreCase = true)) {
            return true
        }
        return fileName?.lowercase()?.endsWith(".pdf") == true
    }
}
