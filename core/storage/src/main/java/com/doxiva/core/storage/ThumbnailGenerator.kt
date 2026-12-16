package com.doxiva.core.storage

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Abstraction for generating downsampled thumbnails from image bytes or files.
 */
interface ThumbnailGenerator {
    fun createJpegThumbnail(sourceBytes: ByteArray, maxDimensionPx: Int = 320, quality: Int = 80): AppResult<ByteArray>
}

/**
 * Android [BitmapFactory]-backed thumbnail generator.
 * Keeps original image data untouched while producing lightweight JPEG thumbnails.
 */
class AndroidThumbnailGenerator : ThumbnailGenerator {
    override fun createJpegThumbnail(
        sourceBytes: ByteArray,
        maxDimensionPx: Int,
        quality: Int
    ): AppResult<ByteArray> {
        if (sourceBytes.isEmpty()) {
            return AppResult.Error(AppError.Validation("Cannot generate thumbnail from empty image data"))
        }
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(sourceBytes, 0, sourceBytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return AppResult.Error(AppError.Validation("Invalid image data for thumbnail"))
            }

            var sampleSize = 1
            while (bounds.outWidth / sampleSize > maxDimensionPx * 2 ||
                bounds.outHeight / sampleSize > maxDimensionPx * 2
            ) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val bitmap = BitmapFactory.decodeByteArray(sourceBytes, 0, sourceBytes.size, decodeOpts)
                ?: return AppResult.Error(AppError.Storage("Failed to decode image for thumbnail"))

            try {
                val scale = minOf(
                    maxDimensionPx.toFloat() / bitmap.width.toFloat(),
                    maxDimensionPx.toFloat() / bitmap.height.toFloat(),
                    1f
                )
                val targetW = maxOf(1, (bitmap.width * scale).toInt())
                val targetH = maxOf(1, (bitmap.height * scale).toInt())
                val scaled = if (targetW != bitmap.width || targetH != bitmap.height) {
                    Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
                } else {
                    bitmap
                }
                try {
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    out.toByteArray()
                } finally {
                    if (scaled !== bitmap) {
                        scaled.recycle()
                    }
                }
            } finally {
                bitmap.recycle()
            }
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(AppError.Storage("Thumbnail generation failed", it)) }
        )
    }
}
