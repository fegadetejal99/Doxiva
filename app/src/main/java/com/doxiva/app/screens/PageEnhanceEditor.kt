package com.doxiva.app.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.IntOffset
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
import kotlinx.coroutines.launch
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
    initialCropMode: Boolean = true,
    titleSuffix: String? = null,
    allowApplyAll: Boolean = false,
    applyButtonLabel: String = "Apply"
) {
    var settings by androidx.compose.runtime.saveable.rememberSaveable(
        page.id,
        stateSaver = androidx.compose.runtime.saveable.Saver<ImageProcessingSettings, String>(
            save = { it.toJson() }, restore = { ImageProcessingSettings.fromJson(it) }
        )
    ) { mutableStateOf(page.processingSettings) }
    val undoStack = remember(page.id) { mutableStateListOf<ImageProcessingSettings>() }
    val redoStack = remember(page.id) { mutableStateListOf<ImageProcessingSettings>() }

    var isEditingCrop by androidx.compose.runtime.saveable.rememberSaveable(page.id) { mutableStateOf(initialCropMode) }
    val cropScope = androidx.compose.runtime.rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    var detecting by remember(page.id) { mutableStateOf(false) }
    var fineAdjust by remember(page.id) { mutableStateOf(false) }
    var hasEditedCrop by androidx.compose.runtime.saveable.rememberSaveable(page.id) { mutableStateOf(false) }
    var splitCompare by remember { mutableStateOf(false) }
    var splitFraction by remember { mutableFloatStateOf(0.5f) }
    var isPeekingOriginal by remember { mutableStateOf(false) }
    var showAdjustments by remember { mutableStateOf(false) }
    var isProcessingPreview by remember { mutableStateOf(false) }

    BackHandler { onDismiss() }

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

    val normRotation = ((settings.rotationDegrees % 360) + 360) % 360

    // Cached uncropped original preview (reused instantly for Crop mode).
    val rawPreviewBitmap by produceState<Bitmap?>(
        initialValue = null,
        originalBytes,
        normRotation
    ) {
        val bytes = originalBytes ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize > 3000) inSampleSize *= 2
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (decoded != null) {
                val exifOrientation = runCatching {
                    androidx.exifinterface.media.ExifInterface(java.io.ByteArrayInputStream(bytes))
                        .getAttributeInt(
                            androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
                            androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL
                        )
                }.getOrDefault(androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL)
                val m = Matrix()
                when (exifOrientation) {
                    androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
                    androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
                    androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
                    androidx.exifinterface.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
                    androidx.exifinterface.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
                    androidx.exifinterface.media.ExifInterface.ORIENTATION_TRANSPOSE -> {
                        m.postRotate(90f)
                        m.postScale(-1f, 1f)
                    }
                    androidx.exifinterface.media.ExifInterface.ORIENTATION_TRANSVERSE -> {
                        m.postRotate(270f)
                        m.postScale(-1f, 1f)
                    }
                }
                if (normRotation != 0) {
                    m.postRotate(normRotation.toFloat())
                }
                if (!m.isIdentity) {
                    val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
                    if (rotated !== decoded) decoded.recycle()
                    rotated
                } else {
                    decoded
                }
            } else {
                null
            }
        }
    }

    // Cached enhanced preview (never recomputed when peeking Before/After or dragging split slider).
    val enhancedPreview by produceState<Bitmap?>(
        initialValue = null,
        originalBytes,
        settings,
        isEditingCrop
    ) {
        val bytes = originalBytes ?: return@produceState
        if (isEditingCrop) return@produceState
        isProcessingPreview = true
        value = withContext(Dispatchers.Default) {
            val res = imageProcessor.processImage(bytes, settings, maxDimensionPx = 1024)
            if (res is AppResult.Success) {
                BitmapFactory.decodeByteArray(res.data.bytes, 0, res.data.bytes.size)
            } else {
                null
            }
        }
        isProcessingPreview = false
    }

    // Pixel-aligned cropped original (same crop quad & rotation, ORIGINAL filter) for instant 0ms Before/After & split slider.
    val beforeCroppedBitmap by produceState<Bitmap?>(
        initialValue = null,
        originalBytes,
        settings.cropQuad,
        normRotation,
        isEditingCrop
    ) {
        val bytes = originalBytes ?: return@produceState
        if (isEditingCrop) return@produceState
        value = withContext(Dispatchers.Default) {
            val origSettings = ImageProcessingSettings.original().copy(
                cropQuad = settings.cropQuad,
                rotationDegrees = settings.rotationDegrees
            )
            val res = imageProcessor.processImage(bytes, origSettings, maxDimensionPx = 1024)
            if (res is AppResult.Success) {
                BitmapFactory.decodeByteArray(res.data.bytes, 0, res.data.bytes.size)
            } else {
                null
            }
        }
    }

    val activeEnhanced = enhancedPreview
    val activeBefore = beforeCroppedBitmap ?: rawPreviewBitmap

    Scaffold(
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = {
                    val base = if (isEditingCrop) "Adjust Corners" else "Enhance Page"
                    Text(if (titleSuffix != null) "$base $titleSuffix" else base)
                },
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
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (isEditingCrop) {
                    val cropBmp = rawPreviewBitmap
                    if (cropBmp != null) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Image(
                                bitmap = cropBmp.asImageBitmap(),
                                contentDescription = "Crop preview",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                            val displayQuad = rotateQuadCW(settings.cropQuad, normRotation)
                            QuadCropOverlay(
                                fineAdjust = fineAdjust,
                                quad = displayQuad,
                                bitmap = cropBmp,
                                onPick = { point ->
                                    if (!detecting) {
                                        val before = settings
                                        detecting = true
                                        cropScope.launch {
                                            try {
                                                val picked = withContext(Dispatchers.Default) { pickDocument(cropBmp, point) }
                                                if (isEditingCrop && settings == before && rawPreviewBitmap === cropBmp) {
                                                    if (picked != null) {
                                                        hasEditedCrop = true
                                                        updateSettings(before.copy(cropQuad = rotateQuadCW(picked, (360 - normRotation) % 360)))
                                                    } else {
                                                        android.widget.Toast.makeText(context, "No clear edges here. Drag the corners to adjust.", android.widget.Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            } finally {
                                                detecting = false
                                            }
                                        }
                                    }
                                },
                                onQuadChange = { updatedDisplayQuad ->
                                    hasEditedCrop = true
                                    val unrotated = rotateQuadCW(updatedDisplayQuad, (360 - normRotation) % 360)
                                    updateSettings(settings.copy(cropQuad = unrotated))
                                }
                            )
                        }
                    } else {
                        CircularProgressIndicator(modifier = Modifier.size(32.dp))
                    }
                } else if (activeEnhanced != null) {
                    var previewBoxWidthPx by remember { mutableFloatStateOf(1f) }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds()
                            .onSizeChanged { previewBoxWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                            .pointerInput(splitCompare) {
                                if (splitCompare) {
                                    detectHorizontalDragGestures { change, dragAmount ->
                                        change.consume()
                                        splitFraction = (splitFraction + dragAmount / previewBoxWidthPx)
                                            .coerceIn(0.05f, 0.95f)
                                    }
                                } else {
                                    detectTapGestures(
                                        onPress = {
                                            isPeekingOriginal = true
                                            try {
                                                awaitRelease()
                                            } finally {
                                                isPeekingOriginal = false
                                            }
                                        }
                                    )
                                }
                            }
                    ) {
                        if (splitCompare && activeBefore != null) {
                            // Left side: Original (pixel-aligned cropped)
                            Image(
                                bitmap = activeBefore.asImageBitmap(),
                                contentDescription = "Original preview",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .drawWithContent {
                                        clipRect(right = size.width * splitFraction) {
                                            this@drawWithContent.drawContent()
                                        }
                                    }
                            )
                            // Right side: Enhanced
                            Image(
                                bitmap = activeEnhanced.asImageBitmap(),
                                contentDescription = "Enhanced preview",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .drawWithContent {
                                        clipRect(left = size.width * splitFraction) {
                                            this@drawWithContent.drawContent()
                                        }
                                    }
                            )
                            // Sleek draggable vertical divider + handle
                            val handleOffsetX = with(androidx.compose.ui.platform.LocalDensity.current) {
                                (previewBoxWidthPx * splitFraction).toDp()
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .width(2.dp)
                                    .align(Alignment.CenterStart)
                                    .offset(x = handleOffsetX - 1.dp)
                                    .background(Color.White)
                            )
                            Surface(
                                shape = CircleShape,
                                color = Color.White,
                                shadowElevation = 4.dp,
                                modifier = Modifier
                                    .size(28.dp)
                                    .align(Alignment.CenterStart)
                                    .offset(x = handleOffsetX - 14.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Outlined.Compare,
                                        contentDescription = "Drag to compare",
                                        tint = Color.Black,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            // Corner labels
                            Surface(
                                color = Color.Black.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                            ) {
                                Text(
                                    text = "Before",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            Surface(
                                color = Color.Black.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
                            ) {
                                Text(
                                    text = settings.mode.label,
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        } else {
                            val showingOriginal = isPeekingOriginal && activeBefore != null
                            Image(
                                bitmap = (if (showingOriginal) activeBefore else activeEnhanced).asImageBitmap(),
                                contentDescription = "Page preview",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                            Surface(
                                color = Color.Black.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(8.dp)
                            ) {
                                Text(
                                    text = if (showingOriginal) "Original" else settings.mode.label,
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                            if (!showingOriginal) {
                                Surface(
                                    color = Color.Black.copy(alpha = 0.45f),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(8.dp)
                                ) {
                                    Text(
                                        text = "Hold to compare",
                                        color = Color.White.copy(alpha = 0.9f),
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                                    )
                                }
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
                    onClick = {
                        isEditingCrop = !isEditingCrop
                        if (isEditingCrop) { splitCompare = false; showAdjustments = false }
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.weight(1f).height(34.dp)
                ) {
                    Icon(Icons.Outlined.Crop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        if (isEditingCrop) "Finish crop" else "Crop",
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
                    onClick = {
                        isEditingCrop = false
                        splitCompare = !splitCompare
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.weight(1f).height(34.dp)
                ) {
                    Icon(Icons.Outlined.Compare, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        if (splitCompare) "Single" else "Compare",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            Spacer(modifier = Modifier.height(DoxivaSpacing.sm))

            // Reserve the image area for alignment until the crop is confirmed.
            if (isEditingCrop) {
                Text("Tap a document to select it or drag its edges", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = fineAdjust, onCheckedChange = { fineAdjust = it })
                    Text("Fine adjust · ¼×", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                    TextButton(enabled = !detecting && originalBytes != null, onClick = {
                        val bytes = originalBytes ?: return@TextButton
                        val before = settings
                        detecting = true
                        cropScope.launch {
                            try {
                                val result = imageProcessor.detectDocumentQuad(bytes)
                                val quad = (result as? AppResult.Success)?.data
                                if (quad == null || quad.isFullFrame()) {
                                    android.widget.Toast.makeText(context, "Couldn’t find all edges. Adjust the corners manually.",
                                        android.widget.Toast.LENGTH_SHORT).show()
                                } else if (isEditingCrop && settings == before) {
                                    hasEditedCrop = true
                                    updateSettings(before.copy(cropQuad = quad))
                                    val retained = rotateQuadCW(quad, normRotation).frameEdges()
                                    if (retained.isNotEmpty()) {
                                        android.widget.Toast.makeText(context,
                                            "Check the " + retained.joinToString(" and ") + " edges before applying.",
                                            android.widget.Toast.LENGTH_LONG).show()
                                    }
                                }
                            } finally { detecting = false }
                        }
                    }) { Text(if (detecting) "Detecting…" else "Auto crop") }
                }
            } else LazyRow(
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
                            // Immediately exit crop/compare view so tapping any filter gives an instant live preview.
                            isEditingCrop = false
                            isPeekingOriginal = false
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
                    Text("Adjust")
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
                    var advanced by remember { mutableStateOf(false) }
                    TextButton(onClick = { advanced = !advanced }) {
                        Text(if (advanced) "Hide advanced adjustments" else "More adjustments")
                    }
                    if (advanced) {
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
            }

            Spacer(modifier = Modifier.height(DoxivaSpacing.sm))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.sm)
            ) {
                if (allowApplyAll) OutlinedButton(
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
                    Text(applyButtonLabel, maxLines = 1, softWrap = false)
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
        val shortLabel = when (mode) {
            EnhancementMode.ORIGINAL -> "Original"
            EnhancementMode.AUTO_ENHANCE -> "Auto"
            EnhancementMode.MAGIC_COLOR -> "Magic"
            EnhancementMode.RESTORE_LINES -> "Restore"
            EnhancementMode.GRAYSCALE -> "Gray"
            EnhancementMode.BLACK_AND_WHITE -> "B&W"
            EnhancementMode.CLEAN_DOCUMENT -> "Clean"
            EnhancementMode.PHOTO_MODE -> "Photo"
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = shortLabel,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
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

private fun rotatePointCW(p: NormalizedPoint, degrees: Int): NormalizedPoint =
    when (((degrees % 360) + 360) % 360) {
        90 -> NormalizedPoint(1f - p.y, p.x).clamped()
        180 -> NormalizedPoint(1f - p.x, 1f - p.y).clamped()
        270 -> NormalizedPoint(p.y, 1f - p.x).clamped()
        else -> p
    }

private fun rotateQuadCW(q: DocumentQuad, degrees: Int): DocumentQuad =
    when (((degrees % 360) + 360) % 360) {
        90 -> DocumentQuad(
            topLeft = rotatePointCW(q.bottomLeft, 90),
            topRight = rotatePointCW(q.topLeft, 90),
            bottomRight = rotatePointCW(q.topRight, 90),
            bottomLeft = rotatePointCW(q.bottomRight, 90)
        )
        180 -> DocumentQuad(
            topLeft = rotatePointCW(q.bottomRight, 180),
            topRight = rotatePointCW(q.bottomLeft, 180),
            bottomRight = rotatePointCW(q.topLeft, 180),
            bottomLeft = rotatePointCW(q.topRight, 180)
        )
        270 -> DocumentQuad(
            topLeft = rotatePointCW(q.topRight, 270),
            topRight = rotatePointCW(q.bottomRight, 270),
            bottomRight = rotatePointCW(q.bottomLeft, 270),
            bottomLeft = rotatePointCW(q.topLeft, 270)
        )
        else -> q
    }

@Composable
private fun QuadCropOverlay(
    quad: DocumentQuad,
    fineAdjust: Boolean,
    bitmap: Bitmap,
    onPick: (NormalizedPoint) -> Unit,
    onQuadChange: (DocumentQuad) -> Unit
) {
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var activeHandle by remember { mutableStateOf<Int?>(null) }
    // Keep drag state local so dragging never recomposes the entire editor screen.
    var localQuad by remember { mutableStateOf(quad) }
    LaunchedEffect(quad) {
        if (activeHandle == null) {
            localQuad = quad
        }
    }

    val latestPick by rememberUpdatedState(onPick)
    val latestOnQuadChange by rememberUpdatedState(onQuadChange)
    val latestBitmap by rememberUpdatedState(bitmap)
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }

    val primaryColor = MaterialTheme.colorScheme.primary
    val density = androidx.compose.ui.platform.LocalDensity.current
    val touchRadiusPx = with(density) { 52.dp.toPx() }
    val loupeRadiusPx = with(density) { 66.dp.toPx() }
    val loupeMarginPx = with(density) { 14.dp.toPx() }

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
            .pointerInput(bitmap) {
                detectTapGestures { tap ->
                    val rect = computeFitRect(size.width.toFloat(), size.height.toFloat(), bitmap.width, bitmap.height)
                    if (rect.contains(tap)) {
                        latestPick(NormalizedPoint((tap.x - rect.left) / rect.width, (tap.y - rect.top) / rect.height))
                    }
                }
            }
            .pointerInput(canvasSize, fineAdjust, bitmap) {
                if (canvasSize.width <= 0 || canvasSize.height <= 0) return@pointerInput
                detectDragGestures(
                    onDragStart = { offset ->
                        val rect = computeFitRect(
                            canvasSize.width.toFloat(),
                            canvasSize.height.toFloat(),
                            latestBitmap.width,
                            latestBitmap.height
                        )
                        val q = localQuad
                        val corners = listOf(
                            Offset(rect.left + q.topLeft.x * rect.width, rect.top + q.topLeft.y * rect.height),
                            Offset(rect.left + q.topRight.x * rect.width, rect.top + q.topRight.y * rect.height),
                            Offset(rect.left + q.bottomRight.x * rect.width, rect.top + q.bottomRight.y * rect.height),
                            Offset(rect.left + q.bottomLeft.x * rect.width, rect.top + q.bottomLeft.y * rect.height)
                        )
                        val edgeMidpoints = listOf(
                            Offset((corners[0].x + corners[1].x) / 2f, (corners[0].y + corners[1].y) / 2f), // 4: top
                            Offset((corners[1].x + corners[2].x) / 2f, (corners[1].y + corners[2].y) / 2f), // 5: right
                            Offset((corners[2].x + corners[3].x) / 2f, (corners[2].y + corners[3].y) / 2f), // 6: bottom
                            Offset((corners[3].x + corners[0].x) / 2f, (corners[3].y + corners[0].y) / 2f)  // 7: left
                        )
                        val nearestCorner = corners.withIndex().minByOrNull { (_, c) ->
                            hypot(c.x - offset.x, c.y - offset.y)
                        }
                        val cornerDist = nearestCorner?.let { hypot(it.value.x - offset.x, it.value.y - offset.y) }
                            ?: Float.MAX_VALUE
                        val nearestEdge = edgeMidpoints.withIndex().minByOrNull { (_, e) ->
                            hypot(e.x - offset.x, e.y - offset.y)
                        }
                        val edgeDist = nearestEdge?.let { hypot(it.value.x - offset.x, it.value.y - offset.y) }
                            ?: Float.MAX_VALUE

                        activeHandle = when {
                            nearestCorner != null && cornerDist <= touchRadiusPx && cornerDist <= edgeDist + 12f ->
                                nearestCorner.index
                            nearestEdge != null && edgeDist <= touchRadiusPx ->
                                4 + nearestEdge.index
                            else -> null
                        }
                    },
                    onDragEnd = {
                        if (activeHandle != null) {
                            latestOnQuadChange(localQuad)
                        }
                        activeHandle = null
                    },
                    onDragCancel = {
                        if (activeHandle != null) {
                            latestOnQuadChange(localQuad)
                        }
                        activeHandle = null
                    },
                    onDrag = { change, dragAmount ->
                        val handle = activeHandle ?: return@detectDragGestures
                        change.consume()
                        val rect = computeFitRect(
                            canvasSize.width.toFloat(),
                            canvasSize.height.toFloat(),
                            latestBitmap.width,
                            latestBitmap.height
                        )
                        if (rect.width <= 0f || rect.height <= 0f) return@detectDragGestures
                        val speed = if (fineAdjust) 0.25f else 1f
                        val dx = speed * dragAmount.x / rect.width
                        val dy = speed * dragAmount.y / rect.height
                        val q = localQuad
                        val minGap = 0.05f
                        localQuad = when (handle) {
                            0 -> q.copy(
                                topLeft = NormalizedPoint(
                                    x = (q.topLeft.x + dx).coerceIn(0f, (minOf(q.topRight.x, q.bottomRight.x) - minGap).coerceAtLeast(0f)),
                                    y = (q.topLeft.y + dy).coerceIn(0f, (minOf(q.bottomLeft.y, q.bottomRight.y) - minGap).coerceAtLeast(0f))
                                )
                            )
                            1 -> q.copy(
                                topRight = NormalizedPoint(
                                    x = (q.topRight.x + dx).coerceIn((maxOf(q.topLeft.x, q.bottomLeft.x) + minGap).coerceAtMost(1f), 1f),
                                    y = (q.topRight.y + dy).coerceIn(0f, (minOf(q.bottomRight.y, q.bottomLeft.y) - minGap).coerceAtLeast(0f))
                                )
                            )
                            2 -> q.copy(
                                bottomRight = NormalizedPoint(
                                    x = (q.bottomRight.x + dx).coerceIn((maxOf(q.bottomLeft.x, q.topLeft.x) + minGap).coerceAtMost(1f), 1f),
                                    y = (q.bottomRight.y + dy).coerceIn((maxOf(q.topRight.y, q.topLeft.y) + minGap).coerceAtMost(1f), 1f)
                                )
                            )
                            3 -> q.copy(
                                bottomLeft = NormalizedPoint(
                                    x = (q.bottomLeft.x + dx).coerceIn(0f, (minOf(q.bottomRight.x, q.topRight.x) - minGap).coerceAtLeast(0f)),
                                    y = (q.bottomLeft.y + dy).coerceIn((maxOf(q.topLeft.y, q.topRight.y) + minGap).coerceAtMost(1f), 1f)
                                )
                            )
                            4 -> { // Top edge
                                val maxY = (minOf(q.bottomLeft.y, q.bottomRight.y) - minGap).coerceAtLeast(0f)
                                q.copy(
                                    topLeft = NormalizedPoint(q.topLeft.x, (q.topLeft.y + dy).coerceIn(0f, maxY)),
                                    topRight = NormalizedPoint(q.topRight.x, (q.topRight.y + dy).coerceIn(0f, maxY))
                                )
                            }
                            5 -> { // Right edge
                                val minX = (maxOf(q.topLeft.x, q.bottomLeft.x) + minGap).coerceAtMost(1f)
                                q.copy(
                                    topRight = NormalizedPoint((q.topRight.x + dx).coerceIn(minX, 1f), q.topRight.y),
                                    bottomRight = NormalizedPoint((q.bottomRight.x + dx).coerceIn(minX, 1f), q.bottomRight.y)
                                )
                            }
                            6 -> { // Bottom edge
                                val minY = (maxOf(q.topLeft.y, q.topRight.y) + minGap).coerceAtMost(1f)
                                q.copy(
                                    bottomLeft = NormalizedPoint(q.bottomLeft.x, (q.bottomLeft.y + dy).coerceIn(minY, 1f)),
                                    bottomRight = NormalizedPoint(q.bottomRight.x, (q.bottomRight.y + dy).coerceIn(minY, 1f))
                                )
                            }
                            else -> { // Left edge
                                val maxX = (minOf(q.topRight.x, q.bottomRight.x) - minGap).coerceAtLeast(0f)
                                q.copy(
                                    topLeft = NormalizedPoint((q.topLeft.x + dx).coerceIn(0f, maxX), q.topLeft.y),
                                    bottomLeft = NormalizedPoint((q.bottomLeft.x + dx).coerceIn(0f, maxX), q.bottomLeft.y)
                                )
                            }
                        }
                    }
                )
            }
    ) {
        val rect = computeFitRect(size.width, size.height, bitmap.width, bitmap.height)
        val q = localQuad
        val normCorners = listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft)
        val normEdges = listOf(
            NormalizedPoint((q.topLeft.x + q.topRight.x) / 2f, (q.topLeft.y + q.topRight.y) / 2f),
            NormalizedPoint((q.topRight.x + q.bottomRight.x) / 2f, (q.topRight.y + q.bottomRight.y) / 2f),
            NormalizedPoint((q.bottomRight.x + q.bottomLeft.x) / 2f, (q.bottomRight.y + q.bottomLeft.y) / 2f),
            NormalizedPoint((q.bottomLeft.x + q.topLeft.x) / 2f, (q.bottomLeft.y + q.topLeft.y) / 2f)
        )
        val normHandles = normCorners + normEdges
        val tl = Offset(rect.left + q.topLeft.x * rect.width, rect.top + q.topLeft.y * rect.height)
        val tr = Offset(rect.left + q.topRight.x * rect.width, rect.top + q.topRight.y * rect.height)
        val br = Offset(rect.left + q.bottomRight.x * rect.width, rect.top + q.bottomRight.y * rect.height)
        val bl = Offset(rect.left + q.bottomLeft.x * rect.width, rect.top + q.bottomLeft.y * rect.height)

        // Subtle dark scrim outside the crop quad so the selected document stands out clearly
        val outerPath = Path().apply {
            addRect(androidx.compose.ui.geometry.Rect(rect.left, rect.top, rect.right, rect.bottom))
        }
        val quadPath = Path().apply {
            moveTo(tl.x, tl.y)
            lineTo(tr.x, tr.y)
            lineTo(br.x, br.y)
            lineTo(bl.x, bl.y)
            close()
        }
        val scrimPath = Path().apply {
            op(outerPath, quadPath, androidx.compose.ui.graphics.PathOperation.Difference)
        }
        drawPath(path = scrimPath, color = Color.Black.copy(alpha = 0.35f))

        drawPath(path = quadPath, color = primaryColor, style = Stroke(width = 5f))

        // Edge midpoint handles (pill bars aligned along each edge)
        val edgePairs = listOf(tl to tr, tr to br, br to bl, bl to tl)
        edgePairs.forEachIndexed { idx, (a, b) ->
            val mid = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f)
            val edgeLen = hypot(b.x - a.x, b.y - a.y)
            if (edgeLen > 56f) {
                val ux = (b.x - a.x) / edgeLen
                val uy = (b.y - a.y) / edgeLen
                val halfBar = minOf(22f, edgeLen * 0.22f)
                val p1 = Offset(mid.x - ux * halfBar, mid.y - uy * halfBar)
                val p2 = Offset(mid.x + ux * halfBar, mid.y + uy * halfBar)
                val isActive = activeHandle == 4 + idx
                drawLine(
                    color = Color.White,
                    start = p1,
                    end = p2,
                    strokeWidth = if (isActive) 18f else 14f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
                drawLine(
                    color = primaryColor,
                    start = p1,
                    end = p2,
                    strokeWidth = if (isActive) 11f else 8f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            }
        }

        val cornerOffsets = listOf(tl, tr, br, bl)
        cornerOffsets.forEachIndexed { idx, corner ->
            val isActive = activeHandle == idx
            drawCircle(
                color = Color.White,
                radius = if (isActive) 22f else 18f,
                center = corner
            )
            drawCircle(
                color = primaryColor,
                radius = if (isActive) 16f else 12f,
                center = corner
            )
        }

        // Precision magnifier loupe positioned away from finger while dragging a corner or edge
        val handle = activeHandle
        if (handle != null) {
            val activeNorm = normHandles[handle]
            val loupeCenterX = if (activeNorm.x < 0.5f) {
                size.width - loupeRadiusPx - loupeMarginPx
            } else {
                loupeRadiusPx + loupeMarginPx
            }
            val loupeCenterY = loupeRadiusPx + loupeMarginPx
            val loupeCenter = Offset(loupeCenterX, loupeCenterY)

            // Magnification is relative to the on-screen image, independent of source size.
            val zoom = if (fineAdjust) 7f else 4f
            val patchRadius = (loupeRadiusPx * bitmap.width / rect.width / zoom).roundToInt().coerceAtLeast(2)
            val patchSize = (patchRadius * 2).coerceAtLeast(1)
            val focusX = activeNorm.x * bitmap.width
            val focusY = activeNorm.y * bitmap.height

            // Keep focus point dead-center in the loupe even at extreme image edges/corners
            val windowLeft = focusX - patchRadius
            val windowTop = focusY - patchRadius
            val srcLeft = windowLeft.roundToInt().coerceIn(0, bitmap.width)
            val srcTop = windowTop.roundToInt().coerceIn(0, bitmap.height)
            val srcRight = (windowLeft + patchSize).roundToInt().coerceIn(srcLeft, bitmap.width)
            val srcBottom = (windowTop + patchSize).roundToInt().coerceIn(srcTop, bitmap.height)
            val srcW = srcRight - srcLeft
            val srcH = srcBottom - srcTop

            val loupeSizePx = loupeRadiusPx * 2f
            val loupeOriginX = loupeCenter.x - loupeRadiusPx
            val loupeOriginY = loupeCenter.y - loupeRadiusPx

            val circlePath = Path().apply {
                addOval(
                    androidx.compose.ui.geometry.Rect(
                        left = loupeOriginX,
                        top = loupeOriginY,
                        right = loupeCenter.x + loupeRadiusPx,
                        bottom = loupeCenter.y + loupeRadiusPx
                    )
                )
            }
            drawCircle(color = Color.Black.copy(alpha = 0.25f), radius = loupeRadiusPx + 6f, center = loupeCenter)
            clipPath(circlePath) {
                drawCircle(color = Color(0xFF1A1E26), radius = loupeRadiusPx, center = loupeCenter)
                if (srcW > 0 && srcH > 0) {
                    val scale = loupeSizePx / patchSize.toFloat()
                    val dstLeft = loupeOriginX + (srcLeft - windowLeft) * scale
                    val dstTop = loupeOriginY + (srcTop - windowTop) * scale
                    val dstW = (srcW * scale).roundToInt().coerceAtLeast(1)
                    val dstH = (srcH * scale).roundToInt().coerceAtLeast(1)
                    drawImage(
                        image = imageBitmap,
                        srcOffset = IntOffset(srcLeft, srcTop),
                        srcSize = IntSize(srcW, srcH),
                        dstOffset = IntOffset(dstLeft.roundToInt(), dstTop.roundToInt()),
                        dstSize = IntSize(dstW, dstH)
                    )
                }
                // Crosshair always centered inside loupe so extreme edges/corners are never clipped
                val markX = loupeCenter.x
                val markY = loupeCenter.y
                drawLine(Color.Black.copy(alpha = 0.55f), Offset(markX - 24f, markY), Offset(markX + 24f, markY), strokeWidth = 5f)
                drawLine(Color.Black.copy(alpha = 0.55f), Offset(markX, markY - 24f), Offset(markX, markY + 24f), strokeWidth = 5f)
                drawLine(primaryColor, Offset(markX - 22f, markY), Offset(markX + 22f, markY), strokeWidth = 2.5f)
                drawLine(primaryColor, Offset(markX, markY - 22f), Offset(markX, markY + 22f), strokeWidth = 2.5f)
                drawCircle(Color.White, radius = 6f, center = Offset(markX, markY))
                drawCircle(primaryColor, radius = 4f, center = Offset(markX, markY))
            }
            drawCircle(color = Color.White, radius = loupeRadiusPx, center = loupeCenter, style = Stroke(width = 6f))
            drawCircle(color = primaryColor, radius = loupeRadiusPx + 3f, center = loupeCenter, style = Stroke(width = 3f))
        }
    }
}

private fun pickDocument(bitmap: Bitmap, point: NormalizedPoint): DocumentQuad? {
    val scale = minOf(1f, 1024f / maxOf(bitmap.width, bitmap.height))
    val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
    val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
    val preview = Bitmap.createScaledBitmap(bitmap, w, h, true)
    val pixels = IntArray(w * h)
    preview.getPixels(pixels, 0, w, 0, 0, w, h)
    if (preview !== bitmap) preview.recycle()
    return com.doxiva.core.data.processing.DocumentQuadDetector.detectAt(pixels, w, h, point)
}
