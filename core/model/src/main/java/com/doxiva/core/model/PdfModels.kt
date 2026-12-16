package com.doxiva.core.model

/**
 * Standard PDF page sizes. [FIT_IMAGE] sizes each page to match its image dimensions.
 */
enum class PdfPageSize(val widthPt: Float?, val heightPt: Float?) {
    A4(595.28f, 841.89f),
    LETTER(612f, 792f),
    LEGAL(612f, 1008f),
    FIT_IMAGE(null, null)
}

/**
 * Compression & quality presets for PDF generation and compression.
 */
enum class PdfQualityPreset(val jpegQuality: Int, val scaleFactor: Float) {
    HIGH(jpegQuality = 92, scaleFactor = 1.0f),
    MEDIUM(jpegQuality = 78, scaleFactor = 0.85f),
    COMPACT(jpegQuality = 58, scaleFactor = 0.65f)
}

/**
 * Options for creating a PDF from document pages.
 */
data class PdfCreationOptions(
    val pageSize: PdfPageSize = PdfPageSize.A4,
    val quality: PdfQualityPreset = PdfQualityPreset.HIGH,
    val password: String? = null
)

enum class PdfAnnotationType {
    TEXT,
    HIGHLIGHT,
    UNDERLINE
}

/**
 * Annotation placed at normalized coordinates on a 0-indexed PDF page.
 */
data class PdfAnnotationSpec(
    val pageIndex: Int,
    val text: String = "",
    val type: PdfAnnotationType = PdfAnnotationType.TEXT,
    val normalizedX: Float = 0.08f,
    val normalizedY: Float = 0.90f,
    val normalizedWidth: Float = 0.45f,
    val normalizedHeight: Float = 0.03f
)

/**
 * Drawn signature image overlay placed at normalized coordinates on a 0-indexed PDF page.
 */
data class PdfSignatureSpec(
    val pageIndex: Int,
    val signaturePngBytes: ByteArray,
    val normalizedX: Float = 0.60f,
    val normalizedY: Float = 0.12f,
    val normalizedWidth: Float = 0.28f,
    val normalizedHeight: Float = 0.12f
)

/**
 * Inclusive 1-based page range for splitting a PDF.
 */
data class PdfSplitRange(
    val startPage: Int,
    val endPage: Int
)
