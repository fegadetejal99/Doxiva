package com.doxiva.app.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.processing.DocumentImageProcessor
import com.doxiva.core.data.scan.CapturedPageDraft
import com.doxiva.core.data.scan.ImageSourceReader
import com.doxiva.core.data.scan.PdfPageImporter
import com.doxiva.core.model.ExportFileNaming
import com.doxiva.core.data.scan.ScanSessionManager
import com.doxiva.core.model.DocumentQuad
import com.doxiva.core.model.NormalizedPoint
import com.doxiva.core.ui.theme.DoxivaSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.abs

private enum class CaptureStep {
    CAMERA,
    REVIEW
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(
    sessionManager: ScanSessionManager,
    imageReader: ImageSourceReader,
    imageProcessor: DocumentImageProcessor,
    pdfPageImporter: PdfPageImporter,
    onClose: () -> Unit,
    onSaved: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by sessionManager.state.collectAsStateWithLifecycle()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var step by remember { mutableStateOf(CaptureStep.CAMERA) }
    var retakingPageId by remember { mutableStateOf<String?>(null) }
    var editingPageId by remember { mutableStateOf<String?>(null) }
    var duplicateWarningTitles by remember { mutableStateOf<List<String>?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var isCapturing by remember { mutableStateOf(false) }

    val sessionCacheDir = remember(context) {
        File(context.cacheDir, "scan_session").apply { mkdirs() }
    }

    DisposableEffect(Unit) {
        onDispose {
            sessionManager.reset()
            sessionCacheDir.listFiles()?.forEach { it.delete() }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        if (!granted) {
            cameraError = "Camera permission was denied. Grant permission or import images from your gallery."
        } else {
            cameraError = null
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val imageDrafts = mutableListOf<CapturedPageDraft>()
                val pdfDrafts = mutableListOf<CapturedPageDraft>()
                val errors = mutableListOf<String>()

                for (uri in uris) {
                    val mime = context.contentResolver.getType(uri)
                    if (ExportFileNaming.isPdfMimeType(mime, uri.lastPathSegment)) {
                        when (val pdfRes = pdfPageImporter.importPdfPages(uri, sessionCacheDir)) {
                            is AppResult.Success -> {
                                if (sessionManager.state.value.title.isBlank()) {
                                    val rawName = uri.lastPathSegment
                                        ?.substringAfterLast('/')
                                        ?.substringBeforeLast('.')
                                        ?.replace('_', ' ')
                                        ?.trim()
                                    if (!rawName.isNullOrBlank()) {
                                        sessionManager.setTitle(rawName)
                                    }
                                }
                                pdfRes.data.forEach { pageFile ->
                                    pdfDrafts.add(
                                        CapturedPageDraft(
                                            sourceUri = Uri.fromFile(pageFile).toString(),
                                            extension = "jpg"
                                        )
                                    )
                                }
                            }
                            is AppResult.Error -> errors.add(pdfRes.error.message)
                        }
                    } else {
                        imageDrafts.add(CapturedPageDraft(sourceUri = uri.toString()))
                    }
                }

                val allNew = imageDrafts + pdfDrafts
                if (allNew.isNotEmpty()) {
                    sessionManager.addPages(allNew)
                    step = CaptureStep.REVIEW
                }
                if (errors.isNotEmpty()) {
                    cameraError = errors.first()
                }
            }
        }
    }

    val openGallery: () -> Unit = {
        importLauncher.launch(arrayOf("image/*"))
    }
    val openPdfPicker: () -> Unit = {
        importLauncher.launch(arrayOf("application/pdf"))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = {
                    Text(
                        when {
                            retakingPageId != null -> "Retake Page"
                            step == CaptureStep.CAMERA -> "Scan Document"
                            else -> "Review (${state.pages.size} ${if (state.pages.size == 1) "page" else "pages"})"
                        }
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (step == CaptureStep.REVIEW && retakingPageId == null) {
                            step = CaptureStep.CAMERA
                        } else {
                            onClose()
                        }
                    }) {
                        Icon(
                            imageVector = if (step == CaptureStep.REVIEW && retakingPageId == null) {
                                Icons.AutoMirrored.Outlined.ArrowBack
                            } else {
                                Icons.Outlined.Close
                            },
                            contentDescription = "Back"
                        )
                    }
                },
                actions = {
                    if (step == CaptureStep.CAMERA && state.pages.isNotEmpty()) {
                        FilledTonalButton(
                            onClick = {
                                retakingPageId = null
                                step = CaptureStep.REVIEW
                            },
                            modifier = Modifier.padding(end = DoxivaSpacing.sm)
                        ) {
                            Text("Review (${state.pages.size})")
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (step) {
                CaptureStep.CAMERA -> {
                    CameraCaptureStep(
                        hasPermission = hasCameraPermission,
                        cameraError = cameraError,
                        isCapturing = isCapturing,
                        pageCount = state.pages.size,
                        sessionCacheDir = sessionCacheDir,
                        onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                        onOpenGallery = openGallery,
                        onOpenPdfPicker = openPdfPicker,
                        onCaptureStarted = { isCapturing = true },
                        onCaptureSuccess = { file ->
                            isCapturing = false
                            cameraError = null
                            val uriString = Uri.fromFile(file).toString()
                            val targetRetake = retakingPageId
                            if (targetRetake != null) {
                                sessionManager.replacePage(targetRetake, uriString)
                                scope.launch { sessionManager.autoDetectBoundaries(targetRetake) }
                                retakingPageId = null
                                step = CaptureStep.REVIEW
                                editingPageId = targetRetake
                            } else {
                                val draft = CapturedPageDraft(sourceUri = uriString, extension = "jpg")
                                sessionManager.addPage(draft)
                                scope.launch { sessionManager.autoDetectBoundaries(draft.id) }
                                step = CaptureStep.REVIEW
                                editingPageId = draft.id
                            }
                        },
                        onCaptureError = { message ->
                            isCapturing = false
                            cameraError = message
                        },
                        onFinishCapturing = {
                            if (state.pages.isNotEmpty()) {
                                retakingPageId = null
                                step = CaptureStep.REVIEW
                            }
                        }
                    )
                }

                CaptureStep.REVIEW -> {
                    ReviewPagesStep(
                        pages = state.pages,
                        title = state.title,
                        isSaving = state.isSaving,
                        errorMessage = state.errorMessage,
                        onTitleChange = sessionManager::setTitle,
                        onMoveLeft = { index -> sessionManager.movePage(index, index - 1) },
                        onMoveRight = { index -> sessionManager.movePage(index, index + 1) },
                        onRetakePage = { pageId ->
                            retakingPageId = pageId
                            step = CaptureStep.CAMERA
                        },
                        onRotatePage = { pageId -> sessionManager.rotatePage(pageId) },
                        onDuplicatePage = { pageId -> sessionManager.duplicatePage(pageId) },
                        onEnhancePage = { pageId -> editingPageId = pageId },
                        onRemovePage = { pageId ->
                            sessionManager.removePage(pageId)
                            if (sessionManager.state.value.pages.isEmpty()) {
                                step = CaptureStep.CAMERA
                            }
                        },
                        onAddFromCamera = {
                            retakingPageId = null
                            step = CaptureStep.CAMERA
                        },
                        onAddFromGallery = openGallery,
                        onSave = {
                            scope.launch {
                                val dups = sessionManager.findPossibleDuplicates()
                                if (dups.isNotEmpty()) {
                                    duplicateWarningTitles = dups.map { it.title }
                                } else {
                                    val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
                                    val result = sessionManager.saveSession(defaultTitle = "Scan $timestamp")
                                    if (result is AppResult.Success) {
                                        sessionCacheDir.listFiles()?.forEach { it.delete() }
                                        onSaved()
                                    }
                                }
                            }
                        }
                    )
                }
            }
        }
    }

    val pageBeingEdited = state.pages.firstOrNull { it.id == editingPageId }
    if (pageBeingEdited != null) {
        PageEnhanceEditor(
            page = pageBeingEdited,
            imageReader = imageReader,
            imageProcessor = imageProcessor,
            onApplyToPage = { updatedSettings ->
                sessionManager.updatePageProcessing(pageBeingEdited.id, updatedSettings)
                editingPageId = null
            },
            onApplyToAll = { updatedSettings ->
                sessionManager.applyProcessingToAll(updatedSettings, sourcePageId = pageBeingEdited.id)
                editingPageId = null
            },
            onDismiss = { editingPageId = null }
        )
    }

    duplicateWarningTitles?.let { titles ->
        AlertDialog(
            onDismissRequest = { duplicateWarningTitles = null },
            title = { Text("Possible Duplicate Document") },
            text = {
                Text("A document with identical content already exists (${titles.joinToString(", ")}). Save anyway?")
            },
            confirmButton = {
                FilledTonalButton(onClick = {
                    duplicateWarningTitles = null
                    scope.launch {
                        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
                        val result = sessionManager.saveSession(defaultTitle = "Scan $timestamp")
                        if (result is AppResult.Success) {
                            sessionCacheDir.listFiles()?.forEach { it.delete() }
                            onSaved()
                        }
                    }
                }) { Text("Save Anyway") }
            },
            dismissButton = {
                OutlinedButton(onClick = { duplicateWarningTitles = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun CameraCaptureStep(
    hasPermission: Boolean,
    cameraError: String?,
    isCapturing: Boolean,
    pageCount: Int,
    sessionCacheDir: File,
    onRequestPermission: () -> Unit,
    onOpenGallery: () -> Unit,
    onOpenPdfPicker: () -> Unit,
    onCaptureStarted: () -> Unit,
    onCaptureSuccess: (File) -> Unit,
    onCaptureError: (String) -> Unit,
    onFinishCapturing: () -> Unit
) {
    if (!hasPermission) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(DoxivaSpacing.lg),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Outlined.CameraAlt,
                contentDescription = null,
                modifier = Modifier.size(56.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(DoxivaSpacing.md))
            Text(
                text = "Camera Access Required",
                style = MaterialTheme.typography.headlineMedium
            )
            Spacer(modifier = Modifier.height(DoxivaSpacing.sm))
            Text(
                text = cameraError ?: "Allow camera access to scan documents, or import existing images from your gallery.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(DoxivaSpacing.lg))
            Button(
                onClick = onRequestPermission,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Grant Camera Permission")
            }
            Spacer(modifier = Modifier.height(DoxivaSpacing.sm))
            OutlinedButton(
                onClick = onOpenGallery,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.PhotoLibrary, contentDescription = null)
                Spacer(modifier = Modifier.width(DoxivaSpacing.sm))
                Text("Import from Gallery")
            }
            Spacer(modifier = Modifier.height(DoxivaSpacing.sm))
            OutlinedButton(
                onClick = onOpenPdfPicker,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.PictureAsPdf, contentDescription = null)
                Spacer(modifier = Modifier.width(DoxivaSpacing.sm))
                Text("Import PDF Document")
            }
        }
        return
    }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestIsCapturing by rememberUpdatedState(isCapturing)

    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .build()
    }

    val triggerCapture: () -> Unit = {
        if (!latestIsCapturing) {
            onCaptureStarted()
            val outputFile = File(sessionCacheDir, "${UUID.randomUUID()}.jpg")
            val outputOptions = ImageCapture.OutputFileOptions.Builder(outputFile).build()
            imageCapture.takePicture(
                outputOptions,
                ContextCompat.getMainExecutor(context),
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                        onCaptureSuccess(outputFile)
                    }

                    override fun onError(exception: ImageCaptureException) {
                        onCaptureError(exception.message ?: "Capture failed")
                    }
                }
            )
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val previewView = PreviewView(ctx)
                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                cameraProviderFuture.addListener({
                    runCatching {
                        val cameraProvider = cameraProviderFuture.get()
                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }
                        cameraProvider.unbindAll()
                        cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            imageCapture
                        )
                    }.onFailure { err ->
                        onCaptureError(err.message ?: "Unable to start camera")
                    }
                }, ContextCompat.getMainExecutor(ctx))
                previewView
            }
        )

        if (cameraError != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(DoxivaSpacing.md),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = cameraError,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(DoxivaSpacing.md)
                )
            }
        }

        // Bottom camera controls (true-centered shutter button)
        Surface(
            color = Color(0xCC0A0E16),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DoxivaSpacing.md, vertical = DoxivaSpacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onOpenGallery)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PhotoLibrary,
                                contentDescription = "Import images",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                            Text(
                                text = "Gallery",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.9f),
                                maxLines = 1
                            )
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onOpenPdfPicker)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PictureAsPdf,
                                contentDescription = "Import PDF",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                            Text(
                                text = "PDF",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.9f),
                                maxLines = 1
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .border(3.dp, Color.White, CircleShape)
                        .padding(5.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = if (isCapturing) 0.5f else 1f))
                        .clickable(enabled = !isCapturing) { triggerCapture() },
                    contentAlignment = Alignment.Center
                ) {
                    if (isCapturing) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp
                        )
                    }
                }

                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    if (pageCount > 0) {
                        FilledTonalButton(
                            onClick = onFinishCapturing,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Text("Done ($pageCount)", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewPagesStep(
    pages: List<CapturedPageDraft>,
    title: String,
    isSaving: Boolean,
    errorMessage: String?,
    onTitleChange: (String) -> Unit,
    onMoveLeft: (Int) -> Unit,
    onMoveRight: (Int) -> Unit,
    onRetakePage: (String) -> Unit,
    onRotatePage: (String) -> Unit,
    onDuplicatePage: (String) -> Unit,
    onEnhancePage: (String) -> Unit,
    onRemovePage: (String) -> Unit,
    onAddFromCamera: () -> Unit,
    onAddFromGallery: () -> Unit,
    onSave: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(DoxivaSpacing.md),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            OutlinedTextField(
                value = title,
                onValueChange = onTitleChange,
                label = { Text("Document name") },
                placeholder = { Text("Leave blank for timestamp name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(DoxivaSpacing.md))

            if (errorMessage != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorMessage,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(DoxivaSpacing.sm)
                    )
                }
                Spacer(modifier = Modifier.height(DoxivaSpacing.sm))
            }

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.md),
                contentPadding = PaddingValues(vertical = DoxivaSpacing.sm)
            ) {
                itemsIndexed(pages, key = { _, page -> page.id }) { index, page ->
                    PagePreviewCard(
                        page = page,
                        pageNumber = index + 1,
                        canMoveLeft = index > 0,
                        canMoveRight = index < pages.lastIndex,
                        onMoveLeft = { onMoveLeft(index) },
                        onMoveRight = { onMoveRight(index) },
                        onRetake = { onRetakePage(page.id) },
                        onRotate = { onRotatePage(page.id) },
                        onDuplicate = { onDuplicatePage(page.id) },
                        onEnhance = { onEnhancePage(page.id) },
                        onDelete = { onRemovePage(page.id) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(DoxivaSpacing.md))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.sm)
            ) {
                OutlinedButton(
                    onClick = onAddFromCamera,
                    enabled = !isSaving,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.AddAPhoto, contentDescription = null)
                    Spacer(modifier = Modifier.width(DoxivaSpacing.xs))
                    Text("Add Scan")
                }
                OutlinedButton(
                    onClick = onAddFromGallery,
                    enabled = !isSaving,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.PhotoLibrary, contentDescription = null)
                    Spacer(modifier = Modifier.width(DoxivaSpacing.xs))
                    Text("Add Photos")
                }
            }
        }

        Button(
            onClick = onSave,
            enabled = !isSaving && pages.isNotEmpty(),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            shape = RoundedCornerShape(14.dp)
        ) {
            if (isSaving) {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp
                )
                Spacer(modifier = Modifier.width(DoxivaSpacing.sm))
                Text("Saving...")
            } else {
                Text("Save Document (${pages.size} ${if (pages.size == 1) "page" else "pages"})")
            }
        }
    }
}

@Composable
private fun PagePreviewCard(
    page: CapturedPageDraft,
    pageNumber: Int,
    canMoveLeft: Boolean,
    canMoveRight: Boolean,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onRetake: () -> Unit,
    onRotate: () -> Unit,
    onDuplicate: () -> Unit,
    onEnhance: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, page.sourceUri) {
        value = loadDownsampledBitmap(context, page.sourceUri, maxDim = 480)
    }

    Card(
        modifier = Modifier
            .width(210.dp)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outline,
                shape = RoundedCornerShape(14.dp)
            ),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(DoxivaSpacing.sm)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(onClick = onEnhance),
                contentAlignment = Alignment.Center
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap!!.asImageBitmap(),
                        contentDescription = "Page $pageNumber",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }

                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                ) {
                    Text(
                        text = "Page $pageNumber",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(DoxivaSpacing.xs))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = onMoveLeft, enabled = canMoveLeft) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Move left")
                }
                IconButton(onClick = onRetake) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Retake page")
                }
                IconButton(onClick = onRotate) {
                    Icon(Icons.AutoMirrored.Outlined.RotateRight, contentDescription = "Rotate page")
                }
                IconButton(onClick = onDuplicate) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Duplicate page")
                }
                IconButton(onClick = onEnhance) {
                    Icon(Icons.Outlined.AutoFixHigh, contentDescription = "Enhance & crop")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Outlined.Delete, contentDescription = "Delete page")
                }
                IconButton(onClick = onMoveRight, enabled = canMoveRight) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = "Move right")
                }
            }
        }
    }
}

private suspend fun loadDownsampledBitmap(
    context: Context,
    sourceUri: String,
    maxDim: Int
): Bitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val uri = Uri.parse(sourceUri)
        val openStream: () -> java.io.InputStream? = {
            if (uri.scheme == "file" || uri.scheme == null) {
                File(uri.path ?: sourceUri).takeIf { it.exists() }?.inputStream()
            } else {
                context.contentResolver.openInputStream(uri)
            }
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openStream()?.use { BitmapFactory.decodeStream(it, null, bounds) }

        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxDim * 2 || bounds.outHeight / sampleSize > maxDim * 2) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        openStream()?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
    }.getOrNull()
}

private fun detectLiveQuadFromImageProxy(image: ImageProxy): DocumentQuad? {
    val plane = image.planes.firstOrNull() ?: return null
    val w = image.width
    val h = image.height
    if (w < 64 || h < 64) return null

    val buffer = plane.buffer
    val rowStride = plane.rowStride
    val stepX = (w / 48).coerceAtLeast(2)
    val stepY = (h / 48).coerceAtLeast(2)
    val gw = w / stepX
    val gh = h / stepY
    if (gw < 16 || gh < 16) return null

    val colEnergy = LongArray(gw)
    val rowEnergy = LongArray(gh)
    for (gy in 1 until gh - 1) {
        val y = gy * stepY
        for (gx in 1 until gw - 1) {
            val x = gx * stepX
            val c = buffer.get(y * rowStride + x).toInt() and 0xFF
            val r = buffer.get(y * rowStride + (x + stepX)).toInt() and 0xFF
            val d = buffer.get((y + stepY) * rowStride + x).toInt() and 0xFF
            val mag = abs(c - r) + abs(c - d)
            if (mag > 22) {
                colEnergy[gx] += mag.toLong()
                rowEnergy[gy] += mag.toLong()
            }
        }
    }

    val left = (colEnergy.slice(1..gw / 3).withIndex().maxByOrNull { it.value }?.index?.plus(1)?.toFloat()?.div(gw) ?: 0.08f)
        .coerceIn(0.04f, 0.35f)
    val right = (colEnergy.slice((2 * gw) / 3 until gw - 1).withIndex().maxByOrNull { it.value }?.index?.plus((2 * gw) / 3)?.toFloat()?.div(gw) ?: 0.92f)
        .coerceIn(0.65f, 0.96f)
    val top = (rowEnergy.slice(1..gh / 3).withIndex().maxByOrNull { it.value }?.index?.plus(1)?.toFloat()?.div(gh) ?: 0.08f)
        .coerceIn(0.04f, 0.35f)
    val bottom = (rowEnergy.slice((2 * gh) / 3 until gh - 1).withIndex().maxByOrNull { it.value }?.index?.plus((2 * gh) / 3)?.toFloat()?.div(gh) ?: 0.92f)
        .coerceIn(0.65f, 0.96f)

    return DocumentQuad(
        topLeft = NormalizedPoint(left, top),
        topRight = NormalizedPoint(right, top),
        bottomRight = NormalizedPoint(right, bottom),
        bottomLeft = NormalizedPoint(left, bottom)
    )
}

private fun isQuadStable(a: DocumentQuad, b: DocumentQuad, tolerance: Float = 0.03f): Boolean =
    abs(a.topLeft.x - b.topLeft.x) < tolerance &&
        abs(a.topLeft.y - b.topLeft.y) < tolerance &&
        abs(a.bottomRight.x - b.bottomRight.x) < tolerance &&
        abs(a.bottomRight.y - b.bottomRight.y) < tolerance
