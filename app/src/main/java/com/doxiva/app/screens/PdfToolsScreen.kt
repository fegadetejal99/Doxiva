package com.doxiva.app.screens

import androidx.activity.compose.BackHandler
import androidx.lifecycle.viewmodel.compose.viewModel
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Merge
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.offset
import kotlin.math.roundToInt
import androidx.core.content.FileProvider
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.repository.DocumentPageRepository
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.data.service.PdfService
import com.doxiva.core.model.PdfAnnotationSpec
import com.doxiva.core.model.PdfAnnotationType
import com.doxiva.core.model.PdfCreationOptions
import com.doxiva.core.model.PdfPageSize
import com.doxiva.core.model.PdfQualityPreset
import com.doxiva.core.model.PdfSignatureSpec
import com.doxiva.core.model.PdfSplitRange
import com.doxiva.core.storage.DocumentStorageLayout
import com.doxiva.core.storage.StorageAdapter
import com.doxiva.core.ui.theme.DoxivaSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

private class PdfDraft : androidx.lifecycle.ViewModel() {
    val bytes = mutableStateOf<ByteArray?>(null)
    val signatureBytes = mutableStateOf<ByteArray?>(null)
    val signatureBitmap = mutableStateOf<Bitmap?>(null)
    val history = mutableStateListOf<ByteArray>()
    val count = mutableIntStateOf(0)
    val index = mutableIntStateOf(0)
    val fileName = mutableStateOf("document.pdf")
    var saved by mutableStateOf<ByteArray?>(null)
    var task by mutableStateOf("")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PdfToolsScreen(
    documentId: String?,
    documentRepository: DocumentRepository,
    pageRepository: DocumentPageRepository,
    storageAdapter: StorageAdapter,
    pdfService: PdfService,
    saveToDocs: suspend (ByteArray, String) -> AppResult<String>,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val draft = viewModel<PdfDraft> { PdfDraft() }
    var currentPdfBytes by draft.bytes
    val undoHistory = draft.history
    val pushUndoSnapshot: (ByteArray) -> Unit = { prev ->
        if (undoHistory.size >= 10) undoHistory.removeAt(0)
        undoHistory.add(prev)
    }
    var pageCount by draft.count
    var currentPageIndex by draft.index
    var outputFileName by draft.fileName
    var selectedPageSize by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(PdfPageSize.A4) }
    var selectedQuality by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(PdfQualityPreset.HIGH) }
    var isWorking by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var showSplitDialog by remember { mutableStateOf(false) }
    var showAnnotateDialog by remember { mutableStateOf(false) }
    var showSignatureDialog by remember { mutableStateOf(false) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var confirmLibraryCopy by remember { mutableStateOf(false) }
    var showToolsMenu by remember { mutableStateOf(false) }
    var showPageOptions by remember { mutableStateOf(false) }

    // Interactive signature placement state (screen coordinates normalized 0..1)
    var pendingSignatureBytes by draft.signatureBytes
    var pendingSignatureBitmap by draft.signatureBitmap
    var pendingSignaturePageIndex by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    var sigX by androidx.compose.runtime.saveable.rememberSaveable { mutableFloatStateOf(0.56f) }
    var sigY by androidx.compose.runtime.saveable.rememberSaveable { mutableFloatStateOf(0.76f) }
    var sigWidth by androidx.compose.runtime.saveable.rememberSaveable { mutableFloatStateOf(0.30f) }
    var sigRotation by androidx.compose.runtime.saveable.rememberSaveable { mutableFloatStateOf(0f) }
    val sigHeight = (sigWidth * 0.42f).coerceIn(0.06f, 0.35f)
    var previewBoxSize by remember { mutableStateOf(IntSize.Zero) }

    // Interactive note/annotation placement state (normalized 0..1)
    var pendingNoteType by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<PdfAnnotationType?>(null) }
    var pendingNoteText by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var pendingNotePageIndex by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    var noteX by androidx.compose.runtime.saveable.rememberSaveable { mutableFloatStateOf(0.18f) }
    var noteY by androidx.compose.runtime.saveable.rememberSaveable { mutableFloatStateOf(0.22f) }
    var noteWidth by androidx.compose.runtime.saveable.rememberSaveable { mutableFloatStateOf(0.45f) }
    val noteHeight = when (pendingNoteType) {
        PdfAnnotationType.HIGHLIGHT -> 0.045f
        PdfAnnotationType.UNDERLINE -> 0.025f
        else -> 0.055f
    }

    // Initial PDF generation from document pages if documentId is passed
    suspend fun generatePdf(rebuild: Boolean) {
        if (documentId == null) return
        isWorking = true
        errorMessage = null
        val docRes = documentRepository.getById(documentId)
        val pagesRes = pageRepository.getByDocument(documentId)
        if (docRes is AppResult.Success && pagesRes is AppResult.Success) {
            outputFileName = "${docRes.data.title.replace(Regex("[^A-Za-z0-9._-]"), "_")}.pdf"
            val images = pagesRes.data.mapNotNull { page ->
                val ref = page.processedImagePath ?: page.originalImagePath ?: return@mapNotNull null
                val bytesRes = storageAdapter.read(ref)
                (bytesRes as? AppResult.Success)?.data
            }
            if (images.size != pagesRes.data.size || images.isEmpty()) {
                errorMessage = "Some pages could not be loaded. Check the document before exporting."
            } else {
                val created = pdfService.createPdfFromImages(
                    images,
                    PdfCreationOptions(selectedPageSize, selectedQuality)
                ) { p -> progress = p }
                if (created is AppResult.Success) {
                    if (rebuild) currentPdfBytes?.let { pushUndoSnapshot(it) } else draft.saved = created.data
                    currentPdfBytes = created.data
                    pageCount = (pdfService.getPageCount(created.data) as? AppResult.Success)?.data ?: images.size
                    currentPageIndex = 0
                } else if (created is AppResult.Error) {
                    errorMessage = created.error.message
                }
            }
        } else errorMessage = "Unable to load the source document"
        isWorking = false
    }

    LaunchedEffect(documentId) {
        if (currentPdfBytes == null) generatePdf(false)
    }

    suspend fun readPdf(uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
    }

    val openPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                isWorking = true
                errorMessage = null
                val bytes = readPdf(uri)
                if (bytes == null) errorMessage = "Could not open PDF"
                if (bytes != null) {
                    val countRes = pdfService.getPageCount(bytes)
                    if (countRes is AppResult.Success) {
                        currentPdfBytes = bytes
                        draft.saved = bytes
                        undoHistory.clear()
                        outputFileName = "document.pdf"
                        when (draft.task) {
                            "Sign" -> showSignatureDialog = true
                            "Annotate" -> showAnnotateDialog = true
                            "Split" -> showSplitDialog = true
                            "Lock" -> showPasswordDialog = true
                        }
                        draft.task = ""
                        pageCount = countRes.data
                        currentPageIndex = 0
                        statusMessage = "Loaded PDF (${countRes.data} pages)"
                    } else if (countRes is AppResult.Error) {
                        errorMessage = countRes.error.message
                    }
                }
                isWorking = false
            }
        }
    }

    val mergePdfsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.size >= 2) {
            scope.launch {
                isWorking = true
                errorMessage = null
                val byteList = uris.mapNotNull { readPdf(it) }
                if (byteList.size != uris.size) {
                    errorMessage = "Could not open every PDF"
                    isWorking = false
                    return@launch
                }
                val merged = pdfService.mergePdfs(byteList) { p -> progress = p }
                if (merged is AppResult.Success) {
                    undoHistory.clear()
                    outputFileName = "Merged.pdf"
                    currentPdfBytes = merged.data
                    pageCount = (pdfService.getPageCount(merged.data) as? AppResult.Success)?.data ?: 0
                    currentPageIndex = 0
                    statusMessage = "Merged ${uris.size} PDFs ($pageCount pages)"
                } else if (merged is AppResult.Error) {
                    errorMessage = merged.error.message
                }
                isWorking = false
            }
        } else if (uris.isNotEmpty()) {
            errorMessage = "Select at least 2 PDFs to merge"
        }
    }

    val exportSafLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { destUri ->
        val bytes = currentPdfBytes ?: return@rememberLauncherForActivityResult
        if (destUri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(destUri)?.use { it.write(bytes) } != null
                    }.getOrDefault(false)
                }
                if (ok) {
                    draft.saved = bytes
                    statusMessage = "Exported PDF to selected location"
                } else {
                    errorMessage = "Failed to write exported PDF"
                }
            }
        }
    }

    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val placing = pendingNoteType != null || pendingSignatureBitmap != null
    fun guard(action: () -> Unit) {
        if (isWorking) return
        if (placing || currentPdfBytes !== draft.saved) pendingAction = action else action()
    }
    BackHandler { guard(onBack) }
    pendingAction?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingAction = null },
            title = { Text("Unsaved PDF changes") },
            text = { Text(if (placing) "Apply the pending edit before saving, or discard your changes."
                else "Save a PDF copy before leaving? Your original document stays unchanged.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingAction = null
                    if (!placing) exportSafLauncher.launch(outputFileName)
                }) { Text(if (placing) "Keep editing" else "Save a copy") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingAction = null
                    pendingSignatureBitmap = null
                    pendingSignatureBytes = null
                    pendingNoteType = null
                    action()
                }) { Text("Discard", color = MaterialTheme.colorScheme.error) }
            }
        )
    }
    if (confirmLibraryCopy) {
        AlertDialog(
            onDismissRequest = { confirmLibraryCopy = false },
            title = { Text("Save a copy to Docs?") },
            text = { Text("Each PDF page becomes an image in a new document. Use Save to keep the original PDF format.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLibraryCopy = false
                    val bytes = currentPdfBytes ?: return@TextButton
                    scope.launch {
                        isWorking = true
                        try {
                            when (val result = saveToDocs(bytes, outputFileName)) {
                                is AppResult.Success -> {
                                    draft.saved = bytes
                                    statusMessage = "Saved a copy to Docs"
                                }
                                is AppResult.Error -> errorMessage = result.error.message
                            }
                        } finally { isWorking = false }
                    }
                }) { Text("Save copy") }
            },
            dismissButton = { TextButton(onClick = { confirmLibraryCopy = false }) { Text("Cancel") } }
        )
    }
    val previewBitmap by produceState<Bitmap?>(
        initialValue = null,
        currentPdfBytes,
        currentPageIndex
    ) {
        val bytes = currentPdfBytes ?: return@produceState
        value = renderPdfPagePreview(context, bytes, currentPageIndex)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = {
                    Column {
                        Text("PDF Studio", maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        if (pageCount > 0 && currentPdfBytes != null) {
                            val kb = (currentPdfBytes!!.size / 1024).coerceAtLeast(1)
                            Text(
                                text = "${pageCount}p • $kb KB",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { guard(onBack) }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        enabled = undoHistory.isNotEmpty() && !isWorking,
                        onClick = {
                            val previous = undoHistory.removeAt(undoHistory.lastIndex)
                            currentPdfBytes = previous
                            statusMessage = "Undid last change"
                            scope.launch {
                                pageCount = (pdfService.getPageCount(previous) as? AppResult.Success)?.data ?: pageCount
                                if (pageCount > 0) {
                                    currentPageIndex = currentPageIndex.coerceAtMost(pageCount - 1)
                                }
                            }
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = "Undo last edit")
                    }
                    if (currentPdfBytes != null) {
                        TextButton(enabled = !isWorking && !placing, onClick = {
                            exportSafLauncher.launch(outputFileName)
                        }) { Text("Save") }
                        IconButton(enabled = !isWorking && !placing, onClick = {
                            currentPdfBytes?.let { sharePdfViaIntent(context, it, outputFileName) }
                        }) { Icon(Icons.Outlined.Share, "Share PDF") }
                    }
                    IconButton(onClick = { showToolsMenu = true }) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "More tools")
                        DropdownMenu(
                            expanded = showToolsMenu,
                            onDismissRequest = { showToolsMenu = false }
                        ) {
                            if (currentPdfBytes != null) DropdownMenuItem(
                                text = { Text("Save a copy to Docs") }, enabled = !isWorking && !placing,
                                onClick = { showToolsMenu = false; confirmLibraryCopy = true }
                            )
                            DropdownMenuItem(
                                text = { Text("Open PDF") },
                                onClick = {
                                    showToolsMenu = false
                                    guard { draft.task = ""; openPdfLauncher.launch(arrayOf("application/pdf")) }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Merge PDFs") },
                                onClick = {
                                    showToolsMenu = false
                                    guard { draft.task = ""; mergePdfsLauncher.launch(arrayOf("application/pdf")) }
                                }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                enabled = currentPdfBytes != null && !isWorking,
                                text = { Text("Rotate Page") },
                                onClick = {
                                    showToolsMenu = false
                                    val bytes = currentPdfBytes ?: return@DropdownMenuItem
                                    scope.launch {
                                        isWorking = true
                                        val order = (0 until pageCount).toList()
                                        val res = pdfService.editPdfPages(bytes, order, mapOf(currentPageIndex to 90))
                                        if (res is AppResult.Success) {
                                            pushUndoSnapshot(bytes)
                                            currentPdfBytes = res.data
                                            statusMessage = "Rotated page ${currentPageIndex + 1}"
                                        } else if (res is AppResult.Error) {
                                            errorMessage = res.error.message
                                        }
                                        isWorking = false
                                    }
                                }
                            )
                            DropdownMenuItem(
                                enabled = currentPdfBytes != null && pageCount > 1 && !isWorking,
                                text = { Text("Delete Page") },
                                onClick = {
                                    showToolsMenu = false
                                    val bytes = currentPdfBytes ?: return@DropdownMenuItem
                                    scope.launch {
                                        isWorking = true
                                        val order = (0 until pageCount).filter { it != currentPageIndex }
                                        val res = pdfService.editPdfPages(bytes, order)
                                        if (res is AppResult.Success) {
                                            pushUndoSnapshot(bytes)
                                            currentPdfBytes = res.data
                                            pageCount = order.size
                                            currentPageIndex = currentPageIndex.coerceAtMost(pageCount - 1)
                                            statusMessage = "Deleted page"
                                        } else if (res is AppResult.Error) {
                                            errorMessage = res.error.message
                                        }
                                        isWorking = false
                                    }
                                }
                            )
                            DropdownMenuItem(
                                enabled = currentPdfBytes != null && !isWorking,
                                text = { Text("Compress PDF") },
                                onClick = {
                                    showToolsMenu = false
                                    val bytes = currentPdfBytes ?: return@DropdownMenuItem
                                    scope.launch {
                                        isWorking = true
                                        when (val result = pdfService.compressPdf(bytes, PdfQualityPreset.COMPACT)) {
                                            is AppResult.Success -> {
                                                pushUndoSnapshot(bytes)
                                                currentPdfBytes = result.data
                                                statusMessage = "Compressed • Save to keep a copy"
                                            }
                                            is AppResult.Error -> errorMessage = result.error.message
                                        }
                                        isWorking = false
                                    }
                                }
                            )
                            DropdownMenuItem(
                                enabled = currentPdfBytes != null && !isWorking,
                                text = { Text("Export JPGs") },
                                onClick = {
                                    showToolsMenu = false
                                    val bytes = currentPdfBytes ?: return@DropdownMenuItem
                                    val docKey = documentId ?: "exports"
                                    scope.launch {
                                        isWorking = true
                                        val res = pdfService.exportPagesAsImages(bytes, asPng = false)
                                        if (res is AppResult.Success) {
                                            var saved = 0
                                            res.data.forEachIndexed { idx, imgBytes ->
                                                val ref = DocumentStorageLayout.documentPdfRef(docKey, "page_${idx + 1}.jpg")
                                                ByteArrayInputStream(imgBytes).use {
                                                    if (storageAdapter.save(ref, it, overwrite = true) is AppResult.Success) saved++
                                                }
                                            }
                                            if (saved == res.data.size) statusMessage = "Exported $saved JPGs"
                                            else errorMessage = "Only $saved of ${res.data.size} JPGs saved"
                                        } else if (res is AppResult.Error) {
                                            errorMessage = res.error.message
                                        }
                                        isWorking = false
                                    }
                                }
                            )
                            HorizontalDivider()
                            if (documentId != null) DropdownMenuItem(
                                text = { Text(if (showPageOptions) "Hide Size & Quality" else "Size & Quality") },
                                onClick = {
                                    showToolsMenu = false
                                    showPageOptions = !showPageOptions
                                }
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = DoxivaSpacing.md, vertical = DoxivaSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (isWorking) {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            errorMessage?.let { msg ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = msg,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            statusMessage?.let { msg ->
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = msg,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            // Full-height PDF Preview Card with live draggable signature overlay
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                    .onSizeChanged { previewBoxSize = it }
                    .verticalPageDrag(currentPageIndex, pageCount, !placing && !isWorking) {
                        currentPageIndex = it
                    },
                contentAlignment = Alignment.Center
            ) {
                if (previewBitmap != null) {
                    Image(
                        bitmap = previewBitmap!!.asImageBitmap(),
                        contentDescription = "PDF page ${currentPageIndex + 1}",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                    val sigBmp = pendingSignatureBitmap
                    if (sigBmp != null &&
                        pendingSignaturePageIndex == currentPageIndex &&
                        previewBoxSize.width > 0 &&
                        previewBoxSize.height > 0
                    ) {
                        val boxW = previewBoxSize.width.toFloat()
                        val boxH = previewBoxSize.height.toFloat()
                        val pxW = (sigWidth * boxW).roundToInt().coerceAtLeast(48)
                        val pxH = (sigHeight * boxH).roundToInt().coerceAtLeast(24)
                        val pxX = (sigX * boxW).roundToInt().coerceIn(0, (boxW - pxW).roundToInt().coerceAtLeast(0))
                        val pxY = (sigY * boxH).roundToInt().coerceIn(0, (boxH - pxH).roundToInt().coerceAtLeast(0))
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .offset { IntOffset(pxX, pxY) }
                                .size(
                                    width = with(androidx.compose.ui.platform.LocalDensity.current) { pxW.toDp() },
                                    height = with(androidx.compose.ui.platform.LocalDensity.current) { pxH.toDp() }
                                )
                                .graphicsLayer { rotationZ = sigRotation }
                                .border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.75f), RoundedCornerShape(6.dp))
                                .pointerInput(previewBoxSize) {
                                    detectTransformGestures { _, pan, zoom, rotation ->
                                        if (boxW > 0f && boxH > 0f) {
                                            sigWidth = (sigWidth * zoom).coerceIn(0.10f, 0.85f)
                                            sigRotation = (sigRotation + rotation) % 360f
                                            sigX = (sigX + pan.x / boxW).coerceIn(0f, (1f - sigWidth).coerceAtLeast(0f))
                                            sigY = (sigY + pan.y / boxH).coerceIn(0f, (1f - sigHeight).coerceAtLeast(0f))
                                        }
                                    }
                                }
                        ) {
                            Image(
                                bitmap = sigBmp.asImageBitmap(),
                                contentDescription = "Drag, pinch, or rotate signature",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize().padding(2.dp)
                            )
                        }
                    }

                    // Draggable note / highlight / underline overlay
                    val activeNoteType = pendingNoteType
                    if (activeNoteType != null &&
                        pendingNotePageIndex == currentPageIndex &&
                        previewBoxSize.width > 0 &&
                        previewBoxSize.height > 0
                    ) {
                        val boxW = previewBoxSize.width.toFloat()
                        val boxH = previewBoxSize.height.toFloat()
                        val pxW = (noteWidth * boxW).roundToInt().coerceAtLeast(64)
                        val pxH = (noteHeight * boxH).roundToInt().coerceAtLeast(20)
                        val pxX = (noteX * boxW).roundToInt().coerceIn(0, (boxW - pxW).roundToInt().coerceAtLeast(0))
                        val pxY = (noteY * boxH).roundToInt().coerceIn(0, (boxH - pxH).roundToInt().coerceAtLeast(0))
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .offset { IntOffset(pxX, pxY) }
                                .size(
                                    width = with(androidx.compose.ui.platform.LocalDensity.current) { pxW.toDp() },
                                    height = with(androidx.compose.ui.platform.LocalDensity.current) { pxH.toDp() }
                                )
                                .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
                                .background(
                                    when (activeNoteType) {
                                        PdfAnnotationType.HIGHLIGHT -> Color(0x73FFEB3B)
                                        PdfAnnotationType.TEXT -> Color.White.copy(alpha = 0.88f)
                                        PdfAnnotationType.UNDERLINE -> Color.Transparent
                                    },
                                    RoundedCornerShape(4.dp)
                                )
                                .pointerInput(previewBoxSize, noteHeight) {
                                    detectTransformGestures { _, pan, zoom, _ ->
                                        if (boxW > 0f && boxH > 0f) {
                                            noteWidth = (noteWidth * zoom).coerceIn(0.14f, 0.90f)
                                            noteX = (noteX + pan.x / boxW).coerceIn(0f, (1f - noteWidth).coerceAtLeast(0f))
                                            noteY = (noteY + pan.y / boxH).coerceIn(0f, (1f - noteHeight).coerceAtLeast(0f))
                                        }
                                    }
                                },
                            contentAlignment = Alignment.CenterStart
                        ) {
                            when (activeNoteType) {
                                PdfAnnotationType.TEXT -> Text(
                                    text = pendingNoteText,
                                    color = Color(0xFF0F172A),
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 6.dp)
                                )
                                PdfAnnotationType.UNDERLINE -> Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                        .align(Alignment.BottomCenter)
                                        .background(Color(0xFFDC2626))
                                )
                                PdfAnnotationType.HIGHLIGHT -> Unit
                            }
                        }
                    }

                    if (pageCount > 1) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                            tonalElevation = 2.dp,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    enabled = currentPageIndex > 0,
                                    onClick = { currentPageIndex-- },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Outlined.ArrowBack,
                                        contentDescription = "Previous page",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Text(
                                    text = "${currentPageIndex + 1} / $pageCount",
                                    style = MaterialTheme.typography.labelMedium
                                )
                                IconButton(
                                    enabled = currentPageIndex < pageCount - 1,
                                    onClick = { currentPageIndex++ },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Outlined.ArrowForward,
                                        contentDescription = "Next page",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                } else {
                    if (!isWorking && currentPdfBytes == null) {
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("PDF tools", style = MaterialTheme.typography.headlineMedium)
                            Text("Choose a task, then select a PDF from your device.")
                            Button(onClick = {
                                draft.task = ""
                                openPdfLauncher.launch(arrayOf("application/pdf"))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Open PDF") }
                            OutlinedButton(onClick = { mergePdfsLauncher.launch(arrayOf("application/pdf")) },
                                modifier = Modifier.fillMaxWidth()) { Text("Merge PDFs") }
                            listOf("Sign", "Annotate", "Split", "Lock").chunked(2).forEach { pair ->
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    pair.forEach { label ->
                                        OutlinedButton(onClick = {
                                            draft.task = label
                                            openPdfLauncher.launch(arrayOf("application/pdf"))
                                        }, modifier = Modifier.weight(1f)) { Text(label) }
                                    }
                                }
                            }
                            Text("Open a PDF for compression, page rotation or JPG export. For images, use Import images in Docs.")
                        }
                    } else if (!isWorking) Text("Preview unavailable")
                }
            }

            // Inline note placement controls when an annotation is pending on this page
            if (pendingNoteType != null && pendingNotePageIndex == currentPageIndex) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = DoxivaSpacing.sm, vertical = DoxivaSpacing.xs)) {
                        Text(
                            text = "Drag to move • Pinch to resize",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(onClick = {
                                pendingNoteType = null
                                pendingNoteText = ""
                            }) { Text("Remove") }
                            Button(onClick = {
                                val pdfBytes = currentPdfBytes ?: return@Button
                                val type = pendingNoteType ?: return@Button
                                val pdfNormY = (1f - noteY - noteHeight).coerceIn(0.02f, 0.96f)
                                scope.launch {
                                    isWorking = true
                                    val res = pdfService.addAnnotationsAndSignature(
                                        pdfBytes,
                                        annotations = listOf(
                                            PdfAnnotationSpec(
                                                pageIndex = currentPageIndex,
                                                text = pendingNoteText,
                                                type = type,
                                                normalizedX = noteX,
                                                normalizedY = pdfNormY,
                                                normalizedWidth = noteWidth,
                                                normalizedHeight = noteHeight
                                            )
                                        )
                                    )
                                    if (res is AppResult.Success) {
                                        pushUndoSnapshot(pdfBytes)
                                        currentPdfBytes = res.data
                                        pendingNoteType = null
                                        pendingNoteText = ""
                                        statusMessage = "Applied ${type.name.lowercase()} to page ${currentPageIndex + 1}"
                                    } else if (res is AppResult.Error) {
                                        errorMessage = res.error.message
                                    }
                                    isWorking = false
                                }
                            }) { Text("Apply") }
                        }
                    }
                }
            }

            // Inline signature placement controls when a signature is pending on this page
            if (pendingSignatureBytes != null && pendingSignaturePageIndex == currentPageIndex) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = DoxivaSpacing.sm, vertical = DoxivaSpacing.xs)) {
                        Text(
                            text = "Drag to move • Pinch to resize • Twist to rotate",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(onClick = {
                                pendingSignatureBytes = null
                                pendingSignatureBitmap = null
                                sigRotation = 0f
                            }) { Text("Remove") }
                            TextButton(onClick = {
                                pendingSignatureBytes = null
                                pendingSignatureBitmap = null
                                sigRotation = 0f
                                showSignatureDialog = true
                            }) { Text("Redraw") }
                            Button(onClick = {
                                val pdfBytes = currentPdfBytes ?: return@Button
                                val sigBytes = pendingSignatureBytes ?: return@Button
                                val rotDeg = sigRotation
                                val pdfNormY = (1f - sigY - sigHeight).coerceIn(0f, 1f - sigHeight)
                                scope.launch {
                                    isWorking = true
                                    val finalSigBytes = if (kotlin.math.abs(rotDeg) > 0.5f) {
                                        rotatePngTransparent(sigBytes, rotDeg) ?: sigBytes
                                    } else {
                                        sigBytes
                                    }
                                    val res = pdfService.addAnnotationsAndSignature(
                                        pdfBytes,
                                        signature = PdfSignatureSpec(
                                            pageIndex = currentPageIndex,
                                            signaturePngBytes = finalSigBytes,
                                            normalizedX = sigX,
                                            normalizedY = pdfNormY,
                                            normalizedWidth = sigWidth,
                                            normalizedHeight = sigHeight
                                        )
                                    )
                                    if (res is AppResult.Success) {
                                        pushUndoSnapshot(pdfBytes)
                                        currentPdfBytes = res.data
                                        pendingSignatureBytes = null
                                        pendingSignatureBitmap = null
                                        sigRotation = 0f
                                        statusMessage = "Signature applied to page ${currentPageIndex + 1}"
                                    } else if (res is AppResult.Error) {
                                        errorMessage = res.error.message
                                    }
                                    isWorking = false
                                }
                            }) { Text("Apply") }
                        }
                    }
                }
            }

            if (showPageOptions) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)
                ) {
                    Text("Rebuild from the original pages. This replaces the current PDF and edits.")
                    PdfPageSize.entries.forEach { size ->
                        FilterChip(
                            selected = selectedPageSize == size,
                            onClick = { selectedPageSize = size },
                            label = { Text(size.name) }
                        )
                    }
                    PdfQualityPreset.entries.forEach { q ->
                        FilterChip(
                            selected = selectedQuality == q,
                            onClick = { selectedQuality = q },
                            label = { Text(q.name) }
                        )
                    }
                    TextButton(enabled = !isWorking && !placing, onClick = {
                        guard {
                            showPageOptions = false
                            scope.launch { generatePdf(true) }
                        }
                    }) { Text("Rebuild PDF") }
                }
            }

            if (currentPdfBytes != null) Surface(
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
                        icon = Icons.Outlined.Draw,
                        label = "Sign",
                        onClick = { if (currentPdfBytes != null && !isWorking) showSignatureDialog = true },
                        modifier = Modifier.weight(1f)
                    )
                    ReviewActionItem(
                        icon = Icons.Outlined.EditNote,
                        label = "Note",
                        onClick = { if (currentPdfBytes != null && !isWorking) showAnnotateDialog = true },
                        modifier = Modifier.weight(1f)
                    )
                    ReviewActionItem(
                        icon = Icons.Outlined.ContentCut,
                        label = "Split",
                        onClick = { if (currentPdfBytes != null && !isWorking) showSplitDialog = true },
                        modifier = Modifier.weight(1f)
                    )
                    ReviewActionItem(
                        icon = Icons.Outlined.Lock,
                        label = "Lock",
                        onClick = { if (currentPdfBytes != null && !isWorking) showPasswordDialog = true },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }

    if (showSplitDialog) {
        var startText by remember { mutableStateOf("1") }
        var endText by remember { mutableStateOf(pageCount.coerceAtLeast(1).toString()) }
        AlertDialog(
            onDismissRequest = { showSplitDialog = false },
            title = { Text("Split PDF") },
            text = {
                Column {
                    OutlinedTextField(value = startText, onValueChange = { startText = it }, label = { Text("Start page") })
                    Spacer(modifier = Modifier.height(DoxivaSpacing.xs))
                    OutlinedTextField(value = endText, onValueChange = { endText = it }, label = { Text("End page") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val s = startText.toIntOrNull() ?: 1
                    val e = endText.toIntOrNull() ?: pageCount
                    val bytes = currentPdfBytes
                    showSplitDialog = false
                    if (bytes != null) {
                        scope.launch {
                            isWorking = true
                            val res = pdfService.splitPdf(bytes, PdfSplitRange(s, e))
                            if (res is AppResult.Success) {
                                pushUndoSnapshot(bytes)
                                currentPdfBytes = res.data
                                pageCount = (pdfService.getPageCount(res.data) as? AppResult.Success)?.data ?: 0
                                currentPageIndex = 0
                                statusMessage = "Split pages $s-$e"
                            } else if (res is AppResult.Error) {
                                errorMessage = res.error.message
                            }
                            isWorking = false
                        }
                    }
                }) { Text("Split") }
            },
            dismissButton = {
                TextButton(onClick = { showSplitDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showAnnotateDialog) {
        var noteText by remember { mutableStateOf("") }
        var selectedType by remember { mutableStateOf(PdfAnnotationType.TEXT) }
        AlertDialog(
            onDismissRequest = { showAnnotateDialog = false },
            title = { Text("Annotate Page ${currentPageIndex + 1}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        PdfAnnotationType.entries.forEach { t ->
                            FilterChip(
                                selected = selectedType == t,
                                onClick = { selectedType = t },
                                label = { Text(t.name) }
                            )
                        }
                    }
                    if (selectedType == PdfAnnotationType.TEXT) {
                        OutlinedTextField(
                            value = noteText,
                            onValueChange = { noteText = it },
                            label = { Text("Stamp text (e.g. PAID, Verified)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text(
                            text = "Tap Place, then drag the ${selectedType.name.lowercase()} where you want on page ${currentPageIndex + 1}.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = selectedType != PdfAnnotationType.TEXT || noteText.isNotBlank(),
                    onClick = {
                        showAnnotateDialog = false
                        pendingNoteType = selectedType
                        pendingNoteText = noteText.trim()
                        pendingNotePageIndex = currentPageIndex
                        noteX = 0.2f
                        noteY = 0.2f
                        noteWidth = if (selectedType == PdfAnnotationType.TEXT) 0.42f else 0.50f
                        statusMessage = "Drag to position, then tap Apply"
                    }
                ) { Text("Place") }
            },
            dismissButton = {
                TextButton(onClick = { showAnnotateDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showSignatureDialog) {
        SignaturePadDialog(
            onConfirm = { pngBytes ->
                showSignatureDialog = false
                pendingSignatureBytes = pngBytes
                pendingSignatureBitmap = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size)
                pendingSignaturePageIndex = currentPageIndex
                sigX = 0.56f
                sigY = 0.76f
                sigWidth = 0.30f
                sigRotation = 0f
                statusMessage = "Drag, pinch, or rotate signature, then tap Apply"
            },
            onDismiss = { showSignatureDialog = false }
        )
    }

    if (showPasswordDialog) {
        var password by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPasswordDialog = false },
            title = { Text("Password-Protect PDF") },
            text = {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val bytes = currentPdfBytes
                    showPasswordDialog = false
                    if (bytes != null && password.isNotBlank()) {
                        scope.launch {
                            isWorking = true
                            val res = pdfService.protectPdf(bytes, userPassword = password)
                            if (res is AppResult.Success) {
                                pushUndoSnapshot(bytes)
                                currentPdfBytes = res.data
                                statusMessage = "Password protection applied"
                            } else if (res is AppResult.Error) {
                                errorMessage = res.error.message
                            }
                            isWorking = false
                        }
                    }
                }) { Text("Protect") }
            },
            dismissButton = {
                TextButton(onClick = { showPasswordDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SignaturePadDialog(
    onConfirm: (ByteArray) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sigDir = remember(context) {
        File(context.filesDir, "saved_signatures").apply { mkdirs() }
    }
    var savedSigFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    LaunchedEffect(sigDir) {
        savedSigFiles = withContext(Dispatchers.IO) {
            sigDir.listFiles { f -> f.extension == "png" }?.sortedByDescending { it.lastModified() }.orEmpty()
        }
    }
    var saveForReuse by remember { mutableStateOf(true) }
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var currentStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Signature") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (savedSigFiles.isNotEmpty()) {
                    Text(
                        text = "Saved signatures",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        savedSigFiles.take(3).forEach { file ->
                            val bmp by produceState<Bitmap?>(initialValue = null, file.absolutePath, file.lastModified()) {
                                value = withContext(Dispatchers.IO) {
                                    runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
                                }
                            }
                            if (bmp != null) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(52.dp)
                                        .background(Color.White, RoundedCornerShape(8.dp))
                                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = Color.White,
                                        onClick = {
                                            scope.launch {
                                                val bytes = withContext(Dispatchers.IO) {
                                                    runCatching { file.readBytes() }.getOrNull()
                                                }
                                                if (bytes != null) onConfirm(bytes)
                                            }
                                        },
                                        modifier = Modifier.matchParentSize()
                                    ) {
                                        Image(
                                            bitmap = bmp!!.asImageBitmap(),
                                            contentDescription = "Use saved signature",
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.fillMaxSize().padding(4.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                val refreshed = withContext(Dispatchers.IO) {
                                                    file.delete()
                                                    sigDir.listFiles { f -> f.extension == "png" }
                                                        ?.sortedByDescending { it.lastModified() }.orEmpty()
                                                }
                                                savedSigFiles = refreshed
                                            }
                                        },
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(20.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Delete,
                                            contentDescription = "Delete saved signature",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                }

                Text(
                    text = "Draw new signature",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp)
                        .background(Color.White, RoundedCornerShape(10.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { start -> currentStroke = listOf(start) },
                                onDrag = { change, _ ->
                                    change.consume()
                                    currentStroke = currentStroke + change.position
                                },
                                onDragEnd = {
                                    if (currentStroke.isNotEmpty()) {
                                        strokes.add(currentStroke)
                                        currentStroke = emptyList()
                                    }
                                }
                            )
                        }
                ) {
                    val all = strokes + listOfNotNull(currentStroke.takeIf { it.isNotEmpty() })
                    all.forEach { pts ->
                        if (pts.size > 1) {
                            val p = Path().apply {
                                moveTo(pts.first().x, pts.first().y)
                                pts.drop(1).forEach { lineTo(it.x, it.y) }
                            }
                            drawPath(
                                path = p,
                                color = Color.Black,
                                style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(
                            checked = saveForReuse,
                            onCheckedChange = { saveForReuse = it }
                        )
                        Text("Save for reuse", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { strokes.clear() }) { Text("Clear") }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = strokes.isNotEmpty(),
                onClick = {
                    val png = renderStrokesToPng(strokes)
                    if (saveForReuse) {
                        runCatching {
                            val existing = sigDir.listFiles { f -> f.extension == "png" }
                                ?.sortedBy { it.lastModified() }.orEmpty()
                            if (existing.size >= 3) {
                                existing.first().delete()
                            }
                            File(sigDir, "sig_${System.currentTimeMillis()}.png").writeBytes(png)
                        }
                    }
                    onConfirm(png)
                }
            ) { Text("Apply") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

private fun rotatePngTransparent(pngBytes: ByteArray, degrees: Float): ByteArray? {
    val src = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size) ?: return null
    return try {
        val matrix = android.graphics.Matrix().apply { postRotate(degrees) }
        val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        try {
            ByteArrayOutputStream().use { out ->
                rotated.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.toByteArray()
            }
        } finally {
            if (rotated !== src) rotated.recycle()
        }
    } finally {
        src.recycle()
    }
}

private fun renderStrokesToPng(strokes: List<List<Offset>>): ByteArray {
    val allPoints = strokes.flatten()
    if (allPoints.isEmpty()) {
        val empty = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        empty.compress(Bitmap.CompressFormat.PNG, 100, out)
        empty.recycle()
        return out.toByteArray()
    }

    val minX = allPoints.minOf { it.x }
    val maxX = allPoints.maxOf { it.x }
    val minY = allPoints.minOf { it.y }
    val maxY = allPoints.maxOf { it.y }

    val strokeWidthPx = 8f
    val pad = 20f
    val contentW = (maxX - minX).coerceAtLeast(1f)
    val contentH = (maxY - minY).coerceAtLeast(1f)
    val rawW = contentW + pad * 2f
    val rawH = contentH + pad * 2f

    // Scale up cleanly so rendered signature stays crisp on PDF pages
    val scale = (800f / maxOf(rawW, rawH)).coerceIn(1f, 3f)
    val bmpW = (rawW * scale).roundToInt().coerceAtLeast(32)
    val bmpH = (rawH * scale).roundToInt().coerceAtLeast(32)

    val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
    // Explicitly transparent background
    bmp.eraseColor(android.graphics.Color.TRANSPARENT)

    val canvas = AndroidCanvas(bmp)
    val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.BLACK
        style = AndroidPaint.Style.STROKE
        strokeWidth = strokeWidthPx * scale
        strokeCap = AndroidPaint.Cap.ROUND
        strokeJoin = AndroidPaint.Join.ROUND
    }
    strokes.forEach { pts ->
        if (pts.size > 1) {
            val path = AndroidPath().apply {
                moveTo((pts.first().x - minX + pad) * scale, (pts.first().y - minY + pad) * scale)
                pts.drop(1).forEach {
                    lineTo((it.x - minX + pad) * scale, (it.y - minY + pad) * scale)
                }
            }
            canvas.drawPath(path, paint)
        }
    }
    val out = ByteArrayOutputStream()
    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
    bmp.recycle()
    return out.toByteArray()
}

internal suspend fun renderPdfPagePreview(
    context: Context,
    pdfBytes: ByteArray,
    pageIndex: Int
): Bitmap? = withContext(Dispatchers.IO) {
    val tempFile = File.createTempFile("doxiva_preview_", ".pdf", context.cacheDir)
    try {
        tempFile.writeBytes(pdfBytes)
        ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                if (pageIndex !in 0 until renderer.pageCount) return@withContext null
                renderer.openPage(pageIndex).use { page ->
                    val bmp = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(android.graphics.Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            }
        }
    } catch (_: Throwable) {
        null
    } finally {
        tempFile.delete()
    }
}

private fun sharePdfViaIntent(context: Context, pdfBytes: ByteArray, fileName: String) {
    val exportDir = File(context.cacheDir, "pdf_exports").apply { mkdirs() }
    val safeName = fileName.trim().ifEmpty { "document.pdf" }
    val outFile = File(exportDir, safeName)
    outFile.writeBytes(pdfBytes)
    val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Share PDF"))
}

// Keep the PDF fixed while placing annotations. Outside placement, one drag
// turns one page without rendering extra copies of the PDF.
internal fun Modifier.verticalPageDrag(
    index: Int, count: Int, enabled: Boolean = true, onPage: (Int) -> Unit
): Modifier {
    if (!enabled || count < 2) return this
    return pointerInput(index, count) {
        val threshold = 40.dp.toPx()
        var distance = 0f
        detectVerticalDragGestures(
            onDragStart = { distance = 0f },
            onDragEnd = {
                if (distance <= -threshold && index < count - 1) onPage(index + 1)
                if (distance >= threshold && index > 0) onPage(index - 1)
            }
        ) { _, delta -> distance += delta }
    }
}
