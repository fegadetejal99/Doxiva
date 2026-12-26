package com.doxiva.app.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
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
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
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
import kotlin.math.abs

private enum class CaptureStep {
    CAMERA,
    REVIEW
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScanScreen(
    session: com.doxiva.app.navigation.ScanDraft,
    sessionManager: ScanSessionManager,
    imageReader: ImageSourceReader,
    imageProcessor: DocumentImageProcessor,
    pdfPageImporter: PdfPageImporter,
    targetFolderId: String? = null,
    appendMode: Boolean = false,
    onAppendPages: (suspend (List<CapturedPageDraft>) -> AppResult<Unit>)? = null,
    onClose: () -> Unit,
    sessionCacheDir: File,
    folderName: String,
    onSaved: (String?, Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by sessionManager.state.collectAsStateWithLifecycle()
    val options = remember { context.getSharedPreferences("workflow", Context.MODE_PRIVATE) }
    val reviewCrops = options.getBoolean("reviewCrops", false)
    val automaticCrop = options.getBoolean("automaticCrop", true)
    val mode = com.doxiva.core.model.EnhancementMode.entries.firstOrNull {
        it.name == options.getString("defaultFilter", null)
    } ?: com.doxiva.core.model.EnhancementMode.AUTO_ENHANCE
    val detecting = session.detecting
    fun detect(id: String) { if (automaticCrop) session.detect(id) }
    fun save(checkDuplicates: Boolean) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        session.save("${options.getString("prefix", "Scan")} $stamp", targetFolderId,
            checkDuplicates, if (appendMode) onAppendPages else null)
    }
    LaunchedEffect(session.completed) {
        session.completed?.let { (id, share) ->
            withContext(Dispatchers.Main.immediate) { onSaved(id, share) }
        }
    }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var step by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(if (state.pages.isEmpty()) CaptureStep.CAMERA else CaptureStep.REVIEW) }
    var retakingPageId by remember { mutableStateOf<String?>(null) }
    var editingPageId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var reviewQueuePageIds by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    val isAppending = session.saving
    var isCapturing by remember { mutableStateOf(false) }
    var isIdCardMode by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var idCardLayout by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(IdCardLayout.STACKED_VERTICAL) }
    var idCardFrontFile by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<File?>(null) }
    var idCardPendingPair by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Pair<File, File>?>(null) }
    var idCardEditingDraft by session.idCardDraft
    var idCardEditingIsBack by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var isImporting by remember { mutableStateOf(false) }
    var importProgressText by remember { mutableStateOf<String?>(null) }
    var isProcessingIdCard by remember { mutableStateOf(false) }
    var showDiscardConfirm by remember { mutableStateOf(false) }

    val requestClose: () -> Unit = {
        if (state.pages.isNotEmpty() || idCardFrontFile != null) {
            showDiscardConfirm = true
        } else {
            onClose()
        }
    }

    BackHandler {
        when {
            isAppending || state.isSaving || isProcessingIdCard || isImporting -> Unit
            idCardPendingPair != null -> {
                idCardPendingPair?.first?.delete()
                idCardPendingPair?.second?.delete()
                idCardPendingPair = null
            }
            idCardEditingDraft != null -> idCardEditingDraft = null
            editingPageId != null -> editingPageId = null
            step == CaptureStep.REVIEW && retakingPageId == null -> step = CaptureStep.CAMERA
            else -> requestClose()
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
                isImporting = true
                importProgressText = "Preparing import…"
                val imageDrafts = mutableListOf<CapturedPageDraft>()
                val pdfDrafts = mutableListOf<CapturedPageDraft>()
                val errors = mutableListOf<String>()

                for (uri in uris) {
                    val mime = context.contentResolver.getType(uri)
                    if (ExportFileNaming.isPdfMimeType(mime, uri.lastPathSegment)) {
                        when (
                            val pdfRes = pdfPageImporter.importPdfPages(
                                pdfUri = uri,
                                outputDir = sessionCacheDir,
                                onProgress = { current, total ->
                                    importProgressText = "Importing page $current of $total…"
                                }
                            )
                        ) {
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
                if (isIdCardMode && imageDrafts.size == 1 && pdfDrafts.isEmpty() && retakingPageId == null) {
                    idCardEditingIsBack = idCardFrontFile != null
                    idCardEditingDraft = imageDrafts.first()
                } else if (allNew.isNotEmpty()) {
                    sessionManager.addPages(allNew)
                    step = CaptureStep.REVIEW
                    imageDrafts.forEach { detect(it.id) }
                    if (reviewCrops && imageDrafts.isNotEmpty()) {
                        reviewQueuePageIds = imageDrafts.map { it.id }
                        editingPageId = reviewQueuePageIds.first()
                    }
                }
                if (errors.isNotEmpty()) {
                    cameraError = errors.first()
                }
                isImporting = false
                importProgressText = null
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
                            step == CaptureStep.CAMERA && isIdCardMode && idCardFrontFile == null -> "ID Card • Front"
                            step == CaptureStep.CAMERA && isIdCardMode -> "ID Card • Back"
                            step == CaptureStep.CAMERA && appendMode -> "Add Pages"
                            step == CaptureStep.CAMERA -> "Scan • $folderName"
                            else -> "Review (${state.pages.size} ${if (state.pages.size == 1) "page" else "pages"})"
                        }
                    )
                },
                navigationIcon = {
                    IconButton(enabled = !isAppending && !state.isSaving && !isImporting && !isProcessingIdCard, onClick = {
                        if (step == CaptureStep.REVIEW && retakingPageId == null) {
                            step = CaptureStep.CAMERA
                        } else {
                            requestClose()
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
                    if (step == CaptureStep.CAMERA && state.pages.isNotEmpty() && !isIdCardMode) {
                        FilledTonalButton(
                            onClick = {
                                retakingPageId = null
                                step = CaptureStep.REVIEW
                                if (reviewCrops) {
                                    reviewQueuePageIds = state.pages.map { it.id }
                                    editingPageId = reviewQueuePageIds.first()
                                }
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
                        lastCapturedUri = state.pages.lastOrNull()?.sourceUri,
                        isIdCardMode = isIdCardMode,
                        idCardStepLabel = if (idCardFrontFile == null) "Capture Front" else "Capture Back",
                        sessionCacheDir = sessionCacheDir,
                        onToggleIdCardMode = {
                            isIdCardMode = !isIdCardMode
                            idCardFrontFile = null
                        },
                        onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                        onOpenGallery = openGallery,
                        onOpenPdfPicker = openPdfPicker,
                        onCaptureStarted = { isCapturing = true },
                        onCaptureSuccess = { file ->
                            isCapturing = false
                            cameraError = null
                            if (isIdCardMode && retakingPageId == null) {
                                idCardEditingIsBack = idCardFrontFile != null
                                val guideQuad = computeIdCardGuideQuad(file)
                                val draft = CapturedPageDraft(
                                    sourceUri = Uri.fromFile(file).toString(),
                                    extension = "jpg",
                                    processingSettings = com.doxiva.core.model.ImageProcessingSettings(
                                        cropQuad = guideQuad
                                    )
                                )
                                idCardEditingDraft = draft
                                // Refine edges inside the guide box; keep guideQuad if detection falls back or balloons outward.
                                scope.launch {
                                    val bytesRes = imageReader.readOriginalBytes(draft.sourceUri)
                                    if (bytesRes is AppResult.Success) {
                                        val snapped = detectIdCardQuadInGuide(
                                            bytes = bytesRes.data.bytes,
                                            guideQuad = guideQuad,
                                            imageProcessor = imageProcessor
                                        )
                                        val current = idCardEditingDraft
                                        if (current != null && current.id == draft.id && snapped != null) {
                                            idCardEditingDraft = current.copy(
                                                processingSettings = current.processingSettings.copy(cropQuad = snapped)
                                            )
                                        }
                                    }
                                }
                                return@CameraCaptureStep
                            }
                            val uriString = Uri.fromFile(file).toString()
                            val targetRetake = retakingPageId
                            if (targetRetake != null) {
                                sessionManager.replacePage(targetRetake, uriString)
                                detect(targetRetake)
                                retakingPageId = null
                                step = CaptureStep.REVIEW
                                editingPageId = targetRetake
                            } else {
                                val draft = CapturedPageDraft(sourceUri = uriString, extension = "jpg",
                                    processingSettings = com.doxiva.core.model.ImageProcessingSettings(mode = mode))
                                sessionManager.addPage(draft)
                                detect(draft.id)
                                // Stay on camera so users can capture all pages rapidly, then review/crop together.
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
                                if (reviewCrops) {
                                    reviewQueuePageIds = state.pages.map { it.id }
                                    editingPageId = state.pages.first().id
                                }
                            }
                        }
                    )
                }

                CaptureStep.REVIEW -> {
                    ReviewPagesStep(
                        pages = state.pages,
                        title = state.title,
                        isSaving = state.isSaving || isAppending,
                        detecting = detecting.isNotEmpty(),
                        folderName = folderName,
                        onMove = sessionManager::movePage,
                        errorMessage = session.error ?: state.errorMessage,
                        appendMode = appendMode,
                        imageReader = imageReader,
                        imageProcessor = imageProcessor,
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
                        onAddFromPdf = openPdfPicker,
                        reviewIds = session.needsReview,
                        onSave = { share ->
                            session.share = share
                            save(checkDuplicates = true)
                        }
                    )
                }
            }
        }
    }

    if (session.saving) {
        androidx.compose.ui.window.Dialog(onDismissRequest = {}) {
            Surface(shape = MaterialTheme.shapes.large) {
                Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Spacer(Modifier.width(16.dp))
                    Text("Saving pages…")
                }
            }
        }
    }
    val activeIdDraft = idCardEditingDraft
    if (activeIdDraft != null) {
        val isBack = idCardEditingIsBack
        val handleIdCardApply: (com.doxiva.core.model.ImageProcessingSettings) -> Unit = { updatedSettings ->
            idCardEditingDraft = null
            scope.launch {
                isProcessingIdCard = true
                val rawRes = imageReader.readOriginalBytes(activeIdDraft.sourceUri)
                if (rawRes !is AppResult.Success) {
                    isProcessingIdCard = false
                    cameraError = "Unable to read captured card image"
                    return@launch
                }
                val processedBytes = if (!updatedSettings.isIdentity) {
                    (imageProcessor.processImage(rawRes.data.bytes, updatedSettings) as? AppResult.Success)
                        ?.data?.bytes ?: rawRes.data.bytes
                } else {
                    rawRes.data.bytes
                }
                val sideFile = File(sessionCacheDir, "id_side_${UUID.randomUUID()}.jpg")
                withContext(Dispatchers.IO) { sideFile.writeBytes(processedBytes) }

                if (!isBack) {
                    idCardFrontFile = sideFile
                } else {
                    val front = idCardFrontFile
                    idCardFrontFile = null
                    isIdCardMode = false
                    if (front != null) {
                        // Show post-scan layout picker so user can preview & switch
                        // Top / Bottom, Side by Side, or 2 Pages (and swap sides) before saving.
                        idCardPendingPair = Pair(front, sideFile)
                    } else {
                        sideFile.delete()
                    }
                }
                isProcessingIdCard = false
            }
        }
        PageEnhanceEditor(
            page = activeIdDraft,
            imageReader = imageReader,
            imageProcessor = imageProcessor,
            initialCropMode = true,
            onApplyToPage = handleIdCardApply,
            onApplyToAll = handleIdCardApply,
            onDismiss = { idCardEditingDraft = null }
        )
    }

    val pendingPair = idCardPendingPair
    if (pendingPair != null) {
        IdCardLayoutPreviewDialog(
            frontFile = pendingPair.first,
            backFile = pendingPair.second,
            layout = idCardLayout,
            cacheDir = sessionCacheDir,
            onLayoutChange = { idCardLayout = it },
            onSwapSides = { idCardPendingPair = Pair(pendingPair.second, pendingPair.first) },
            onConfirm = { chosenLayout, frontRot, backRot ->
                val front = pendingPair.first
                val back = pendingPair.second
                idCardPendingPair = null
                scope.launch {
                    isProcessingIdCard = true
                    val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                    if (sessionManager.state.value.title.isBlank()) {
                        sessionManager.setTitle("ID Card $today")
                    }
                    if (chosenLayout == IdCardLayout.SEPARATE_PAGES) {
                        val finalFront = rotateFileIfNeeded(front, frontRot, sessionCacheDir)
                        val finalBack = rotateFileIfNeeded(back, backRot, sessionCacheDir)
                        sessionManager.addPage(
                            CapturedPageDraft(sourceUri = Uri.fromFile(finalFront).toString(), extension = "jpg")
                        )
                        sessionManager.addPage(
                            CapturedPageDraft(sourceUri = Uri.fromFile(finalBack).toString(), extension = "jpg")
                        )
                        step = CaptureStep.REVIEW
                    } else {
                        val combined = combineIdCardFrontBack(
                            front, back, sessionCacheDir, chosenLayout,
                            frontRotationDegrees = frontRot,
                            backRotationDegrees = backRot
                        )
                        front.delete()
                        back.delete()
                        if (combined != null) {
                            sessionManager.addPage(
                                CapturedPageDraft(sourceUri = Uri.fromFile(combined).toString(), extension = "jpg")
                            )
                            step = CaptureStep.REVIEW
                        } else {
                            cameraError = "Failed to combine ID card sides"
                        }
                    }
                    isProcessingIdCard = false
                }
            },
            onDismiss = {
                pendingPair.first.delete()
                pendingPair.second.delete()
                idCardPendingPair = null
            }
        )
    }

    val pageBeingEdited = state.pages.firstOrNull { it.id == editingPageId }
    if (pageBeingEdited != null) {
        val queueIdx = reviewQueuePageIds.indexOf(pageBeingEdited.id)
        val inBatchQueue = queueIdx >= 0 && reviewQueuePageIds.size > 1
        val hasNextInQueue = inBatchQueue && queueIdx < reviewQueuePageIds.lastIndex
        val titleSuffix = if (inBatchQueue) "(${queueIdx + 1}/${reviewQueuePageIds.size})" else null
        val applyLabel = when {
            hasNextInQueue -> "Next"
            inBatchQueue -> "Done"
            else -> "Apply"
        }
        PageEnhanceEditor(
            page = pageBeingEdited,
            imageReader = imageReader,
            imageProcessor = imageProcessor,
            initialCropMode = true,
            allowApplyAll = state.pages.size > 1,
            titleSuffix = titleSuffix,
            applyButtonLabel = applyLabel,
            onApplyToPage = { updatedSettings ->
                session.needsReview.remove(pageBeingEdited.id)
                sessionManager.updatePageProcessing(pageBeingEdited.id, updatedSettings)
                if (hasNextInQueue) {
                    editingPageId = reviewQueuePageIds[queueIdx + 1]
                } else {
                    reviewQueuePageIds = emptyList()
                    editingPageId = null
                }
            },
            onApplyToAll = { updatedSettings ->
                sessionManager.applyProcessingToAll(updatedSettings, sourcePageId = pageBeingEdited.id)
                reviewQueuePageIds = emptyList()
                editingPageId = null
            },
            onDismiss = {
                reviewQueuePageIds = emptyList()
                editingPageId = null
            }
        )
    }

    if (isImporting) {
        androidx.compose.ui.window.Dialog(onDismissRequest = {}) {
            Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
                Column(
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator()
                    Text(
                        text = importProgressText ?: "Importing…",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }

    if (isProcessingIdCard) {
        androidx.compose.ui.window.Dialog(onDismissRequest = {}) {
            Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
                Column(
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator()
                    Text(
                        text = if (idCardFrontFile == null) "Processing front…" else "Combining front & back…",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }

    if (showDiscardConfirm) {
        val count = state.pages.size + if (idCardFrontFile != null) 1 else 0
        AlertDialog(
            onDismissRequest = { showDiscardConfirm = false },
            title = { Text("Discard unsaved scan?") },
            text = {
                Text("You have $count unsaved ${if (count == 1) "page" else "pages"}. Leaving now will discard them.")
            },
            confirmButton = {
                FilledTonalButton(onClick = {
                    showDiscardConfirm = false
                    onClose()
                }) { Text("Discard") }
            },
            dismissButton = {
                OutlinedButton(onClick = { showDiscardConfirm = false }) { Text("Keep Editing") }
            }
        )
    }

    session.duplicates?.let { titles ->
        AlertDialog(
            onDismissRequest = { session.duplicates = null },
            title = { Text("Possible Duplicate Document") },
            text = {
                Text("A document with identical content already exists (${titles.joinToString(", ")}). Save anyway?")
            },
            confirmButton = {
                FilledTonalButton(onClick = {
                    session.duplicates = null
                    save(checkDuplicates = false)
                }) { Text("Save Anyway") }
            },
            dismissButton = {
                OutlinedButton(onClick = { session.duplicates = null }) { Text("Cancel") }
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
    lastCapturedUri: String?,
    isIdCardMode: Boolean,
    idCardStepLabel: String,
    sessionCacheDir: File,
    onToggleIdCardMode: () -> Unit,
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

        if (isIdCardMode) {
            // Subtle card-shaped guide frame + step label so users know which side to capture
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.Black.copy(alpha = 0.65f)
                ) {
                    Text(
                        text = if (idCardStepLabel.contains("Front")) "Step 1/2: Capture Front" else "Step 2/2: Capture Back",
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.586f) // Standard ISO/IEC 7810 ID-1 card ratio
                        .border(2.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(14.dp))
                )
            }
        }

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
                    if (pageCount > 0 && !isIdCardMode) {
                        val lastThumb by produceState<Bitmap?>(initialValue = null, lastCapturedUri) {
                            val uriStr = lastCapturedUri ?: return@produceState
                            value = withContext(Dispatchers.IO) {
                                runCatching {
                                    val path = Uri.parse(uriStr).path ?: return@runCatching null
                                    val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
                                    BitmapFactory.decodeFile(path, opts)
                                }.getOrNull()
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = onFinishCapturing)
                                .padding(2.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 40.dp, height = 48.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(8.dp))
                                        .border(1.5.dp, Color.White, RoundedCornerShape(8.dp))
                                        .background(Color.White.copy(alpha = 0.2f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (lastThumb != null) {
                                        Image(
                                            bitmap = lastThumb!!.asImageBitmap(),
                                            contentDescription = "Last captured page",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                }
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(18.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = pageCount.toString(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                            FilledTonalButton(
                                onClick = onFinishCapturing,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier.height(36.dp)
                            ) {
                                Text("Review", maxLines = 1, softWrap = false)
                            }
                        }
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isIdCardMode) MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                                    else Color.Transparent
                                )
                                .clickable(onClick = onToggleIdCardMode)
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Badge,
                                contentDescription = "ID Card mode",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                            Text(
                                text = if (isIdCardMode) idCardStepLabel.substringAfter(" ") else "ID Card",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.95f),
                                maxLines = 1
                            )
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
    appendMode: Boolean = false,
    imageReader: ImageSourceReader,
    imageProcessor: DocumentImageProcessor,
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
    onAddFromPdf: () -> Unit,
    reviewIds: List<String>,
    detecting: Boolean,
    folderName: String,
    onMove: (Int, Int) -> Unit,
    onSave: (Boolean) -> Unit
) {
    var grid by remember { mutableStateOf(false) }
    val strip = androidx.compose.foundation.lazy.rememberLazyListState()
    var selectedPageIndex by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    var showAddMenu by remember { mutableStateOf(false) }

    val safeIndex = selectedPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    val selectedPage = pages.getOrNull(safeIndex)

    LaunchedEffect(safeIndex) {
        if (pages.isNotEmpty() && strip.layoutInfo.visibleItemsInfo.none { it.index == safeIndex }) strip.scrollToItem(safeIndex)
    }
    if (grid) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { grid = false },
            title = { Text("Choose a page") },
            text = {
                androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                    columns = androidx.compose.foundation.lazy.grid.GridCells.Adaptive(64.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(pages.size) { i ->
                        ReviewThumbnailTile(pages[i], i + 1, i == safeIndex) { selectedPageIndex = i; grid = false }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { grid = false }) { Text("Done") } }
        )
    }

    val heroBitmap by produceState<Bitmap?>(
        initialValue = null,
        selectedPage?.id,
        selectedPage?.sourceUri,
        selectedPage?.processingSettings
    ) {
        val page = selectedPage ?: return@produceState
        val bytesRes = imageReader.readOriginalBytes(page.sourceUri)
        if (bytesRes !is AppResult.Success) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.Default) {
            if (!page.processingSettings.isIdentity) {
                val processed = imageProcessor.processImage(bytesRes.data.bytes, page.processingSettings, maxDimensionPx = 1024)
                if (processed is AppResult.Success) {
                    BitmapFactory.decodeByteArray(processed.data.bytes, 0, processed.data.bytes.size)
                } else {
                    BitmapFactory.decodeByteArray(bytesRes.data.bytes, 0, bytesRes.data.bytes.size)
                }
            } else {
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                BitmapFactory.decodeByteArray(bytesRes.data.bytes, 0, bytesRes.data.bytes.size, opts)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = DoxivaSpacing.md, vertical = DoxivaSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (!appendMode) {
            OutlinedTextField(
                value = title,
                onValueChange = onTitleChange,
                label = { Text("Save in $folderName") },
                placeholder = { Text("Document name (optional)") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )

            // Smart 1-tap prefix chips for quick naming
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                val prefixes = listOf("Bill", "Receipt", "ID", "Medical", "Agreement", "Tax")
                itemsIndexed(prefixes) { _, prefix ->
                    val today = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }
                    FilterChip(
                        selected = title.startsWith("$prefix "),
                        onClick = { onTitleChange("$prefix $today") },
                        label = { Text(prefix, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.height(30.dp)
                    )
                }
            }
        }

        if (errorMessage != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = errorMessage,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(DoxivaSpacing.sm)
                )
            }
        }

        if (selectedPage?.id in reviewIds) {
            Text("Check this page’s edges • Tap to adjust", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary)
        }
        // Large clean hero preview of the selected page
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(enabled = selectedPage != null) {
                    selectedPage?.let { onEnhancePage(it.id) }
                },
            contentAlignment = Alignment.Center
        ) {
            if (heroBitmap != null) {
                Image(
                    bitmap = heroBitmap!!.asImageBitmap(),
                    contentDescription = "Page ${safeIndex + 1}",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
            }

            if (pages.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.Black.copy(alpha = 0.6f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                ) {
                    Text(
                        text = "${safeIndex + 1} / ${pages.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            if (pages.size > 1) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                        tonalElevation = 2.dp
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                enabled = safeIndex > 0,
                                onClick = {
                                    onMoveLeft(safeIndex)
                                    selectedPageIndex = (safeIndex - 1).coerceAtLeast(0)
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Outlined.ArrowBack,
                                    contentDescription = "Move page left",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Text(
                                modifier = Modifier.clickable { grid = true }.padding(8.dp),
                                text = "All pages",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            IconButton(
                                enabled = safeIndex < pages.lastIndex,
                                onClick = {
                                    onMoveRight(safeIndex)
                                    selectedPageIndex = (safeIndex + 1).coerceAtMost(pages.lastIndex)
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Outlined.ArrowForward,
                                    contentDescription = "Move page right",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Uniform 5-action toolbar for the selected page
        if (selectedPage != null) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ReviewActionItem(
                        icon = Icons.Outlined.Crop,
                        label = "Crop",
                        onClick = { onEnhancePage(selectedPage.id) },
                        modifier = Modifier.weight(1f)
                    )
                    ReviewActionItem(
                        icon = Icons.AutoMirrored.Outlined.RotateRight,
                        label = "Rotate",
                        onClick = { onRotatePage(selectedPage.id) },
                        modifier = Modifier.weight(1f)
                    )
                    ReviewActionItem(
                        icon = Icons.Outlined.Refresh,
                        label = "Retake",
                        onClick = { onRetakePage(selectedPage.id) },
                        modifier = Modifier.weight(1f)
                    )
                    ReviewActionItem(
                        icon = Icons.Outlined.ContentCopy,
                        label = "Copy",
                        onClick = { onDuplicatePage(selectedPage.id) },
                        modifier = Modifier.weight(1f)
                    )
                    ReviewActionItem(
                        icon = Icons.Outlined.Delete,
                        label = "Delete",
                        tint = MaterialTheme.colorScheme.error,
                        onClick = { onRemovePage(selectedPage.id) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Thumbnail strip + Add tile
        LazyRow(
            state = strip,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().reorderList(strip, pages.map { it.id }, horizontal = true) { from, to ->
                onMove(from, to)
                selectedPageIndex = to
            }
        ) {
            itemsIndexed(pages, key = { _, page -> page.id }) { index, page ->
                ReviewThumbnailTile(
                    page = page,
                    pageNumber = index + 1,
                    selected = index == safeIndex,
                    onClick = { selectedPageIndex = index }
                )
            }
            item {
                Box(
                    modifier = Modifier
                        .width(52.dp)
                        .height(68.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                            shape = RoundedCornerShape(8.dp)
                        )
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        .clickable(enabled = !isSaving) { showAddMenu = true },
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = "Add page",
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Add",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    androidx.compose.material3.DropdownMenu(
                        expanded = showAddMenu,
                        onDismissRequest = { showAddMenu = false }
                    ) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Scan with Camera") },
                            onClick = {
                                showAddMenu = false
                                onAddFromCamera()
                            }
                        )
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Import Images") },
                            onClick = {
                                showAddMenu = false
                                onAddFromGallery()
                            }
                        )
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Import PDF") },
                            onClick = {
                                showAddMenu = false
                                onAddFromPdf()
                            }
                        )
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!appendMode) OutlinedButton(
            enabled = !isSaving && !detecting && pages.isNotEmpty(),
            onClick = { onSave(true) }, modifier = Modifier.weight(1f).height(48.dp)
        ) { Text("Save & share") }
        Button(
            onClick = { onSave(false) },
            enabled = !isSaving && !detecting && pages.isNotEmpty(),
            modifier = Modifier
                .weight(1f)
                .height(48.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            if (isSaving || detecting) {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp
                )
                Spacer(modifier = Modifier.width(DoxivaSpacing.sm))
                Text(if (detecting) "Cropping…" else "Saving…")
            } else {
                Text(
                    if (appendMode) {
                        "Add ${pages.size} ${if (pages.size == 1) "page" else "pages"}"
                    } else {
                        "Save"
                    }
                )
            }
        }
        }
    }
}

@Composable
internal fun ReviewActionItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurface
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun ReviewThumbnailTile(
    page: CapturedPageDraft,
    pageNumber: Int,
    selected: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, page.sourceUri) {
        value = loadDownsampledBitmap(context, page.sourceUri, maxDim = 200)
    }

    Box(
        modifier = Modifier
            .width(52.dp)
            .height(68.dp)
            .clip(RoundedCornerShape(8.dp))
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(8.dp)
            )
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap!!.asImageBitmap(),
                contentDescription = "Page $pageNumber",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Surface(
            color = if (selected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.6f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            Text(
                text = pageNumber.toString().padStart(2, '0'),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
            )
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
    val stepX = (w / 96).coerceAtLeast(2)
    val stepY = (h / 96).coerceAtLeast(2)
    val gw = w / stepX
    val gh = h / stepY
    if (gw < 16 || gh < 16) return null

    val luma = IntArray(gw * gh)
    for (gy in 0 until gh) {
        val yOffset = gy * stepY * rowStride
        val dRow = gy * gw
        for (gx in 0 until gw) {
            luma[dRow + gx] = buffer.get(yOffset + gx * stepX).toInt() and 0xFF
        }
    }
    return com.doxiva.core.data.processing.DocumentQuadDetector.detectFromLuma(luma, gw, gh)
}

private fun isQuadStable(a: DocumentQuad, b: DocumentQuad, tolerance: Float = 0.03f): Boolean =
    abs(a.topLeft.x - b.topLeft.x) < tolerance &&
        abs(a.topLeft.y - b.topLeft.y) < tolerance &&
        abs(a.bottomRight.x - b.bottomRight.x) < tolerance &&
        abs(a.bottomRight.y - b.bottomRight.y) < tolerance

private enum class IdCardLayout(val label: String) {
    STACKED_VERTICAL("Top / Bottom"),
    SIDE_BY_SIDE("Side by Side"),
    SEPARATE_PAGES("2 Pages")
}

@Composable
private fun IdCardLayoutPreviewDialog(
    frontFile: File,
    backFile: File,
    layout: IdCardLayout,
    cacheDir: File,
    onLayoutChange: (IdCardLayout) -> Unit,
    onSwapSides: () -> Unit,
    onConfirm: (IdCardLayout, Int, Int) -> Unit,
    onDismiss: () -> Unit
) {
    // Store rotation per card file path so tapping Swap keeps each card's rotated orientation intact.
    val rotationByPath = remember { androidx.compose.runtime.mutableStateMapOf<String, Int>() }
    val frontRotation = rotationByPath[frontFile.absolutePath] ?: 0
    val backRotation = rotationByPath[backFile.absolutePath] ?: 0
    val rotateFront: () -> Unit = {
        rotationByPath[frontFile.absolutePath] = (frontRotation + 90) % 360
    }
    val rotateBack: () -> Unit = {
        rotationByPath[backFile.absolutePath] = (backRotation + 90) % 360
    }

    val previewBmp by produceState<Bitmap?>(
        initialValue = null,
        frontFile,
        backFile,
        layout,
        frontRotation,
        backRotation
    ) {
        value = withContext(Dispatchers.Default) {
            if (layout == IdCardLayout.SEPARATE_PAGES) {
                null
            } else {
                val tmp = combineIdCardFrontBack(
                    frontFile, backFile, cacheDir, layout,
                    frontRotationDegrees = frontRotation,
                    backRotationDegrees = backRotation
                )
                val bmp = tmp?.let {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                    BitmapFactory.decodeFile(it.absolutePath, opts)
                }
                tmp?.delete()
                bmp
            }
        }
    }

    val frontThumb by produceState<Bitmap?>(initialValue = null, frontFile, frontRotation) {
        value = withContext(Dispatchers.Default) {
            val raw = BitmapFactory.decodeFile(frontFile.absolutePath, BitmapFactory.Options().apply { inSampleSize = 2 })
            rotateBitmapIfNeeded(raw, frontRotation)
        }
    }
    val backThumb by produceState<Bitmap?>(initialValue = null, backFile, backRotation) {
        value = withContext(Dispatchers.Default) {
            val raw = BitmapFactory.decodeFile(backFile.absolutePath, BitmapFactory.Options().apply { inSampleSize = 2 })
            rotateBitmapIfNeeded(raw, backRotation)
        }
    }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            shape = RoundedCornerShape(18.dp),
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("ID Card Layout", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Tap a card to rotate 90°",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    androidx.compose.material3.TextButton(onClick = onSwapSides) {
                        Text("Swap")
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (layout == IdCardLayout.SEPARATE_PAGES) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable(onClick = rotateFront),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                frontThumb?.let { bmp ->
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "Page 1 — tap to rotate",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(220.dp)
                                            .background(Color.White, RoundedCornerShape(6.dp))
                                            .padding(4.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text("Page 1", style = MaterialTheme.typography.labelSmall)
                            }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable(onClick = rotateBack),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                backThumb?.let { bmp ->
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "Page 2 — tap to rotate",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(220.dp)
                                            .background(Color.White, RoundedCornerShape(6.dp))
                                            .padding(4.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text("Page 2", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    } else {
                        val bmp = previewBmp
                        if (bmp != null) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "ID Card layout preview — tap a card to rotate",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color.White, RoundedCornerShape(6.dp))
                                )
                                // Transparent hit regions matching each card slot so tapping rotates that card 90°
                                if (layout == IdCardLayout.SIDE_BY_SIDE) {
                                    Row(modifier = Modifier.fillMaxSize()) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .clickable(onClick = rotateFront)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .clickable(onClick = rotateBack)
                                        )
                                    }
                                } else {
                                    Column(modifier = Modifier.fillMaxSize()) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxWidth()
                                                .clickable(onClick = rotateFront)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxWidth()
                                                .clickable(onClick = rotateBack)
                                        )
                                    }
                                }
                            }
                        } else {
                            CircularProgressIndicator()
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IdCardLayout.entries.forEach { option ->
                        val selected = layout == option
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onLayoutChange(option) }
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = option.label,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = { onConfirm(layout, frontRotation, backRotation) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Done")
                    }
                }
            }
        }
    }
}

/**
 * Computes a normalized [DocumentQuad] matching the centered ISO/IEC 7810 ID-1 (1.586:1)
 * white guide box shown on the ID Card camera overlay, with a slight safety margin so
 * imperfectly aligned cards are never clipped. Full original pixels remain available for adjustment.
 */
private fun computeIdCardGuideQuad(file: File): DocumentQuad {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, opts)
    val rawW = opts.outWidth.coerceAtLeast(1)
    val rawH = opts.outHeight.coerceAtLeast(1)
    val w = rawW.toFloat()
    val h = rawH.toFloat()

    // Camera overlay displays a centered card guide filling ~86% of the width (+ tiny safety margin).
    val boxW = 0.90f
    val boxH = if (h >= w) {
        (boxW * (w / h) / 1.586f).coerceIn(0.28f, 0.72f)
    } else {
        // Landscape capture: card is still centered with standard padding
        0.78f
    }
    val left = ((1f - boxW) * 0.5f).coerceIn(0.02f, 0.25f)
    val right = (1f - left).coerceIn(0.75f, 0.98f)
    val top = ((1f - boxH) * 0.5f).coerceIn(0.04f, 0.36f)
    val bottom = (1f - top).coerceIn(0.64f, 0.96f)

    return DocumentQuad(
        topLeft = NormalizedPoint(left, top),
        topRight = NormalizedPoint(right, top),
        bottomRight = NormalizedPoint(right, bottom),
        bottomLeft = NormalizedPoint(left, bottom)
    )
}

/**
 * Runs [imageProcessor.detectDocumentQuad] cropped strictly inside [guideQuad] so background
 * clutter outside the white card box cannot pull the corners outward, then maps the detected
 * quad back to full-image normalized coordinates. Returns null to keep [guideQuad] if unsure.
 */
private suspend fun detectIdCardQuadInGuide(
    bytes: ByteArray,
    guideQuad: DocumentQuad,
    imageProcessor: DocumentImageProcessor
): DocumentQuad? = withContext(Dispatchers.Default) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth < 32 || bounds.outHeight < 32) return@withContext null

    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 800) sample *= 2
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return@withContext null

    try {
        val x0 = (guideQuad.topLeft.x * decoded.width).toInt().coerceIn(0, decoded.width - 1)
        val y0 = (guideQuad.topLeft.y * decoded.height).toInt().coerceIn(0, decoded.height - 1)
        val x1 = (guideQuad.bottomRight.x * decoded.width).toInt().coerceIn(x0 + 16, decoded.width)
        val y1 = (guideQuad.bottomRight.y * decoded.height).toInt().coerceIn(y0 + 16, decoded.height)
        val cropW = (x1 - x0).coerceAtLeast(16)
        val cropH = (y1 - y0).coerceAtLeast(16)
        val sub = Bitmap.createBitmap(decoded, x0, y0, cropW, cropH)
        val out = java.io.ByteArrayOutputStream()
        sub.compress(Bitmap.CompressFormat.JPEG, 88, out)
        sub.recycle()

        val res = imageProcessor.detectDocumentQuad(out.toByteArray())
        val inner = (res as? AppResult.Success)?.data ?: return@withContext null
        if (inner.isFullFrame()) return@withContext null

        val gx = guideQuad.topLeft.x
        val gy = guideQuad.topLeft.y
        val gw = guideQuad.bottomRight.x - gx
        val gh = guideQuad.bottomRight.y - gy

        DocumentQuad(
            topLeft = NormalizedPoint((gx + inner.topLeft.x * gw).coerceIn(0f, 1f), (gy + inner.topLeft.y * gh).coerceIn(0f, 1f)),
            topRight = NormalizedPoint((gx + inner.topRight.x * gw).coerceIn(0f, 1f), (gy + inner.topRight.y * gh).coerceIn(0f, 1f)),
            bottomRight = NormalizedPoint((gx + inner.bottomRight.x * gw).coerceIn(0f, 1f), (gy + inner.bottomRight.y * gh).coerceIn(0f, 1f)),
            bottomLeft = NormalizedPoint((gx + inner.bottomLeft.x * gw).coerceIn(0f, 1f), (gy + inner.bottomLeft.y * gh).coerceIn(0f, 1f))
        )
    } finally {
        decoded.recycle()
    }
}

private fun rotateBitmapIfNeeded(bmp: Bitmap?, degrees: Int): Bitmap? {
    if (bmp == null) return null
    val norm = ((degrees % 360) + 360) % 360
    if (norm == 0) return bmp
    val m = android.graphics.Matrix().apply { postRotate(norm.toFloat()) }
    val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    if (rotated !== bmp) bmp.recycle()
    return rotated
}

private suspend fun rotateFileIfNeeded(file: File, degrees: Int, outputDir: File): File =
    withContext(Dispatchers.Default) {
        val norm = ((degrees % 360) + 360) % 360
        if (norm == 0) return@withContext file
        val raw = BitmapFactory.decodeFile(file.absolutePath) ?: return@withContext file
        val rotated = rotateBitmapIfNeeded(raw, norm) ?: return@withContext file
        val outFile = File(outputDir, "id_side_rot_${UUID.randomUUID()}.jpg")
        outFile.outputStream().use { rotated.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        rotated.recycle()
        file.delete()
        outFile
    }

/**
 * Composites front and back ID card photos cleanly onto a single A4 white canvas.
 * - [IdCardLayout.STACKED_VERTICAL]: Portrait A4 (1240 x 1754), front on top & back on bottom.
 * - [IdCardLayout.SIDE_BY_SIDE]: Landscape A4 (1754 x 1240), front on left & back on right.
 */
private suspend fun combineIdCardFrontBack(
    frontFile: File,
    backFile: File,
    outputDir: File,
    layout: IdCardLayout = IdCardLayout.STACKED_VERTICAL,
    frontRotationDegrees: Int = 0,
    backRotationDegrees: Int = 0
): File? = withContext(Dispatchers.Default) {
    runCatching {
        val isSideBySide = layout == IdCardLayout.SIDE_BY_SIDE
        val a4W = if (isSideBySide) 1754 else 1240
        val a4H = if (isSideBySide) 1240 else 1754
        val marginX = if (isSideBySide) 90 else 110
        val marginY = if (isSideBySide) 110 else 120
        val gap = 70
        val slotW = if (isSideBySide) (a4W - marginX * 2 - gap) / 2 else a4W - marginX * 2
        val slotH = if (isSideBySide) a4H - marginY * 2 else (a4H - marginY * 2 - gap) / 2

        val decodeFitted: (File) -> Bitmap? = decode@{ file ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
            val raw = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return@decode null
            // Respect EXIF orientation so portrait/sideways captures render upright
            val rotationDegrees = runCatching {
                when (android.media.ExifInterface(file.absolutePath).getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION,
                    android.media.ExifInterface.ORIENTATION_NORMAL
                )) {
                    android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            }.getOrDefault(0f)
            if (rotationDegrees != 0f) {
                val matrix = android.graphics.Matrix().apply { postRotate(rotationDegrees) }
                Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true).also {
                    if (it !== raw) raw.recycle()
                }
            } else {
                raw
            }
        }

        val frontBmp = decodeFitted(frontFile)?.let { rotateBitmapIfNeeded(it, frontRotationDegrees) }
            ?: return@runCatching null
        val backBmp = decodeFitted(backFile)?.let { rotateBitmapIfNeeded(it, backRotationDegrees) }
            ?: run { frontBmp.recycle(); return@runCatching null }

        val result = Bitmap.createBitmap(a4W, a4H, Bitmap.Config.ARGB_8888)
        result.eraseColor(android.graphics.Color.WHITE)
        val canvas = android.graphics.Canvas(result)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
        val borderPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.LTGRAY
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 3f
        }

        fun drawCentered(bmp: Bitmap, slotLeft: Int, slotTop: Int) {
            val scale = minOf(slotW.toFloat() / bmp.width, slotH.toFloat() / bmp.height)
            val drawW = (bmp.width * scale).toInt().coerceAtLeast(1)
            val drawH = (bmp.height * scale).toInt().coerceAtLeast(1)
            val left = slotLeft + (slotW - drawW) / 2
            val top = slotTop + (slotH - drawH) / 2
            val dst = android.graphics.Rect(left, top, left + drawW, top + drawH)
            canvas.drawBitmap(bmp, null, dst, paint)
            canvas.drawRect(dst, borderPaint)
        }

        if (isSideBySide) {
            drawCentered(frontBmp, marginX, marginY)
            drawCentered(backBmp, marginX + slotW + gap, marginY)
        } else {
            drawCentered(frontBmp, marginX, marginY)
            drawCentered(backBmp, marginX, marginY + slotH + gap)
        }

        frontBmp.recycle()
        backBmp.recycle()

        val outFile = File(outputDir, "id_card_${UUID.randomUUID()}.jpg")
        outFile.outputStream().use { result.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        result.recycle()
        outFile
    }.getOrNull()
}
