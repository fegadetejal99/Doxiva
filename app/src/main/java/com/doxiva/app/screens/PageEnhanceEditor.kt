package com.doxiva.app.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.processing.DocumentImageProcessor
import com.doxiva.core.data.scan.CapturedPageDraft
import com.doxiva.core.data.scan.ImageSourceReader
import com.doxiva.core.model.DocumentQuad
import com.doxiva.core.model.EnhancementMode
import com.doxiva.core.model.ImageProcessingSettings
import com.doxiva.core.model.NormalizedPoint
import com.doxiva.core.ui.theme.DoxivaSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageEnhanceEditor(
    page: CapturedPageDraft,
    imageReader: ImageSourceReader,
    imageProcessor: DocumentImageProcessor,
    onApplyToPage: (ImageProcessingSettings) -> Unit,
    onApplyToAll: (ImageProcessingSettings) -> Unit,
    onDismiss: () -> Unit,
    initialCropMode: Boolean = true
) {
    var settings by remember(page.id) { mutableStateOf(page.processingSettings) }
    val undoStack = remember(page.id) { mutableStateListOf<ImageProcessingSettings>() }
    val redoStack = remember(page.id) { mutableStateListOf<ImageProcessingSettings>() }

    var isEditingCrop by remember(page.id) { mutableStateOf(initialCropMode) }
    var hasEditedCrop by remember(page.id) { mutableStateOf(false) }
    var compareOriginal by remember { mutableStateOf(false) }
    var showAdjustments by remember { mutableStateOf(false) }
    var isProcessingPreview by remember { mutableStateOf(false) }

    // Apply late auto-detected crop quad only if the user hasn't dragged corners yet.
    LaunchedEffect(page.processingSettings.cropQuad) {
        if (!hasEditedCrop && page.processingSettings.cropQuad != settings.cropQuad) {
            settings = settings.copy(cropQuad = page.processingSettings.cropQuad)
        }
    }

    val updateSettings: (ImageProcessingSettings) -> Unit = { next ->
        if (next != settings) {
            undoStack.add(settings)
            redoStack.clear()
            settings = next
        }
    }

    val originalBytes by produceState<ByteArray?>(initialValue = null, page.sourceUri) {
        val result = imageReader.readOriginalBytes(page.sourceUri)
        value = if (result is AppResult.Success) result.data.bytes else null
    }

    val previewBitmap by produceState<Bitmap?>(
        initialValue = null,
        originalBytes,
        settings,
        isEditingCrop,
        compareOriginal
    ) {
        val bytes = originalBytes ?: return@produceState
        isProcessingPreview = true
        value = withContext(Dispatchers.Default) {
            if (isEditingCrop || compareOriginal) {
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            } else {
                val res = imageProcessor.processImage(bytes, settings, maxDimensionPx = 1024)
                if (res is AppResult.Success) {
                    BitmapFactory.decodeByteArray(res.data.bytes, 0, res.data.bytes.size)
                } else {
                    null
                }
            }
        }
        isProcessingPreview = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = { Text(if (isEditingCrop) "Adjust Corners" else "Enhance Page") },
                navigationIcon = {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, contentDescription = "Cancel")
                    }
                },
                actions = {
                    IconButton(
                        enabled = undoStack.isNotEmpty(),
                        onClick = {
                            val prev = undoStack.removeAt(undoStack.lastIndex)
                            redoStack.add(settings)
                            settings = prev
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = "Undo")
                    }
                    IconButton(
                        enabled = redoStack.isNotEmpty(),
                        onClick = {
                            val next = redoStack.removeAt(redoStack.lastIndex)
                            undoStack.add(settings)
                            settings = next
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Redo, contentDescription = "Redo")
                    }
                    IconButton(
                        onClick = { updateSettings(ImageProcessingSettings.original()) }
                    ) {
                        Icon(Icons.Outlined.RestartAlt, contentDescription = "Reset to original")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(DoxivaSpacing.md)
        ) {
            if (isProcessingPreview) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(4.dp))
            }

            // Large Document Preview (guaranteed visible even with adjustments expanded)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .heightIn(min = 200.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (previewBitmap != null) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Image(
                            bitmap = previewBitmap!!.asImageBitmap(),
                            contentDescription = "Page preview",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (isEditingCrop) {
                            QuadCropOverlay(
                                quad = settings.cropQuad,
                                imageWidth = previewBitmap!!.width,
                                imageHeight = previewBitmap!!.height,
                                onQuadChange = { updated ->
                                    hasEditedCrop = true
                                    settings = settings.copy(cropQuad = updated)
                                }
                            )
                        } else {
                            Surface(
                                color = Color.Black.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(8.dp)
                            ) {
                                Text(
                                    text = if (compareOriginal) "Original" else settings.mode.label,
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                } else {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp))
                }
            }

            Spacer(modifier = Modifier.height(DoxivaSpacing.sm))

            // Compact toolbar: Crop, Rotate, Compare Before/After
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = { isEditingCrop = !isEditingCrop },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.weight(1f).height(34.dp)
                ) {
                    Icon(Icons.Outlined.Crop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        if (isEditingCrop) "Done" else "Crop",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                OutlinedButton(
                    onClick = {
                        updateSettings(settings.copy(rotationDegrees = (settings.rotationDegrees + 90) % 360))
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.weight(1f).height(34.dp)
                ) {
                    Icon(Icons.AutoMirrored.Outlined.RotateRight, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        "Rotate",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                OutlinedButton(
                    onClick = { compareOriginal = !compareOriginal },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.weight(1f).height(34.dp)
                ) {
                    Icon(Icons.Outlined.Compare, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        if (compareOriginal) "After" else "Before",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            Spacer(modifier = Modifier.height(DoxivaSpacing.sm))

            // 7 Preset Thumbnails Strip
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.sm),
                contentPadding = PaddingValues(vertical = 2.dp)
            ) {
                items(EnhancementMode.entries, key = { it.name }) { mode ->
                    PresetThumbnailItem(
                        mode = mode,
                        selected = settings.mode == mode,
                        originalBytes = originalBytes,
                        imageProcessor = imageProcessor,
                        onClick = {
                            updateSettings(
                                ImageProcessingSettings.forPreset(
                                    mode = mode,
                                    keepQuad = settings.cropQuad,
                                    rotationDegrees = settings.rotationDegrees
                                )
                            )
                        }
                    )
                }
            }

            // Expandable 11-control Manual Adjustments Panel
            TextButton(
                onClick = {
                    val opening = !showAdjustments
                    showAdjustments = opening
                    if (opening) isEditingCrop = false
                },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                modifier = Modifier.fillMaxWidth().height(32.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Fine-Tune Adjustments (11 controls)")
                    Icon(
                        imageVector = if (showAdjustments) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null
                    )
                }
            }

            AnimatedVisibility(visible = showAdjustments) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    AdjustmentSlider("Brightness", settings.brightness, -0.5f..0.5f, "${(settings.brightness * 100).roundToInt()}%") {
                        settings = settings.copy(brightness = it)
                    }
                    AdjustmentSlider("Contrast", settings.contrast, 0.5f..2.0f, "${"%.2f".format(settings.contrast)}x") {
                        settings = settings.copy(contrast = it)
                    }
                    AdjustmentSlider("Exposure", settings.exposure, -1.0f..1.0f, "${"%.2f".format(settings.exposure)} EV") {
                        settings = settings.copy(exposure = it)
                    }
                    AdjustmentSlider("Highlights", settings.highlights, -0.5f..0.5f, "${(settings.highlights * 100).roundToInt()}%") {
                        settings = settings.copy(highlights = it)
                    }
                    AdjustmentSlider("Shadows", settings.shadows, 0f..1f, "${(settings.shadows * 100).roundToInt()}%") {
                        settings = settings.copy(shadows = it)
                    }
                    AdjustmentSlider("Sharpness", settings.sharpness, 0f..1f, "${(settings.sharpness * 100).roundToInt()}%") {
                        settings = settings.copy(sharpness = it)
                    }
                    AdjustmentSlider("Saturation", settings.saturation, 0f..2f, "${"%.2f".format(settings.saturation)}x") {
                        settings = settings.copy(saturation = it)
                    }
                    AdjustmentSlider("Temperature", settings.temperature, -0.5f..0.5f, "${(settings.temperature * 100).roundToInt()}") {
                        settings = settings.copy(temperature = it)
                    }
                    AdjustmentSlider("Noise Reduction", settings.noiseReduction, 0f..1f, "${(settings.noiseReduction * 100).roundToInt()}%") {
                        settings = settings.copy(noiseReduction = it)
                    }
                    AdjustmentSlider("Whiten Paper", settings.backgroundWhitening, 0f..1f, "${(settings.backgroundWhitening * 100).roundToInt()}%") {
                        settings = settings.copy(backgroundWhitening = it)
                    }
                    if (settings.mode == EnhancementMode.BLACK_AND_WHITE) {
                        AdjustmentSlider("B&W Threshold", settings.bwThreshold, 0.2f..0.85f, "${(settings.bwThreshold * 100).roundToInt()}%") {
                            settings = settings.copy(bwThreshold = it)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(DoxivaSpacing.sm))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.sm)
            ) {
                OutlinedButton(
                    onClick = { onApplyToAll(settings) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.weight(1f).height(40.dp)
                ) {
                    Text("Apply to All", maxLines = 1, softWrap = false)
                }
                Button(
                    onClick = { onApplyToPage(settings) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.weight(1f).height(40.dp)
                ) {
                    Text("Apply", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun PresetThumbnailItem(
    mode: EnhancementMode,
    selected: Boolean,
    originalBytes: ByteArray?,
    imageProcessor: DocumentImageProcessor,
    onClick: () -> Unit
) {
    val thumb by produceState<Bitmap?>(initialValue = null, originalBytes, mode) {
        val bytes = originalBytes ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val presetSettings = ImageProcessingSettings.forPreset(mode)
            val res = imageProcessor.processImage(bytes, presetSettings, maxDimensionPx = 120)
            if (res is AppResult.Success) {
                BitmapFactory.decodeByteArray(res.data.bytes, 0, res.data.bytes.size)
            } else {
                null
            }
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(74.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(2.dp)
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(8.dp))
                .border(
                    width = if (selected) 2.5.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    shape = RoundedCornerShape(8.dp)
                )
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            if (thumb != null) {
                Image(
                    bitmap = thumb!!.asImageBitmap(),
                    contentDescription = mode.label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = mode.label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

@Composable
private fun AdjustmentSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueDisplay: String,
    onValueChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.width(110.dp)
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = valueDisplay,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.width(58.dp)
        )
    }
}

@Composable
private fun QuadCropOverlay(
    quad: DocumentQuad,
    imageWidth: Int,
    imageHeight: Int,
    onQuadChange: (DocumentQuad) -> Unit
) {
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var activeHandle by remember { mutableStateOf<Int?>(null) }
    val latestQuad by rememberUpdatedState(quad)
    val latestOnQuadChange by rememberUpdatedState(onQuadChange)
    val latestImageW by rememberUpdatedState(imageWidth)
    val latestImageH by rememberUpdatedState(imageHeight)

    val primaryColor = MaterialTheme.colorScheme.primary
    val touchRadiusPx = with(androidx.compose.ui.platform.LocalDensity.current) { 48.dp.toPx() }

    fun computeFitRect(boxW: Float, boxH: Float, imgW: Int, imgH: Int): androidx.compose.ui.geometry.Rect {
        if (imgW <= 0 || imgH <= 0 || boxW <= 0f || boxH <= 0f) {
            return androidx.compose.ui.geometry.Rect(0f, 0f, boxW, boxH)
        }
        val imgAspect = imgW.toFloat() / imgH.toFloat()
        val boxAspect = boxW / boxH
        return if (imgAspect > boxAspect) {
            val drawH = boxW / imgAspect
            val top = (boxH - drawH) / 2f
            androidx.compose.ui.geometry.Rect(0f, top, boxW, top + drawH)
        } else {
            val drawW = boxH * imgAspect
            val left = (boxW - drawW) / 2f
            androidx.compose.ui.geometry.Rect(left, 0f, left + drawW, boxH)
        }
    }

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { canvasSize = it }
            .pointerInput(canvasSize) {
                if (canvasSize.width <= 0 || canvasSize.height <= 0) return@pointerInput
                detectDragGestures(
                    onDragStart = { offset ->
                        val rect = computeFitRect(
                            canvasSize.width.toFloat(),
                            canvasSize.height.toFloat(),
                            latestImageW,
                            latestImageH
                        )
                        val q = latestQuad
                        val corners = listOf(
                            Offset(rect.left + q.topLeft.x * rect.width, rect.top + q.topLeft.y * rect.height),
                            Offset(rect.left + q.topRight.x * rect.width, rect.top + q.topRight.y * rect.height),
                            Offset(rect.left + q.bottomRight.x * rect.width, rect.top + q.bottomRight.y * rect.height),
                            Offset(rect.left + q.bottomLeft.x * rect.width, rect.top + q.bottomLeft.y * rect.height)
                        )
                        val nearest = corners.withIndex().minByOrNull { (_, c) ->
                            hypot(c.x - offset.x, c.y - offset.y)
                        }
                        activeHandle = if (nearest != null &&
                            hypot(nearest.value.x - offset.x, nearest.value.y - offset.y) <= touchRadiusPx
                        ) {
                            nearest.index
                        } else {
                            null
                        }
                    },
                    onDragEnd = { activeHandle = null },
                    onDragCancel = { activeHandle = null },
                    onDrag = { change, dragAmount ->
                        val handle = activeHandle ?: return@detectDragGestures
                        change.consume()
                        val rect = computeFitRect(
                            canvasSize.width.toFloat(),
                            canvasSize.height.toFloat(),
                            latestImageW,
                            latestImageH
                        )
                        if (rect.width <= 0f || rect.height <= 0f) return@detectDragGestures
                        val dx = dragAmount.x / rect.width
                        val dy = dragAmount.y / rect.height
                        val q = latestQuad
                        val updated = when (handle) {
                            0 -> q.copy(topLeft = NormalizedPoint(q.topLeft.x + dx, q.topLeft.y + dy).clamped())
                            1 -> q.copy(topRight = NormalizedPoint(q.topRight.x + dx, q.topRight.y + dy).clamped())
                            2 -> q.copy(bottomRight = NormalizedPoint(q.bottomRight.x + dx, q.bottomRight.y + dy).clamped())
                            else -> q.copy(bottomLeft = NormalizedPoint(q.bottomLeft.x + dx, q.bottomLeft.y + dy).clamped())
                        }
                        latestOnQuadChange(updated)
                    }
                )
            }
    ) {
        val rect = computeFitRect(size.width, size.height, imageWidth, imageHeight)
        val tl = Offset(rect.left + quad.topLeft.x * rect.width, rect.top + quad.topLeft.y * rect.height)
        val tr = Offset(rect.left + quad.topRight.x * rect.width, rect.top + quad.topRight.y * rect.height)
        val br = Offset(rect.left + quad.bottomRight.x * rect.width, rect.top + quad.bottomRight.y * rect.height)
        val bl = Offset(rect.left + quad.bottomLeft.x * rect.width, rect.top + quad.bottomLeft.y * rect.height)

        val path = Path().apply {
            moveTo(tl.x, tl.y)
            lineTo(tr.x, tr.y)
            lineTo(br.x, br.y)
            lineTo(bl.x, bl.y)
            close()
        }
        drawPath(path = path, color = primaryColor, style = Stroke(width = 5f))

        listOf(tl, tr, br, bl).forEachIndexed { idx, corner ->
            val isActive = activeHandle == idx
            drawCircle(
                color = Color.White,
                radius = if (isActive) 26f else 20f,
                center = corner
            )
            drawCircle(
                color = primaryColor,
                radius = if (isActive) 20f else 14f,
                center = corner
            )
        }
    }
}
