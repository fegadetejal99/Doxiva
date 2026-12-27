package com.doxiva.app.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.lazy.LazyRow
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.zIndex
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import com.doxiva.core.data.pdf.DocumentExportService
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.repository.DocumentMetadataRepository
import com.doxiva.core.data.repository.DocumentPageRepository
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.data.repository.FolderRepository
import com.doxiva.core.data.processing.DocumentImageProcessor
import com.doxiva.core.data.reminder.DocumentReminderService
import com.doxiva.core.data.scan.CapturedPageDraft
import com.doxiva.core.data.scan.ImagePayload
import com.doxiva.core.data.scan.ImageSourceReader
import com.doxiva.core.data.storage.DocumentManagementCoordinator
import com.doxiva.core.data.storage.DocumentStorageCoordinator
import com.doxiva.core.model.Document
import com.doxiva.core.model.DocumentPage
import com.doxiva.core.model.Folder
import com.doxiva.core.model.ImageProcessingSettings
import com.doxiva.core.storage.StorageAdapter
import com.doxiva.core.ui.theme.DoxivaSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DocumentDetailScreen(
    documentId: String,
    documentRepository: DocumentRepository,
    pageRepository: DocumentPageRepository,
    folderRepository: FolderRepository,
    metadataRepository: DocumentMetadataRepository,
    storageAdapter: StorageAdapter,
    managementCoordinator: DocumentManagementCoordinator,
    storageCoordinator: DocumentStorageCoordinator,
    imageProcessor: DocumentImageProcessor,
    reminderService: DocumentReminderService,
    exportService: DocumentExportService,
    preferencesRepository: com.doxiva.core.data.repository.UserPreferencesRepository,
    onBack: () -> Unit,
    onOpenPdfTools: (String) -> Unit,
    onAddPages: (String) -> Unit = {},
    onOpenDocumentDetail: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var document by remember { mutableStateOf<Document?>(null) }
    val activeReminder by reminderService.observeReminder(documentId)
        .collectAsStateWithLifecycle(initialValue = null)
    val pages by pageRepository.observeByDocument(documentId)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val folders by folderRepository.observeAll()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val metadata by metadataRepository.observeMetadata(documentId)
        .collectAsStateWithLifecycle(initialValue = null)

    var showRenameDialog by remember { mutableStateOf(false) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var showMetadataDialog by remember { mutableStateOf(false) }
    var showReminderDialog by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var currentPageIndex by rememberSaveable { mutableIntStateOf(0) }
    var isGridPages by rememberSaveable { mutableStateOf(false) }
    var continuous by rememberSaveable { mutableStateOf(true) }
    var selectPages by remember { mutableStateOf(false) }
    var confirmPages by remember { mutableStateOf<Set<String>?>(null) }
    var fullScreenPageIndex by remember { mutableStateOf<Int?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var deletingPage by remember { mutableStateOf<DocumentPage?>(null) }
    var editingPage by remember { mutableStateOf<DocumentPage?>(null) }
    var isSavingEdit by remember { mutableStateOf(false) }
    var isRotatingPage by remember { mutableStateOf(false) }
    var previewVersion by remember { mutableIntStateOf(0) }

    // ── Page selection + extract state ───────────────────────────────────────
    var selectedPageIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val isPageSelectionMode = selectPages || selectedPageIds.isNotEmpty()
    var showExtractDestinationSheet by remember { mutableStateOf(false) }
    var extractTargetFolderId by remember { mutableStateOf<String?>(null) }
    var showExtractRemoveDialog by remember { mutableStateOf(false) }
    var isExtracting by remember { mutableStateOf(false) }
    // ─────────────────────────────────────────────────────────────────────────

    fun rotatePages(targets: List<DocumentPage>) {
        if (!isRotatingPage) {
            scope.launch {
                isRotatingPage = true
                try {
                    for (page in targets) {
                        val procRef = page.processedImagePath ?: page.originalImagePath
                        if (procRef != null) {
                            val baseSettings = ImageProcessingSettings.fromJson(page.processingSettingsJson)
                            val nextRotation = (page.rotationDegrees + 90) % 360
                            val nextSettings = baseSettings.copy(rotationDegrees = nextRotation)

                            val rotatedRes = withContext(Dispatchers.Default) {
                                when (val readRes = storageAdapter.read(procRef)) {
                                    is AppResult.Success -> {
                                        val srcBytes = readRes.data
                                        val srcBitmap = BitmapFactory.decodeByteArray(srcBytes, 0, srcBytes.size)
                                            ?: return@withContext AppResult.Error(
                                                com.doxiva.core.common.AppError.Storage("Unable to decode page image")
                                            )
                                        val matrix = android.graphics.Matrix().apply { postRotate(90f) }
                                        val rotated = Bitmap.createBitmap(
                                            srcBitmap, 0, 0, srcBitmap.width, srcBitmap.height, matrix, true
                                        )
                                        val out = java.io.ByteArrayOutputStream()
                                        rotated.compress(Bitmap.CompressFormat.JPEG, 92, out)
                                        val bytes = out.toByteArray()
                                        val w = rotated.width
                                        val h = rotated.height
                                        if (rotated !== srcBitmap) rotated.recycle()
                                        srcBitmap.recycle()
                                        AppResult.Success(Triple(bytes, w, h))
                                    }
                                    is AppResult.Error -> readRes
                                }
                            }

                            when (rotatedRes) {
                                is AppResult.Success -> {
                                    val (bytes, w, h) = rotatedRes.data
                                    val updated = storageCoordinator.updatePageProcessing(
                                        page = page,
                                        processedBytes = bytes,
                                        widthPx = w,
                                        heightPx = h,
                                        processingSettings = nextSettings
                                    )
                                    if (updated is AppResult.Error) {
                                        Toast.makeText(context, updated.error.message, Toast.LENGTH_LONG).show()
                                        return@launch
                                    }
                                    selectedPageIds = selectedPageIds - page.id
                                    previewVersion++
                                }
                                is AppResult.Error -> {
                                    Toast.makeText(context, rotatedRes.error.message, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                    if (selectedPageIds.isEmpty()) selectPages = false
                } finally {
                    isRotatingPage = false
                }
            }
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        showReminderDialog = true
    }

    var currentDocLoadError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(documentId) {
        currentDocLoadError = null
        when (val res = documentRepository.getById(documentId)) {
            is AppResult.Success -> document = res.data
            is AppResult.Error -> currentDocLoadError = res.error.message
        }
    }

    val currentDoc = document
    val dateFormat = remember { SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.US) }

    // Page selection back handler (higher priority)
    BackHandler(enabled = isGridPages) { isGridPages = false }
    BackHandler(enabled = isPageSelectionMode) {
        selectPages = false
        selectedPageIds = emptySet()
    }

    // ── Extract: copies pages to new doc, optionally removes from original ───
    fun performExtract(removeFromOriginal: Boolean) {
        val destination = extractTargetFolderId
        scope.launch {
            val doc = currentDoc ?: return@launch
            isExtracting = true
            try {
                when (val result = managementCoordinator.combinePages(
                    sourceIds = listOf(doc.id),
                    title = "${doc.title} – Extract",
                    folderId = destination,
                    pageIds = selectedPageIds,
                    removeFromOriginal = removeFromOriginal
                )) {
                    is AppResult.Success -> {
                        if (removeFromOriginal) {
                            document = (documentRepository.getById(doc.id) as? AppResult.Success)?.data ?: doc
                        }
                        selectedPageIds = emptySet()
                        selectPages = false
                        extractTargetFolderId = null
                        onOpenDocumentDetail(result.data)
                    }
                    is AppResult.Error -> Toast.makeText(context, result.error.message, Toast.LENGTH_LONG).show()
                }
            } finally {
                isExtracting = false
            }
        }
    }
    // ─────────────────────────────────────────────────────────────────────────

    fun chooseExtractDestination(folderId: String?) {
        extractTargetFolderId = folderId
        showExtractDestinationSheet = false
        if (selectedPageIds.size < pages.size) {
            showExtractRemoveDialog = true
        } else {
            performExtract(removeFromOriginal = false)
        }
    }

    Scaffold(
        topBar = {
            if (isPageSelectionMode) {
                // ── Contextual page-selection top bar ────────────────────────
                TopAppBar(
                    windowInsets = WindowInsets(0),
                    navigationIcon = {
                        IconButton(onClick = { selectPages = false; selectedPageIds = emptySet() }) {
                            Icon(Icons.Outlined.Close, contentDescription = "Clear selection")
                        }
                    },
                    title = {
                        Text(
                            text = "${selectedPageIds.size} ${if (selectedPageIds.size == 1) "page" else "pages"} selected",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    actions = {
                        TextButton(onClick = {
                            selectedPageIds = if (selectedPageIds.size == pages.size) emptySet() else pages.map { it.id }.toSet()
                        }) {
                            Text(if (selectedPageIds.size == pages.size) "Clear" else "Select all")
                        }
                    }
                )
                // ─────────────────────────────────────────────────────────────
            } else {
                TopAppBar(
                    windowInsets = WindowInsets(0),
                    title = {
                        Column(
                            modifier = if (currentDoc != null) {
                                Modifier.clickable { showRenameDialog = true }
                            } else {
                                Modifier
                            }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = currentDoc?.title ?: "Document",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (currentDoc != null) {
                                    Icon(
                                        imageVector = Icons.Outlined.Edit,
                                        contentDescription = "Rename document",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            currentDoc?.let { doc ->
                                val subtitle = buildList {
                                    add("${doc.pageCount}p")
                                    metadata?.category?.takeIf { it.isNotBlank() }?.let { add(it) }
                                        ?: doc.category?.takeIf { it.isNotBlank() }?.let { add(it) }
                                }.joinToString(" • ")
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { if (isGridPages) { isGridPages = false } else onBack() }) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        if (currentDoc != null) {
                            if (isGridPages) TextButton(onClick = { selectPages = true }) { Text("Select") }
                            IconButton(onClick = {
                                scope.launch {
                                    val nextFav = !currentDoc.isFavorite
                                    documentRepository.setFavorite(currentDoc.id, nextFav)
                                    document = currentDoc.copy(isFavorite = nextFav)
                                }
                            }) {
                                Icon(
                                    imageVector = if (currentDoc.isFavorite) Icons.Outlined.Star else Icons.Outlined.StarOutline,
                                    contentDescription = "Toggle favorite",
                                    tint = if (currentDoc.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                            }
                            IconButton(onClick = { showOverflowMenu = true }) {
                                Icon(Icons.Outlined.MoreVert, contentDescription = "More actions")
                                DropdownMenu(
                                    expanded = showOverflowMenu,
                                    onDismissRequest = { showOverflowMenu = false }
                                ) {
                                    DropdownMenuItem(text = { Text(if (continuous) "Horizontal paging" else "Vertical scrolling") },
                                        onClick = { showOverflowMenu = false; isGridPages = false; continuous = !continuous })
                                    DropdownMenuItem(text = { Text("Move to folder") },
                                        onClick = { showOverflowMenu = false; showMoveDialog = true })
                                    DropdownMenuItem(text = { Text("Document info") },
                                        onClick = { showOverflowMenu = false; showMetadataDialog = true })
                                    DropdownMenuItem(
                                        text = { Text("Share PDF directly") },
                                        onClick = {
                                            showOverflowMenu = false
                                            scope.launch {
                                                try {
                                                    val shared = shareDocuments(context, listOf(currentDoc), exportService, preferencesRepository)
                                                    if (shared is AppResult.Error) Toast.makeText(context, shared.error.message, Toast.LENGTH_LONG).show()
                                                } catch (e: Exception) {
                                                    Toast.makeText(context, "Could not share PDF", Toast.LENGTH_LONG).show()
                                                }
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Reminder") },
                                        onClick = {
                                            showOverflowMenu = false
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                            ) {
                                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                            } else {
                                                showReminderDialog = true
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Rename") },
                                        onClick = {
                                            showOverflowMenu = false
                                            showRenameDialog = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Duplicate") },
                                        onClick = {
                                            showOverflowMenu = false
                                            scope.launch { managementCoordinator.copyDocument(currentDoc.id) }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                        onClick = {
                                            showOverflowMenu = false
                                            showDeleteConfirm = true
                                        }
                                    )
                                }
                            }
                        }
                    }
                )
            }
        },
        bottomBar = {
            if (isPageSelectionMode) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    val enabled = selectedPageIds.isNotEmpty() && !isRotatingPage
                    TextButton(enabled = enabled, onClick = { rotatePages(pages.filter { it.id in selectedPageIds }) }) { Text("Rotate") }
                    TextButton(enabled = enabled, onClick = { showExtractDestinationSheet = true }) { Text("Extract") }
                    TextButton(enabled = enabled && selectedPageIds.size < pages.size,
                        onClick = { confirmPages = selectedPageIds }) { Text("Delete") }
                }
            } else if (currentDoc != null) {
                Surface(
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = DoxivaSpacing.sm, vertical = DoxivaSpacing.xs),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (pages.isNotEmpty()) {
                            CompactQuickActionButton(
                                icon = Icons.Outlined.Crop,
                                label = "Edit",
                                onClick = {
                                    editingPage = pages[currentPageIndex.coerceIn(0, pages.lastIndex)]
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        CompactQuickActionButton(
                            icon = Icons.Outlined.Share,
                            label = "Share",
                            onClick = { showExportSheet = true },
                            modifier = Modifier.weight(1f)
                        )
                        CompactQuickActionButton(
                            icon = Icons.Outlined.PictureAsPdf,
                            label = "PDF",
                            onClick = { onOpenPdfTools(currentDoc.id) },
                            modifier = Modifier.weight(1f)
                        )
                        CompactQuickActionButton(
                            icon = if (isGridPages) Icons.Outlined.ViewAgenda else Icons.Outlined.GridView,
                            label = if (isGridPages) "Read" else "Pages",
                            onClick = { isGridPages = !isGridPages },
                            modifier = Modifier.weight(1f)
                        )
                        CompactQuickActionButton(
                            icon = Icons.Outlined.AddAPhoto, label = "Add",
                            onClick = { onAddPages(currentDoc.id) }, modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        if (currentDoc == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                if (currentDocLoadError != null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = currentDocLoadError ?: "Document not found",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.height(DoxivaSpacing.sm))
                        TextButton(onClick = onBack) { Text("Back") }
                    }
                } else {
                    CircularProgressIndicator()
                }
            }
            return@Scaffold
        }

        if (pages.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No pages",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else if (isGridPages) {
            val gridState = rememberLazyGridState()
            val haptic = LocalHapticFeedback.current
            var draggingPageId by remember { mutableStateOf<String?>(null) }
            var draggingOffset by remember { mutableStateOf(Offset.Zero) }
            var localPages by remember { mutableStateOf(pages) }
            LaunchedEffect(pages, draggingPageId) {
                if (draggingPageId == null) {
                    localPages = pages
                }
            }

            fun persistPageOrder(newOrder: List<DocumentPage>) {
                val doc = currentDoc
                val orderChanged = newOrder.map { it.id } != pages.map { it.id }
                if (orderChanged) {
                    scope.launch {
                        val renumbered = newOrder.mapIndexed { i, p -> p.copy(pageOrder = i + 1) }
                        pageRepository.savePages(doc.id, renumbered)
                        val updatedDoc = doc.copy(updatedAt = System.currentTimeMillis())
                        documentRepository.save(updatedDoc)
                        document = updatedDoc
                    }
                }
            }

            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(DoxivaSpacing.sm)
                    .pointerInput(pages.size, isPageSelectionMode) {
                        // Drag-reorder is disabled while in page selection mode
                        if (pages.size <= 1 || isPageSelectionMode) return@pointerInput
                        detectDragGesturesAfterLongPress(
                            onDragStart = { startOffset ->
                                val hit = gridState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                                    item.key != "add_page_tile" &&
                                        startOffset.x >= item.offset.x &&
                                        startOffset.x <= item.offset.x + item.size.width &&
                                        startOffset.y >= item.offset.y &&
                                        startOffset.y <= item.offset.y + item.size.height
                                }
                                val id = hit?.key as? String
                                if (id != null) {
                                    draggingPageId = id
                                    draggingOffset = Offset.Zero
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                            },
                            onDragEnd = {
                                val finalOrder = localPages
                                draggingPageId = null
                                draggingOffset = Offset.Zero
                                persistPageOrder(finalOrder)
                            },
                            onDragCancel = {
                                draggingPageId = null
                                draggingOffset = Offset.Zero
                                localPages = pages
                            },
                            onDrag = { change, dragAmount ->
                                val activeId = draggingPageId ?: return@detectDragGesturesAfterLongPress
                                change.consume()
                                draggingOffset += dragAmount

                                val draggedInfo = gridState.layoutInfo.visibleItemsInfo
                                    .firstOrNull { it.key == activeId } ?: return@detectDragGesturesAfterLongPress
                                val dragCenterX = draggedInfo.offset.x + draggingOffset.x + draggedInfo.size.width / 2f
                                val dragCenterY = draggedInfo.offset.y + draggingOffset.y + draggedInfo.size.height / 2f

                                val targetInfo = gridState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                                    item.key != "add_page_tile" &&
                                        item.key != activeId &&
                                        dragCenterX >= item.offset.x &&
                                        dragCenterX <= item.offset.x + item.size.width &&
                                        dragCenterY >= item.offset.y &&
                                        dragCenterY <= item.offset.y + item.size.height
                                } ?: return@detectDragGesturesAfterLongPress

                                val targetId = targetInfo.key as? String ?: return@detectDragGesturesAfterLongPress
                                val fromIdx = localPages.indexOfFirst { it.id == activeId }
                                val toIdx = localPages.indexOfFirst { it.id == targetId }
                                if (fromIdx >= 0 && toIdx >= 0 && fromIdx != toIdx) {
                                    val mutable = localPages.toMutableList()
                                    val moved = mutable.removeAt(fromIdx)
                                    mutable.add(toIdx, moved)
                                    localPages = mutable
                                    draggingOffset += Offset(
                                        x = (draggedInfo.offset.x - targetInfo.offset.x).toFloat(),
                                        y = (draggedInfo.offset.y - targetInfo.offset.y).toFloat()
                                    )
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                            }
                        )
                    },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                gridItemsIndexed(localPages, key = { _, p -> p.id }) { idx, page ->
                    val isDragging = draggingPageId == page.id
                    val isPageSelected = page.id in selectedPageIds
                    SquarePageGridItem(
                        page = page,
                        pageNumber = idx + 1,
                        canMoveLeft = idx > 0,
                        canMoveRight = idx < localPages.lastIndex,
                        canDelete = localPages.size > 1,
                        previewVersion = previewVersion,
                        storageAdapter = storageAdapter,
                        isDragging = isDragging,
                        isSelected = isPageSelected,
                        isSelectionMode = isPageSelectionMode,
                        modifier = Modifier
                            .zIndex(if (isDragging) 2f else 0f)
                            .then(if (!isDragging) Modifier.animateItem() else Modifier)
                            .graphicsLayer {
                                if (isDragging) {
                                    translationX = draggingOffset.x
                                    translationY = draggingOffset.y
                                    scaleX = 1.05f
                                    scaleY = 1.05f
                                    alpha = 0.94f
                                    shadowElevation = 18f
                                }
                            },
                        onMoveLeft = {
                            if (idx > 0) {
                                scope.launch {
                                    val mutable = localPages.toMutableList()
                                    val moved = mutable.removeAt(idx)
                                    mutable.add(idx - 1, moved)
                                    localPages = mutable
                                    val renumbered = mutable.mapIndexed { i, p -> p.copy(pageOrder = i + 1) }
                                    pageRepository.savePages(currentDoc.id, renumbered)
                                    val updatedDoc = currentDoc.copy(updatedAt = System.currentTimeMillis())
                                    documentRepository.save(updatedDoc)
                                    document = updatedDoc
                                }
                            }
                        },
                        onMoveRight = {
                            if (idx < localPages.lastIndex) {
                                scope.launch {
                                    val mutable = localPages.toMutableList()
                                    val moved = mutable.removeAt(idx)
                                    mutable.add(idx + 1, moved)
                                    localPages = mutable
                                    val renumbered = mutable.mapIndexed { i, p -> p.copy(pageOrder = i + 1) }
                                    pageRepository.savePages(currentDoc.id, renumbered)
                                    val updatedDoc = currentDoc.copy(updatedAt = System.currentTimeMillis())
                                    documentRepository.save(updatedDoc)
                                    document = updatedDoc
                                }
                            }
                        },
                        onDelete = {
                            if (localPages.size > 1) {
                                deletingPage = page
                            }
                        },
                        onRotate = { rotatePages(listOf(page)) },
                        onClick = {
                            if (isPageSelectionMode) {
                                // In selection mode: tap toggles selection
                                selectedPageIds = if (isPageSelected) {
                                    selectedPageIds - page.id
                                } else {
                                    selectedPageIds + page.id
                                }
                            } else if (draggingPageId == null) {
                                // Read from the selected page in the current reading mode
                                currentPageIndex = idx
                                isGridPages = false
                            }
                        },
                        onSelect = { selectedPageIds = setOf(page.id) }
                    )
                }
                item(key = "add_page_tile") {
                    Card(
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(0.75f)
                            .clickable(enabled = !isPageSelectionMode) {
                                currentDoc?.let { onAddPages(it.id) }
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AddAPhoto,
                                    contentDescription = "Add pages",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(28.dp)
                                )
                                Text(
                                    text = "Add pages",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        } else if (!continuous) {
            val pager = rememberPagerState(initialPage = currentPageIndex.coerceIn(pages.indices), pageCount = { pages.size })
            val strip = rememberLazyListState()
            var zoomed by remember { mutableStateOf(false) }
            LaunchedEffect(pager.currentPage, pages.size) {
                currentPageIndex = pager.currentPage.coerceIn(pages.indices)
                zoomed = false
                if (strip.layoutInfo.visibleItemsInfo.none { it.index == currentPageIndex }) strip.scrollToItem(currentPageIndex)
            }
            LaunchedEffect(fullScreenPageIndex) {
                if (fullScreenPageIndex == null && pager.currentPage != currentPageIndex) {
                    pager.scrollToPage(currentPageIndex.coerceIn(pages.indices))
                }
            }
            Column(Modifier.fillMaxSize().padding(innerPadding), horizontalAlignment = Alignment.CenterHorizontally) {
                HorizontalPager(state = pager, userScrollEnabled = !zoomed, modifier = Modifier.weight(1f),
                    key = { pages[it].id }) { index ->
                    FullScreenZoomablePage(pages[index], index + 1, previewVersion, storageAdapter,
                        pager.currentPage == index, { if (pager.currentPage == index) zoomed = it },
                        { fullScreenPageIndex = index })
                }
                if (pages.size > 1) {
                    Text("Page ${pager.currentPage + 1} of ${pages.size}", style = MaterialTheme.typography.labelMedium)
                    LazyRow(state = strip, modifier = Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(pages, key = { _, page -> page.id }) { index, page ->
                            val bitmap by produceState<Bitmap?>(null, page, previewVersion) {
                                value = loadPageThumbnail(page, storageAdapter)
                            }
                            Surface(
                                modifier = Modifier.size(48.dp, 64.dp),
                                shape = RoundedCornerShape(6.dp),
                                border = if (pager.currentPage == index) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                                onClick = { scope.launch { pager.scrollToPage(index) } }
                            ) {
                                bitmap?.let { Image(it.asImageBitmap(), "Page ${index + 1}", contentScale = ContentScale.Fit) }
                            }
                        }
                    }
                }
            }
        } else {
            val listState = rememberLazyListState(
                initialFirstVisibleItemIndex = currentPageIndex.coerceIn(0, pages.lastIndex)
            )
            // Target the most visible page for Edit and Share, even when the previous
            // page still has a few pixels on screen.
            LaunchedEffect(listState, fullScreenPageIndex, pages.size) {
                if (fullScreenPageIndex != null) return@LaunchedEffect
                val target = currentPageIndex.coerceIn(pages.indices)
                if (listState.layoutInfo.visibleItemsInfo.none { it.index == target }) {
                    listState.scrollToItem(target)
                }
                androidx.compose.runtime.snapshotFlow {
                    val layout = listState.layoutInfo
                    layout.visibleItemsInfo.maxByOrNull {
                        minOf(it.offset + it.size, layout.viewportEndOffset) -
                            maxOf(it.offset, layout.viewportStartOffset)
                    }?.index
                }.collect { index -> if (index != null) currentPageIndex = index }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = DoxivaSpacing.sm, vertical = DoxivaSpacing.xs)
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(pages, key = { _, p -> p.id }) { pageIdx, page ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(0.75f)
                        ) {
                            DocumentPagePreviewItem(
                                page = page,
                                pageNumber = pageIdx + 1,
                                totalPages = pages.size,
                                previewVersion = previewVersion,
                                storageAdapter = storageAdapter,
                                onOpenFullScreen = {
                                    currentPageIndex = pageIdx
                                    fullScreenPageIndex = pageIdx
                                }
                            )
                        }
                    }
                }
                if (pages.size > 1) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                        tonalElevation = 2.dp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 12.dp)
                    ) {
                        Text(
                            text = "Page ${currentPageIndex + 1} of ${pages.size}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }

    val fsIndex = fullScreenPageIndex
    if (fsIndex != null && editingPage == null && pages.isNotEmpty() && currentDoc != null) {
        FullScreenPageViewer(
            documentTitle = currentDoc.title,
            pages = pages,
            vertical = continuous,
            initialPageIndex = fsIndex.coerceIn(0, pages.lastIndex),
            previewVersion = previewVersion,
            isRotating = isRotatingPage,
            storageAdapter = storageAdapter,
            onPageChanged = { newIdx ->
                currentPageIndex = newIdx
                fullScreenPageIndex = newIdx
            },
            onCropEnhance = { page -> editingPage = page },
            onRotate = { page -> rotatePages(listOf(page)) },
            onExportShare = { pageIdx ->
                currentPageIndex = pageIdx
                showExportSheet = true
            },
            onDelete = { page -> deletingPage = page },
            onDismiss = { fullScreenPageIndex = null }
        )
    }

    confirmPages?.let { ids ->
        AlertDialog(
            onDismissRequest = { confirmPages = null },
            title = { Text("Delete ${ids.size} selected pages?") },
            text = { Text("This removes the pages permanently. The remaining pages will be renumbered.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmPages = null
                    scope.launch {
                        when (val result = managementCoordinator.removePages(documentId, ids)) {
                            is AppResult.Error -> Toast.makeText(context, result.error.message, Toast.LENGTH_LONG).show()
                            is AppResult.Success -> {
                                selectedPageIds = emptySet()
                                selectPages = false
                                document = (documentRepository.getById(documentId) as? AppResult.Success)?.data ?: document
                            }
                        }
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmPages = null }) { Text("Cancel") } }
        )
    }

    // ── Extract: destination folder picker ───────────────────────────────────
    if (showExtractDestinationSheet && currentDoc != null) {
        MoveToFolderSheet(
            creatingDocument = true,
            documentTitle = "${selectedPageIds.size} ${if (selectedPageIds.size == 1) "page" else "pages"}",
            currentFolderId = currentDoc.folderId,
            folders = folders,
            onSelectFolder = { destinationId ->
                chooseExtractDestination(destinationId)
            },
            onCreateAndMove = { folderName ->
                scope.launch {
                    val now = System.currentTimeMillis()
                    val res = folderRepository.save(
                        Folder(name = folderName, parentId = currentDoc.folderId, createdAt = now, updatedAt = now)
                    )
                    showExtractDestinationSheet = false
                    when (res) {
                        is AppResult.Success -> chooseExtractDestination(res.data.id)
                        is AppResult.Error -> Toast.makeText(context, res.error.message, Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onDismiss = { showExtractDestinationSheet = false }
        )
    }
    // ─────────────────────────────────────────────────────────────────────────

    // ── Extract: remove-from-original dialog ─────────────────────────────────
    if (showExtractRemoveDialog && currentDoc != null) {
        val count = selectedPageIds.size
        AlertDialog(
            onDismissRequest = { showExtractRemoveDialog = false },
            title = { Text("Remove from \"${currentDoc.title}\"?") },
            text = {
                Text(
                    "Remove the $count ${if (count == 1) "page" else "pages"} from the original document, " +
                        "or keep them and just create a copy?"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showExtractRemoveDialog = false
                    performExtract(true)
                }) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showExtractRemoveDialog = false
                    performExtract(false)
                }) {
                    Text("Keep in original")
                }
            }
        )
    }
    // ─────────────────────────────────────────────────────────────────────────

    // ── Extract: in-progress overlay ─────────────────────────────────────────
    if (isExtracting) {
        Dialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
        ) {
            Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
                Column(
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(14.dp))
                    Text("Extracting pages…", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
    // ─────────────────────────────────────────────────────────────────────────

    if (showReminderDialog && currentDoc != null) {
        AlertDialog(
            onDismissRequest = { showReminderDialog = false },
            title = { Text("Expiry / Renewal Reminder") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)) {
                    Text(
                        text = activeReminder?.let {
                            "Current reminder: ${dateFormat.format(Date(it.triggerAt))}"
                        } ?: "Choose when to be notified about this document:",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    listOf(7L to "In 7 days", 30L to "In 30 days", 90L to "In 90 days").forEach { (days, label) ->
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    reminderService.scheduleReminder(currentDoc.id, currentDoc.title, days)
                                    showReminderDialog = false
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(label)
                        }
                    }
                    OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                        val today = java.util.Calendar.getInstance()
                        android.app.DatePickerDialog(context, { _, year, month, day ->
                            val date = java.util.Calendar.getInstance().apply {
                                set(year, month, day, 9, 0, 0)
                            }
                            scope.launch {
                                val result = reminderService.scheduleAt(currentDoc.id, currentDoc.title, date.timeInMillis)
                                if (result is AppResult.Error) Toast.makeText(context, result.error.message, Toast.LENGTH_LONG).show()
                                else showReminderDialog = false
                            }
                        }, today.get(java.util.Calendar.YEAR), today.get(java.util.Calendar.MONTH),
                            today.get(java.util.Calendar.DAY_OF_MONTH)).apply {
                                datePicker.minDate = today.apply { add(java.util.Calendar.DATE, 1) }.timeInMillis
                            }.show()
                    }) { Text("Choose a date") }
                    if (activeReminder != null) {
                        TextButton(
                            onClick = {
                                scope.launch {
                                    reminderService.cancelReminder(currentDoc.id)
                                    showReminderDialog = false
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Clear Reminder")
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showReminderDialog = false }) { Text("Close") }
            }
        )
    }

    if (showRenameDialog && currentDoc != null) {
        var newTitle by remember { mutableStateOf(currentDoc.title) }
        val focusRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("Rename Document") },
            text = {
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val res = documentRepository.rename(currentDoc.id, newTitle)
                        if (res is AppResult.Success) {
                            document = currentDoc.copy(title = newTitle.trim())
                        }
                        showRenameDialog = false
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showMoveDialog && currentDoc != null) {
        MoveToFolderSheet(
            documentTitle = currentDoc.title,
            currentFolderId = currentDoc.folderId,
            folders = folders,
            onSelectFolder = { destinationId ->
                scope.launch {
                    documentRepository.moveToFolder(currentDoc.id, destinationId)
                    document = currentDoc.copy(folderId = destinationId)
                    showMoveDialog = false
                }
            },
            onCreateAndMove = { folderName ->
                scope.launch {
                    val now = System.currentTimeMillis()
                    val created = folderRepository.save(Folder(name = folderName, parentId = null, createdAt = now, updatedAt = now))
                    if (created is AppResult.Success) {
                        documentRepository.moveToFolder(currentDoc.id, created.data.id)
                        document = currentDoc.copy(folderId = created.data.id)
                    }
                    showMoveDialog = false
                }
            },
            onDismiss = { showMoveDialog = false }
        )
    }

    if (showMetadataDialog && currentDoc != null) {
        MetadataReviewDialog(
            documentId = currentDoc.id,
            initialTitle = currentDoc.title,
            existingMetadata = metadata,
            onSave = { confirmed ->
                scope.launch {
                    metadataRepository.saveMetadata(confirmed)
                    val newTitle = confirmed.title ?: currentDoc.title
                    val updatedDoc = currentDoc.copy(
                        title = newTitle,
                        category = confirmed.category,
                        tags = confirmed.tags,
                        updatedAt = System.currentTimeMillis()
                    )
                    documentRepository.save(updatedDoc)
                    document = updatedDoc
                    showMetadataDialog = false
                }
            },
            onDismiss = { showMetadataDialog = false }
        )
    }

    if (showExportSheet && currentDoc != null) {
        val wmEnabled = preferencesRepository.watermarkOnShareEnabled.collectAsStateWithLifecycle(initialValue = false).value
        val wmText = preferencesRepository.watermarkText.collectAsStateWithLifecycle(initialValue = "For verification only").value
        ExportBottomSheet(
            documentId = currentDoc.id,
            documentTitle = currentDoc.title,
            pageCount = pages.size.coerceAtLeast(currentDoc.pageCount),
            initialPageIndex = currentPageIndex,
            exportService = exportService,
            defaultWatermarkEnabled = wmEnabled,
            defaultWatermarkText = wmText,
            onDismiss = { showExportSheet = false }
        )
    }

    if (showDeleteConfirm && currentDoc != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Move to Trash?") },
            text = { Text("\"${currentDoc.title}\" will be moved to Trash and can be restored later.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        documentRepository.softDelete(currentDoc.id)
                        showDeleteConfirm = false
                        onBack()
                    }
                }) { Text("Move to Trash") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }

    deletingPage?.let { pageToDelete ->
        AlertDialog(
            onDismissRequest = { deletingPage = null },
            title = { Text("Delete Page?") },
            text = { Text("This page will be permanently removed from this document.") },
            confirmButton = {
                TextButton(onClick = {
                    val doc = currentDoc
                    deletingPage = null
                    if (doc != null && pages.size > 1) {
                        scope.launch {
                            when (val result = managementCoordinator.removePages(doc.id, setOf(pageToDelete.id))) {
                                is AppResult.Error -> Toast.makeText(context, result.error.message, Toast.LENGTH_LONG).show()
                                is AppResult.Success -> {
                                    document = (documentRepository.getById(doc.id) as? AppResult.Success)?.data ?: document
                                    currentPageIndex = currentPageIndex.coerceAtMost((pages.size - 1).coerceAtLeast(0))
                                    if (fullScreenPageIndex != null) fullScreenPageIndex = currentPageIndex
                                }
                            }
                        }
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deletingPage = null }) { Text("Cancel") }
            }
        )
    }

    val pageToEdit = editingPage
    if (pageToEdit != null) {
        val originalReader = remember(storageAdapter) {
            object : ImageSourceReader {
                override suspend fun readOriginalBytes(sourceUri: String): AppResult<ImagePayload> {
                    return when (val res = storageAdapter.read(sourceUri)) {
                        is AppResult.Success -> {
                            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(res.data, 0, res.data.size, opts)
                            val ext = sourceUri.substringAfterLast('.', "jpg").lowercase()
                            AppResult.Success(
                                ImagePayload(
                                    bytes = res.data,
                                    extension = ext,
                                    widthPx = opts.outWidth.takeIf { it > 0 },
                                    heightPx = opts.outHeight.takeIf { it > 0 }
                                )
                            )
                        }
                        is AppResult.Error -> res
                    }
                }
            }
        }
        val initialSettings = remember(pageToEdit.id, pageToEdit.processingSettingsJson) {
            ImageProcessingSettings.fromJson(pageToEdit.processingSettingsJson)
                .copy(rotationDegrees = pageToEdit.rotationDegrees)
        }
        val draft = remember(pageToEdit.id, pageToEdit.originalImagePath, initialSettings) {
            CapturedPageDraft(
                id = pageToEdit.id,
                sourceUri = pageToEdit.originalImagePath ?: pageToEdit.processedImagePath.orEmpty(),
                widthPx = pageToEdit.widthPx,
                heightPx = pageToEdit.heightPx,
                processingSettings = initialSettings
            )
        }
        val applySettingsToPages: (List<DocumentPage>, ImageProcessingSettings) -> Unit = { targets, newSettings ->
            if (!isSavingEdit) {
                scope.launch {
                    isSavingEdit = true
                    var failedMsg: String? = null
                    for (target in targets) {
                        val origRef = target.originalImagePath ?: target.processedImagePath
                        if (origRef == null) continue
                        when (val origRes = storageAdapter.read(origRef)) {
                            is AppResult.Success -> {
                                when (val procRes = imageProcessor.processImage(origRes.data, newSettings)) {
                                    is AppResult.Success -> {
                                        val saveRes = storageCoordinator.updatePageProcessing(
                                            page = target,
                                            processedBytes = procRes.data.bytes,
                                            widthPx = procRes.data.widthPx,
                                            heightPx = procRes.data.heightPx,
                                            processingSettings = newSettings
                                        )
                                        if (saveRes is AppResult.Error) failedMsg = saveRes.error.message
                                    }
                                    is AppResult.Error -> failedMsg = procRes.error.message
                                }
                            }
                            is AppResult.Error -> failedMsg = origRes.error.message
                        }
                    }
                    previewVersion++
                    currentDoc?.let { doc ->
                        val updatedDoc = doc.copy(updatedAt = System.currentTimeMillis())
                        documentRepository.save(updatedDoc)
                        document = updatedDoc
                    }
                    isSavingEdit = false
                    editingPage = null
                    if (failedMsg != null) {
                        Toast.makeText(context, failedMsg, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        PageEnhanceEditor(
            page = draft,
            imageReader = originalReader,
            imageProcessor = imageProcessor,
            allowApplyAll = pages.size > 1,
            initialCropMode = true,
            onApplyToPage = { newSettings -> applySettingsToPages(listOf(pageToEdit), newSettings) },
            onApplyToAll = { newSettings -> applySettingsToPages(pages, newSettings) },
            onDismiss = { if (!isSavingEdit) editingPage = null }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SquarePageGridItem(
    page: DocumentPage,
    pageNumber: Int,
    canMoveLeft: Boolean,
    canMoveRight: Boolean,
    canDelete: Boolean,
    previewVersion: Int,
    storageAdapter: StorageAdapter,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onRotate: () -> Unit,
    onDelete: () -> Unit,
    onClick: () -> Unit,
    onSelect: () -> Unit,
    isSelected: Boolean = false,
    isSelectionMode: Boolean = false,
    isDragging: Boolean = false,
    modifier: Modifier = Modifier
) {
    var showMenu by remember { mutableStateOf(false) }
    val bitmap by produceState<Bitmap?>(initialValue = null, page.id, page.processedImagePath, page.originalImagePath, previewVersion) {
        val ref = page.processedImagePath ?: page.originalImagePath ?: return@produceState
        val bytesRes = storageAdapter.read(ref)
        if (bytesRes is AppResult.Success) {
            value = withContext(Dispatchers.Default) {
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                BitmapFactory.decodeByteArray(bytesRes.data, 0, bytesRes.data.size, opts)
            }
        }
    }
    // Page selection animations
    val pageSelectionScale by animateFloatAsState(
        targetValue = if (isSelected) 0.97f else 1f,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "pageSelectionScale"
    )
    val pageSelectionBorderWidth by animateDpAsState(
        targetValue = if (isSelected) 3.dp else 0.dp,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "pageSelectionBorderWidth"
    )
    val pageSelectionElevation by animateDpAsState(
        targetValue = if (isSelected) 8.dp else 0.dp,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "pageSelectionElevation"
    )

    Card(
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = pageSelectionBorderWidth,
            color = if (isSelected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.9f)
            } else {
                Color.Transparent
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = pageSelectionElevation),
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(0.75f)
            .graphicsLayer {
                scaleX = pageSelectionScale
                scaleY = pageSelectionScale
            }
            .clickable(enabled = !isDragging, onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceVariant),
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
                CircularProgressIndicator(strokeWidth = 2.dp)
            }

            // Selection tint overlay with animation
            val overlayAlpha by animateFloatAsState(
                targetValue = if (isSelected) 0.22f else 0f,
                animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
                label = "overlayAlpha"
            )
            if (isSelected) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
                                )
                            )
                        )
                        .alpha(overlayAlpha)
                )
            }

            // Bottom bar: page number badge + overflow menu (hidden in selection mode)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(Color(0x73000000))
                    .padding(start = 8.dp, end = 2.dp, top = 1.dp, bottom = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = String.format(Locale.US, "%02d", pageNumber),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White
                )
                if (!isSelectionMode) {
                    Box {
                        IconButton(
                            onClick = { showMenu = true },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MoreVert,
                                contentDescription = "Page actions",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Select pages") },
                                onClick = { showMenu = false; onSelect() }
                            )
                            DropdownMenuItem(
                                text = { Text("Rotate 90°") },
                                onClick = { showMenu = false; onRotate() }
                            )
                            if (canMoveLeft) {
                                DropdownMenuItem(
                                    text = { Text("Move Left") },
                                    onClick = { showMenu = false; onMoveLeft() }
                                )
                            }
                            if (canMoveRight) {
                                DropdownMenuItem(
                                    text = { Text("Move Right") },
                                    onClick = { showMenu = false; onMoveRight() }
                                )
                            }
                            if (canDelete) {
                                DropdownMenuItem(
                                    text = { Text("Delete Page", color = MaterialTheme.colorScheme.error) },
                                    onClick = { showMenu = false; onDelete() }
                                )
                            }
                        }
                    }
                }
            }

            // Selection indicator icon (top-right corner) - Improved design
            if (isSelectionMode) {
                val indicatorScale by animateFloatAsState(
                    targetValue = if (isSelected) 1.15f else 0.9f,
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                    label = "indicatorScale"
                )
                val indicatorSize by animateDpAsState(
                    targetValue = if (isSelected) 28.dp else 22.dp,
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                    label = "indicatorSize"
                )
                val indicatorElevation by animateDpAsState(
                    targetValue = if (isSelected) 4.dp else 1.dp,
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                    label = "indicatorElevation"
                )

                Surface(
                    shape = CircleShape,
                    tonalElevation = indicatorElevation,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(indicatorSize)
                        .graphicsLayer {
                            scaleX = indicatorScale
                            scaleY = indicatorScale
                        }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                brush = if (isSelected) {
                                    Brush.radialGradient(
                                        colors = listOf(
                                            MaterialTheme.colorScheme.primary,
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                                        )
                                    )
                                } else {
                                    Brush.radialGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = 0.95f),
                                            Color.White.copy(alpha = 0.8f)
                                        )
                                    )
                                },
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isSelected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                            contentDescription = if (isSelected) "Selected" else "Not selected",
                            tint = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.size(if (isSelected) 20.dp else 16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactQuickActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DocumentPagePreviewItem(
    page: DocumentPage,
    pageNumber: Int,
    totalPages: Int,
    previewVersion: Int,
    storageAdapter: StorageAdapter,
    onOpenFullScreen: () -> Unit
) {
    var loadError by remember(page.id) { mutableStateOf<String?>(null) }
    var isLoading by remember(page.id) { mutableStateOf(true) }
    var scale by remember(page.id) { mutableFloatStateOf(1f) }
    var offsetX by remember(page.id) { mutableFloatStateOf(0f) }
    var offsetY by remember(page.id) { mutableFloatStateOf(0f) }

    val bitmap by produceState<Bitmap?>(initialValue = null, page.id, page.processedImagePath, page.originalImagePath, previewVersion) {
        isLoading = true
        loadError = null
        val ref = page.processedImagePath ?: page.originalImagePath
        if (ref == null) {
            loadError = "Page file reference is missing"
            isLoading = false
            return@produceState
        }
        when (val bytesRes = storageAdapter.read(ref)) {
            is AppResult.Success -> {
                val decoded = withContext(Dispatchers.Default) {
                    val bytes = bytesRes.data
                    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                }
                if (decoded == null) {
                    loadError = "Unable to decode page image"
                }
                value = decoded
            }
            is AppResult.Error -> {
                loadError = bytesRes.error.message
            }
        }
        isLoading = false
    }

    Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().padding(DoxivaSpacing.xs)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                    .clipToBounds()
                    .pointerInput(page.id) {
                        detectTapGestures(
                            onTap = {
                                if (scale <= 1.05f) {
                                    onOpenFullScreen()
                                }
                            },
                            onDoubleTap = {
                                if (scale > 1.1f) {
                                    scale = 1f
                                    offsetX = 0f
                                    offsetY = 0f
                                } else {
                                    onOpenFullScreen()
                                }
                            }
                        )
                    }
                    .pointerInput(page.id) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            do {
                                val event = awaitPointerEvent()
                                val pointerCount = event.changes.count { it.pressed }
                                if (pointerCount >= 2 || scale > 1.05f) {
                                    val zoomChange = event.calculateZoom()
                                    val panChange = event.calculatePan()
                                    val nextScale = (scale * zoomChange).coerceIn(1f, 4f)
                                    scale = nextScale
                                    if (nextScale > 1f) {
                                        offsetX += panChange.x
                                        offsetY += panChange.y
                                    } else {
                                        offsetX = 0f
                                        offsetY = 0f
                                    }
                                    event.changes.forEach { it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                when {
                    isLoading -> CircularProgressIndicator()
                    loadError != null -> Text(
                        text = loadError ?: "Preview unavailable",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(DoxivaSpacing.md)
                    )
                    bitmap != null -> Image(
                        bitmap = bitmap!!.asImageBitmap(),
                        contentDescription = "Page $pageNumber",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offsetX,
                                translationY = offsetY
                            )
                    )
                }
                if (bitmap != null) {
                    Surface(
                        onClick = onOpenFullScreen,
                        shape = CircleShape,
                        color = Color(0x88000000),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(32.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.OpenInFull,
                                contentDescription = "Open full screen",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun FullScreenPageViewer(
    documentTitle: String,
    pages: List<DocumentPage>,
    initialPageIndex: Int = 0,
    previewVersion: Int = 0,
    isRotating: Boolean = false,
    storageAdapter: StorageAdapter,
    vertical: Boolean = true,
    readOnly: Boolean = false,
    onPageChanged: (Int) -> Unit = {},
    onCropEnhance: (DocumentPage) -> Unit = {},
    onRotate: (DocumentPage) -> Unit = {},
    onExportShare: (Int) -> Unit = {},
    onDelete: (DocumentPage) -> Unit = {},
    onDismiss: () -> Unit
) {
    val pagerState = rememberPagerState(
        initialPage = initialPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0)),
        pageCount = { pages.size }
    )
    var showChrome by remember { mutableStateOf(true) }
    var isCurrentZoomed by remember { mutableStateOf(false) }

    LaunchedEffect(pagerState.currentPage) {
        isCurrentZoomed = false
        onPageChanged(pagerState.currentPage)
    }

    val activeIdx = pagerState.currentPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    val activePage = pages[activeIdx]

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            val pageContent: @Composable (Int) -> Unit = { pageIdx ->
                val page = pages[pageIdx]
                FullScreenZoomablePage(
                    page = page,
                    pageNumber = pageIdx + 1,
                    previewVersion = previewVersion,
                    storageAdapter = storageAdapter,
                    isActive = pageIdx == activeIdx,
                    onZoomChanged = { zoomed ->
                        if (pageIdx == activeIdx) isCurrentZoomed = zoomed
                    },
                    onSingleTap = { showChrome = !showChrome }
                )
            }

            if (vertical) {
                androidx.compose.foundation.pager.VerticalPager(
                    state = pagerState, userScrollEnabled = !isCurrentZoomed, modifier = Modifier.fillMaxSize()
                ) { pageContent(it) }
            } else {
                HorizontalPager(
                    state = pagerState, userScrollEnabled = !isCurrentZoomed, modifier = Modifier.fillMaxSize()
                ) { pageContent(it) }
            }

            AnimatedVisibility(
                visible = showChrome,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Surface(
                    color = Color(0xCC000000),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onDismiss) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "Close full screen",
                                tint = Color.White
                            )
                        }
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = documentTitle,
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Page ${activeIdx + 1} of ${pages.size}",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xCCFFFFFF)
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = showChrome && !readOnly,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                Surface(
                    color = Color(0xCC000000),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FullScreenActionButton(
                            icon = Icons.Outlined.Crop,
                            label = "Crop / Filter",
                            onClick = { onCropEnhance(activePage) },
                            modifier = Modifier.weight(1f)
                        )
                        FullScreenActionButton(
                            icon = Icons.AutoMirrored.Outlined.RotateRight,
                            label = if (isRotating) "Rotating…" else "Rotate",
                            enabled = !isRotating,
                            onClick = { onRotate(activePage) },
                            modifier = Modifier.weight(1f)
                        )
                        FullScreenActionButton(
                            icon = Icons.Outlined.Share,
                            label = "Share",
                            onClick = { onExportShare(activeIdx) },
                            modifier = Modifier.weight(1f)
                        )
                        if (pages.size > 1) {
                            FullScreenActionButton(
                                icon = Icons.Outlined.Delete,
                                label = "Delete",
                                tint = Color(0xFFFF6B6B),
                                onClick = { onDelete(activePage) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FullScreenActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = Color.White
) {
    Column(
        modifier = modifier
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) tint else tint.copy(alpha = 0.4f),
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) tint else tint.copy(alpha = 0.4f),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun FullScreenZoomablePage(
    page: DocumentPage,
    pageNumber: Int,
    previewVersion: Int,
    storageAdapter: StorageAdapter,
    isActive: Boolean,
    onZoomChanged: (Boolean) -> Unit,
    onSingleTap: () -> Unit
) {
    var loadError by remember(page.id) { mutableStateOf<String?>(null) }
    var isLoading by remember(page.id) { mutableStateOf(true) }
    var scale by remember(page.id) { mutableFloatStateOf(1f) }
    var offsetX by remember(page.id) { mutableFloatStateOf(0f) }
    var offsetY by remember(page.id) { mutableFloatStateOf(0f) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(isActive) {
        if (!isActive && scale != 1f) {
            scale = 1f
            offsetX = 0f
            offsetY = 0f
        }
    }

    LaunchedEffect(scale) {
        onZoomChanged(scale > 1.05f)
    }

    val bitmap by produceState<Bitmap?>(initialValue = null, page.id, page.processedImagePath, page.originalImagePath, previewVersion) {
        isLoading = true
        loadError = null
        val ref = page.processedImagePath ?: page.originalImagePath
        if (ref == null) {
            loadError = "Page file reference is missing"
            isLoading = false
            return@produceState
        }
        when (val bytesRes = storageAdapter.read(ref)) {
            is AppResult.Success -> {
                val decoded = withContext(Dispatchers.Default) {
                    val bytes = bytesRes.data
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
                    var sample = 1
                    while (maxDim / sample > 2400) {
                        sample *= 2
                    }
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                }
                if (decoded == null) {
                    loadError = "Unable to decode page image"
                }
                value = decoded
            }
            is AppResult.Error -> {
                loadError = bytesRes.error.message
            }
        }
        isLoading = false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .clipToBounds()
            .pointerInput(page.id) {
                detectTapGestures(
                    onTap = { onSingleTap() },
                    onDoubleTap = {
                        if (scale > 1.1f) {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        } else {
                            scale = 2.5f
                        }
                    }
                )
            }
            .pointerInput(page.id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pointerCount = event.changes.count { it.pressed }
                        if (pointerCount >= 2 || scale > 1.05f) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val nextScale = (scale * zoomChange).coerceIn(1f, 5f)
                            scale = nextScale
                            if (nextScale > 1f) {
                                val maxX = containerSize.width * (nextScale - 1f) / 2f
                                val maxY = containerSize.height * (nextScale - 1f) / 2f
                                offsetX = (offsetX + panChange.x).coerceIn(-maxX, maxX)
                                offsetY = (offsetY + panChange.y).coerceIn(-maxY, maxY)
                            } else {
                                offsetX = 0f
                                offsetY = 0f
                            }
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        when {
            isLoading -> CircularProgressIndicator(color = Color.White)
            loadError != null -> Text(
                text = loadError ?: "Preview unavailable",
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFFF8A80),
                modifier = Modifier.padding(DoxivaSpacing.md)
            )
            bitmap != null -> Image(
                bitmap = bitmap!!.asImageBitmap(),
                contentDescription = "Page $pageNumber full screen",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offsetX,
                        translationY = offsetY
                    )
            )
        }
    }
}
