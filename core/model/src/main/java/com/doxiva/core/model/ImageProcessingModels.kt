package com.doxiva.core.model

/**
 * Eight distinct document & photo enhancement presets.
 */
enum class EnhancementMode(val label: String) {
    ORIGINAL("Original"),
    AUTO_ENHANCE("Auto Enhance"),
    MAGIC_COLOR("Magic Color"),
    RESTORE_LINES("Restore"),
    GRAYSCALE("Grayscale"),
    BLACK_AND_WHITE("Black & White"),
    CLEAN_DOCUMENT("Clean Document"),
    PHOTO_MODE("Photo Mode")
}

/**
 * Resolution-independent normalized coordinate in [0f, 1f].
 */
data class NormalizedPoint(
    val x: Float,
    val y: Float
) {
    fun clamped(): NormalizedPoint = NormalizedPoint(
        x = x.coerceIn(0f, 1f),
        y = y.coerceIn(0f, 1f)
    )
}

/**
 * Four-corner quadrilateral representing detected or user-adjusted document boundaries.
 */
data class DocumentQuad(
    val topLeft: NormalizedPoint,
    val topRight: NormalizedPoint,
    val bottomRight: NormalizedPoint,
    val bottomLeft: NormalizedPoint
) {
    fun isFullFrame(tolerance: Float = 0.000001f): Boolean =
        topLeft.x <= tolerance && topLeft.y <= tolerance &&
            topRight.x >= 1f - tolerance && topRight.y <= tolerance &&
            bottomRight.x >= 1f - tolerance && bottomRight.y >= 1f - tolerance &&
            bottomLeft.x <= tolerance && bottomLeft.y >= 1f - tolerance

    /** Sides retained at the image limits when no page boundary is visible. */
    fun frameEdges(): List<String> = buildList {
        if (maxOf(topLeft.y, topRight.y) <= 0.00001f) add("top")
        if (minOf(topRight.x, bottomRight.x) >= 0.99999f) add("right")
        if (minOf(bottomLeft.y, bottomRight.y) >= 0.99999f) add("bottom")
        if (maxOf(topLeft.x, bottomLeft.x) <= 0.00001f) add("left")
    }

    companion object {
        val DEFAULT_FULL_FRAME = DocumentQuad(
            topLeft = NormalizedPoint(0f, 0f),
            topRight = NormalizedPoint(1f, 0f),
            bottomRight = NormalizedPoint(1f, 1f),
            bottomLeft = NormalizedPoint(0f, 1f)
        )
    }
}

/**
 * Non-destructive image processing configuration stored alongside a [DocumentPage].
 */
data class ImageProcessingSettings(
    val mode: EnhancementMode = EnhancementMode.AUTO_ENHANCE,
    val cropQuad: DocumentQuad = DocumentQuad.DEFAULT_FULL_FRAME,
    val rotationDegrees: Int = 0,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val exposure: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val sharpness: Float = 0f,
    val saturation: Float = 1f,
    val temperature: Float = 0f,
    val noiseReduction: Float = 0f,
    val backgroundWhitening: Float = 0f,
    val bwThreshold: Float = 0.55f
) {
    val isIdentity: Boolean
        get() = mode == EnhancementMode.ORIGINAL &&
            cropQuad.isFullFrame() &&
            (rotationDegrees % 360) == 0 &&
            brightness == 0f &&
            contrast == 1f &&
            exposure == 0f &&
            highlights == 0f &&
            shadows == 0f &&
            sharpness == 0f &&
            saturation == 1f &&
            temperature == 0f &&
            noiseReduction == 0f &&
            backgroundWhitening == 0f

    fun toJson(): String = buildString {
        append("{")
        append("\"mode\":\"${mode.name}\",")
        append("\"rotationDegrees\":$rotationDegrees,")
        append("\"brightness\":$brightness,")
        append("\"contrast\":$contrast,")
        append("\"exposure\":$exposure,")
        append("\"highlights\":$highlights,")
        append("\"shadows\":$shadows,")
        append("\"sharpness\":$sharpness,")
        append("\"saturation\":$saturation,")
        append("\"temperature\":$temperature,")
        append("\"noiseReduction\":$noiseReduction,")
        append("\"backgroundWhitening\":$backgroundWhitening,")
        append("\"bwThreshold\":$bwThreshold,")
        append("\"quad\":[")
        append("${cropQuad.topLeft.x},${cropQuad.topLeft.y},")
        append("${cropQuad.topRight.x},${cropQuad.topRight.y},")
        append("${cropQuad.bottomRight.x},${cropQuad.bottomRight.y},")
        append("${cropQuad.bottomLeft.x},${cropQuad.bottomLeft.y}")
        append("]}")
    }

    companion object {
        fun original(): ImageProcessingSettings = ImageProcessingSettings(
            mode = EnhancementMode.ORIGINAL,
            cropQuad = DocumentQuad.DEFAULT_FULL_FRAME,
            rotationDegrees = 0,
            brightness = 0f,
            contrast = 1f,
            exposure = 0f,
            highlights = 0f,
            shadows = 0f,
            sharpness = 0f,
            saturation = 1f,
            temperature = 0f,
            noiseReduction = 0f,
            backgroundWhitening = 0f,
            bwThreshold = 0.55f
        )

        fun forPreset(mode: EnhancementMode, keepQuad: DocumentQuad = DocumentQuad.DEFAULT_FULL_FRAME, rotationDegrees: Int = 0): ImageProcessingSettings =
            when (mode) {
                EnhancementMode.ORIGINAL -> original().copy(cropQuad = keepQuad, rotationDegrees = rotationDegrees)
                EnhancementMode.AUTO_ENHANCE -> ImageProcessingSettings(
                    mode = mode,
                    cropQuad = keepQuad,
                    rotationDegrees = rotationDegrees
                )
                EnhancementMode.MAGIC_COLOR -> ImageProcessingSettings(
                    mode = mode,
                    cropQuad = keepQuad,
                    rotationDegrees = rotationDegrees,
                    contrast = 1.12f,
                    highlights = -0.08f,
                    saturation = 1.16f,
                    sharpness = 0.45f,
                    backgroundWhitening = 0.24f,
                    shadows = 0.36f
                )
                EnhancementMode.RESTORE_LINES -> ImageProcessingSettings(
                    mode = mode,
                    cropQuad = keepQuad,
                    rotationDegrees = rotationDegrees,
                    contrast = 1.05f,
                    sharpness = 0.0f, // Handled selectively inside RESTORE_LINES so sharp lines stay untouched
                    backgroundWhitening = 0.25f,
                    shadows = 0.45f
                )
                EnhancementMode.GRAYSCALE -> ImageProcessingSettings(
                    mode = mode,
                    cropQuad = keepQuad,
                    rotationDegrees = rotationDegrees,
                    contrast = 1.22f,
                    saturation = 0f,
                    sharpness = 0.55f,
                    backgroundWhitening = 0.55f,
                    shadows = 0.65f
                )
                EnhancementMode.BLACK_AND_WHITE -> ImageProcessingSettings(
                    mode = mode,
                    cropQuad = keepQuad,
                    rotationDegrees = rotationDegrees,
                    contrast = 1.40f,
                    sharpness = 0.45f,
                    backgroundWhitening = 0.85f,
                    shadows = 0.70f,
                    bwThreshold = 0.52f
                )
                EnhancementMode.CLEAN_DOCUMENT -> ImageProcessingSettings(
                    mode = mode,
                    cropQuad = keepQuad,
                    rotationDegrees = rotationDegrees,
                    contrast = 1.18f,
                    sharpness = 0.60f,
                    noiseReduction = 0f,
                    backgroundWhitening = 0.90f,
                    shadows = 0.80f
                )
                EnhancementMode.PHOTO_MODE -> ImageProcessingSettings(
                    mode = mode,
                    cropQuad = keepQuad,
                    rotationDegrees = rotationDegrees,
                    contrast = 1.08f,
                    highlights = -0.12f,
                    shadows = 0.28f,
                    saturation = 1.10f,
                    sharpness = 0.32f,
                    noiseReduction = 0.06f
                )
            }

        fun fromJson(raw: String?): ImageProcessingSettings {
            if (raw.isNullOrBlank()) return ImageProcessingSettings()
            return runCatching {
                fun floatField(name: String, default: Float): Float =
                    Regex("\"$name\":(-?[\\d.]+)").find(raw)?.groupValues?.get(1)?.toFloatOrNull() ?: default

                val modeStr = Regex("\"mode\":\"([A-Z_]+)\"").find(raw)?.groupValues?.get(1)
                val mode = modeStr?.let { runCatching { EnhancementMode.valueOf(it) }.getOrNull() }
                    ?: EnhancementMode.AUTO_ENHANCE
                val rotation = Regex("\"rotationDegrees\":(-?\\d+)").find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val quadValues = Regex("\"quad\":\\[([^\\]]+)\\]")
                    .find(raw)?.groupValues?.get(1)
                    ?.split(",")
                    ?.mapNotNull { it.trim().toFloatOrNull() }

                val quad = if (quadValues != null && quadValues.size == 8) {
                    DocumentQuad(
                        topLeft = NormalizedPoint(quadValues[0], quadValues[1]).clamped(),
                        topRight = NormalizedPoint(quadValues[2], quadValues[3]).clamped(),
                        bottomRight = NormalizedPoint(quadValues[4], quadValues[5]).clamped(),
                        bottomLeft = NormalizedPoint(quadValues[6], quadValues[7]).clamped()
                    )
                } else {
                    DocumentQuad.DEFAULT_FULL_FRAME
                }

                ImageProcessingSettings(
                    mode = mode,
                    cropQuad = quad,
                    rotationDegrees = rotation,
                    brightness = floatField("brightness", 0f),
                    contrast = floatField("contrast", 1f),
                    exposure = floatField("exposure", 0f),
                    highlights = floatField("highlights", 0f),
                    shadows = floatField("shadows", 0f),
                    sharpness = floatField("sharpness", 0f),
                    saturation = floatField("saturation", 1f),
                    temperature = floatField("temperature", 0f),
                    noiseReduction = floatField("noiseReduction", 0f),
                    backgroundWhitening = floatField("backgroundWhitening", 0f),
                    bwThreshold = floatField("bwThreshold", 0.55f)
                )
            }.getOrDefault(ImageProcessingSettings())
        }
    }
}
