package com.doxiva.core.data.processing

import com.doxiva.core.common.AppResult
import com.doxiva.core.model.DocumentQuad
import com.doxiva.core.model.ImageProcessingSettings

data class ProcessedImageResult(
    val bytes: ByteArray,
    val widthPx: Int,
    val heightPx: Int
)

/**
 * Contract for automatic document boundary detection and non-destructive image enhancement.
 */
interface DocumentImageProcessor {
    suspend fun detectDocumentQuad(imageBytes: ByteArray): AppResult<DocumentQuad>

    suspend fun processImage(
        imageBytes: ByteArray,
        settings: ImageProcessingSettings,
        maxDimensionPx: Int? = null
    ): AppResult<ProcessedImageResult>
}
