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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
    onDismiss: () -> Unit
) {
    var settings by remember(page.id) { mutableStateOf(page.processingSettings) }
    val undoStack = remember(page.id) { mutableStateListOf<ImageProcessingSettings>() }
    val redoStack = remember(page.id) { mutableStateListOf<ImageProcessingSettings>() }

    var isEditingCrop by remember { mutableStateOf(false) }
    var compareOriginal by remember { mutableStateOf(false) }
    var showAdjustments by remember { mutableStateOf(false) }
    var isProcessingPreview by remember { mutableStateOf(false) }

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

            // Large Document Preview
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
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
                                onQuadChange = { updated ->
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

            // Quick toolbar: Crop, Rotate, Compare Before/After
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)
            ) {
                OutlinedButton(
                    onClick = { isEditingCrop = !isEditingCrop },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.Crop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (isEditingCrop) "Done Crop" else "Crop")
                }
                OutlinedButton(
                    onClick = {
                        updateSettings(settings.copy(rotationDegrees = (settings.rotationDegrees + 90) % 360))
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.AutoMirrored.Outlined.RotateRight, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Rotate")
                }
                OutlinedButton(
                    onClick = { compareOriginal = !compareOriginal },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.Compare, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (compareOriginal) "After" else "Before")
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
                onClick = { showAdjustments = !showAdjustments },
                modifier = Modifier.fillMaxWidth()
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
                        .height(190.dp)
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
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Apply to All")
                }
                Button(
                    onClick = { onApplyToPage(settings) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Apply")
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
    onQuadChange: (DocumentQuad) -> Unit
) {
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var activeHandle by remember { mutableStateOf<Int?>(null) }

    val primaryColor = MaterialTheme.colorScheme.primary

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { canvasSize = it }
            .pointerInput(quad, canvasSize) {
                if (canvasSize.width <= 0 || canvasSize.height <= 0) return@pointerInput
                detectDragGestures(
                    onDragStart = { offset ->
                        val w = canvasSize.width.toFloat()
                        val h = canvasSize.height.toFloat()
                        val corners = listOf(
                            Offset(quad.topLeft.x * w, quad.topLeft.y * h),
                            Offset(quad.topRight.x * w, quad.topRight.y * h),
                            Offset(quad.bottomRight.x * w, quad.bottomRight.y * h),
                            Offset(quad.bottomLeft.x * w, quad.bottomLeft.y * h)
                        )
                        val nearest = corners.withIndex().minByOrNull { (_, c) ->
                            hypot(c.x - offset.x, c.y - offset.y)
                        }
                        activeHandle = if (nearest != null &&
                            hypot(nearest.value.x - offset.x, nearest.value.y - offset.y) < 96f
                        ) {
                            nearest.index
                        } else {
                            null
                        }
                    },
                    onDragEnd = { activeHandle = null },
                    onDragCancel = { activeHandle = null },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        val handle = activeHandle ?: return@detectDragGestures
                        val dx = dragAmount.x / canvasSize.width.toFloat()
                        val dy = dragAmount.y / canvasSize.height.toFloat()
                        val updated = when (handle) {
                            0 -> quad.copy(topLeft = NormalizedPoint(quad.topLeft.x + dx, quad.topLeft.y + dy).clamped())
                            1 -> quad.copy(topRight = NormalizedPoint(quad.topRight.x + dx, quad.topRight.y + dy).clamped())
                            2 -> quad.copy(bottomRight = NormalizedPoint(quad.bottomRight.x + dx, quad.bottomRight.y + dy).clamped())
                            else -> quad.copy(bottomLeft = NormalizedPoint(quad.bottomLeft.x + dx, quad.bottomLeft.y + dy).clamped())
                        }
                        onQuadChange(updated)
                    }
                )
            }
    ) {
        val w = size.width
        val h = size.height
        val tl = Offset(quad.topLeft.x * w, quad.topLeft.y * h)
        val tr = Offset(quad.topRight.x * w, quad.topRight.y * h)
        val br = Offset(quad.bottomRight.x * w, quad.bottomRight.y * h)
        val bl = Offset(quad.bottomLeft.x * w, quad.bottomLeft.y * h)

        val path = Path().apply {
            moveTo(tl.x, tl.y)
            lineTo(tr.x, tr.y)
            lineTo(br.x, br.y)
            lineTo(bl.x, bl.y)
            close()
        }
        drawPath(path = path, color = primaryColor, style = Stroke(width = 4f))

        listOf(tl, tr, br, bl).forEach { corner ->
            drawCircle(color = Color.White, radius = 16f, center = corner)
            drawCircle(color = primaryColor, radius = 12f, center = corner)
        }
    }
}
