package com.doxiva.app.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.draw.clip
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.pdf.DocumentExportService
import com.doxiva.core.data.repository.DocumentPageRepository
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.data.repository.FolderRepository
import com.doxiva.core.data.repository.UserPreferencesRepository
import com.doxiva.core.data.search.SearchRepository
import com.doxiva.core.data.storage.DocumentManagementCoordinator
import com.doxiva.core.data.storage.DocumentStorageCoordinator
import com.doxiva.core.model.Document
import com.doxiva.core.model.Folder
import com.doxiva.core.model.ViewDensity
import com.doxiva.core.storage.StorageAdapter
import com.doxiva.core.ui.theme.DoxivaSpacing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val FolderTint = Color(0xFFE5B342)

enum class DocumentSortOption(val label: String) {
    MODIFIED_DESC("Newest First"),
    NAME_ASC("Title A–Z"),
    CREATED_DESC("Created First")
}

internal fun formatCompactDocMeta(doc: Document): String {
    val dateFmt = SimpleDateFormat("dd/MM/yy", Locale.US)
    val dateStr = dateFmt.format(Date(doc.documentDate ?: doc.updatedAt))
    val parts = buildList {
        add(dateStr)
        val cat = doc.category?.takeIf { it.isNotBlank() }
        if (cat != null) add(cat) else add("${doc.pageCount}p")
    }
    return parts.joinToString(" • ")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentsScreen(
    documentRepository: DocumentRepository,
    pageRepository: DocumentPageRepository,
    storageAdapter: StorageAdapter,
    folderRepository: FolderRepository,
    preferencesRepository: UserPreferencesRepository,
    managementCoordinator: DocumentManagementCoordinator,
    storageCoordinator: DocumentStorageCoordinator,
    exportService: DocumentExportService,
    searchRepository: SearchRepository,
    onOpenDocumentDetail: (String) -> Unit,
    onOpenPdfTools: (String?) -> Unit,
    onOpenSettings: () -> Unit,
    onImportFiles: (List<Uri>, String?) -> Unit = { _, _ -> },
    onSelectionChange: (Boolean) -> Unit = {},
    onScanInFolder: (String) -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val allDocs by documentRepository.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val deletedDocs by documentRepository.observeDeleted().collectAsStateWithLifecycle(initialValue = emptyList())
    val allFolders by folderRepository.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val viewDensity by preferencesRepository.viewDensity.collectAsStateWithLifecycle(initialValue = ViewDensity.COMPACT_LIST)

    var currentFolderId by remember { mutableStateOf<String?>(null) }
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            onImportFiles(uris, currentFolderId)
        }
    }
    var showTrash by remember { mutableStateOf(false) }
    var isSearchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    val searchFocusRequester = remember { FocusRequester() }
    var sortOption by remember { mutableStateOf(DocumentSortOption.MODIFIED_DESC) }
    var showHeaderMenu by remember { mutableStateOf(false) }

    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var renamingFolder by remember { mutableStateOf<Folder?>(null) }
    var deletingFolder by remember { mutableStateOf<Folder?>(null) }

    var renamingDoc by remember { mutableStateOf<Document?>(null) }
    var movingDoc by remember { mutableStateOf<Document?>(null) }
    var exportingDoc by remember { mutableStateOf<Document?>(null) }
    var deletingDoc by remember { mutableStateOf<Document?>(null) }
    var hardDeletingDocId by remember { mutableStateOf<String?>(null) }
    var showEmptyTrashDialog by remember { mutableStateOf(false) }

    // ── Selection + merge state ──────────────────────────────────────────────
    var selectedDocIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val isSelectionMode = selectedDocIds.isNotEmpty()
    var showDeleteSelection by remember { mutableStateOf(false) }
    var deletingSelection by remember { mutableStateOf(false) }
    DisposableEffect(isSelectionMode) {
        onSelectionChange(isSelectionMode)
        onDispose { onSelectionChange(false) }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val showFeedback: (AppResult<*>, String?) -> Unit = { res, okMsg ->
        scope.launch {
            if (res is AppResult.Error) {
                snackbarHostState.showSnackbar(res.error.message)
            } else if (okMsg != null) {
                snackbarHostState.showSnackbar(okMsg)
            }
        }
    }

    val folderMap = remember(allFolders) { allFolders.associateBy { it.id } }
    val breadcrumbs = remember(currentFolderId, folderMap) {
        val trail = mutableListOf<Folder>()
        var cursor = currentFolderId
        val visited = mutableSetOf<String>()
        while (cursor != null && visited.add(cursor)) {
            val f = folderMap[cursor] ?: break
            trail.add(0, f)
            cursor = f.parentId
        }
        trail
    }

    val trimmedQuery = searchQuery.trim().lowercase()
    var metadataMatchIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(trimmedQuery, allDocs) {
        metadataMatchIds = if (trimmedQuery.isEmpty()) {
            emptySet()
        } else {
            when (val res = searchRepository.searchMetadataOnly(trimmedQuery)) {
                is AppResult.Success -> res.data.map { it.document.id }.toSet()
                is AppResult.Error -> emptySet()
            }
        }
    }

    val childFolders = remember(allFolders, currentFolderId, showTrash, trimmedQuery) {
        if (showTrash) emptyList()
        else allFolders
            .filter { it.parentId == currentFolderId }
            .filter { trimmedQuery.isEmpty() || it.name.lowercase().contains(trimmedQuery) }
            .sortedBy { it.name.lowercase() }
    }

    val scopedDocs = remember(allDocs, deletedDocs, currentFolderId, showTrash, sortOption, trimmedQuery, metadataMatchIds) {
        val base = if (showTrash) deletedDocs else allDocs.filter { it.folderId == currentFolderId }
        val filtered = if (trimmedQuery.isEmpty()) {
            base
        } else {
            base.filter { doc ->
                doc.title.lowercase().contains(trimmedQuery) ||
                    doc.category?.lowercase()?.contains(trimmedQuery) == true ||
                    doc.documentType.lowercase().contains(trimmedQuery) ||
                    doc.description?.lowercase()?.contains(trimmedQuery) == true ||
                    doc.tags.any { it.lowercase().contains(trimmedQuery) } ||
                    doc.id in metadataMatchIds
            }
        }
        when (sortOption) {
            DocumentSortOption.MODIFIED_DESC -> filtered.sortedByDescending { it.updatedAt }
            DocumentSortOption.CREATED_DESC -> filtered.sortedByDescending { it.createdAt }
            DocumentSortOption.NAME_ASC -> filtered.sortedBy { it.title.lowercase() }
        }
    }

    val folderDocCounts = remember(allFolders, allDocs) {
        val counts = mutableMapOf<String, Int>()
        allFolders.forEach { folder ->
            val ids = mutableSetOf(folder.id)
            var added = true
            while (added) {
                added = false
                allFolders.forEach { f ->
                    if (f.parentId in ids && ids.add(f.id)) added = true
                }
            }
            counts[folder.id] = allDocs.count { it.folderId in ids }
        }
        counts
    }

    val headerTitle = when {
        showTrash -> "Trash"
        currentFolderId != null -> folderMap[currentFolderId]?.name ?: "Doxiva"
        else -> "Doxiva"
    }

    LaunchedEffect(isSearchActive) {
        if (isSearchActive) {
            searchFocusRequester.requestFocus()
        }
    }

    // Selection mode back press takes highest priority; then search/trash/folder navigation
    BackHandler(enabled = isSelectionMode) {
        selectedDocIds = emptySet()
    }
    BackHandler(enabled = !isSelectionMode && (isSearchActive || showTrash || currentFolderId != null)) {
        when {
            isSearchActive -> {
                isSearchActive = false
                searchQuery = ""
            }
            showTrash -> showTrash = false
            currentFolderId != null -> currentFolderId = folderMap[currentFolderId]?.parentId
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (isSelectionMode) {
                val byId = remember(allDocs) { allDocs.associateBy { it.id } }
                DocumentSelectionBar(
                    pageRepository = pageRepository,
                    storage = storageAdapter,
                    documents = selectedDocIds.mapNotNull(byId::get),
                    currentFolderId = currentFolderId,
                    folders = allFolders,
                    folderRepository = folderRepository,
                    preferences = preferencesRepository,
                    management = managementCoordinator,
                    exporter = exportService,
                    onDelete = { showDeleteSelection = true },
                    onSelected = { selectedDocIds = it },
                    onOpen = onOpenDocumentDetail,
                    feedback = showFeedback
                )
            }
        },
        topBar = {
            if (isSelectionMode) {
                // ── Contextual selection top bar ─────────────────────────────
                TopAppBar(
                    windowInsets = WindowInsets(0),
                    navigationIcon = {
                        IconButton(onClick = { selectedDocIds = emptySet() }) {
                            Icon(Icons.Outlined.Close, contentDescription = "Clear selection")
                        }
                    },
                    title = {
                        Text(
                            text = "${selectedDocIds.size} selected",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    actions = {
                        TextButton(onClick = { selectedDocIds = selectedDocIds + scopedDocs.map { it.id } }) {
                            Text("Select all")
                        }
                    }
                )
                // ─────────────────────────────────────────────────────────────
            } else {
                TopAppBar(
                    windowInsets = WindowInsets(0),
                    title = {
                        if (isSearchActive) {
                            TextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text("Filter docs…") },
                                singleLine = true,
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(searchFocusRequester)
                            )
                        } else {
                            Column {
                                Text(
                                    text = headerTitle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val countLabel = if (showTrash) {
                                    "${scopedDocs.size} items"
                                } else {
                                    val parts = buildList {
                                        if (childFolders.isNotEmpty()) add("${childFolders.size} folders")
                                        add("${scopedDocs.size} ${if (scopedDocs.size == 1) "doc" else "docs"}")
                                    }
                                    parts.joinToString(" • ")
                                }
                                Text(
                                    text = countLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        when {
                            isSearchActive -> IconButton(onClick = {
                                isSearchActive = false
                                searchQuery = ""
                            }) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Close search")
                            }
                            showTrash -> IconButton(onClick = { showTrash = false }) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                            }
                            currentFolderId != null -> IconButton(onClick = {
                                currentFolderId = folderMap[currentFolderId]?.parentId
                            }) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Parent folder")
                            }
                        }
                    },
                    actions = {
                        if (isSearchActive) {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Clear search")
                                }
                            }
                        } else if (showTrash) {
                            TextButton(
                                enabled = deletedDocs.isNotEmpty(),
                                onClick = { showEmptyTrashDialog = true }
                            ) {
                                Text("Empty")
                            }
                        } else {
                            IconButton(onClick = { isSearchActive = true }) {
                                Icon(Icons.Outlined.Search, contentDescription = "Filter docs")
                            }
                            if (currentFolderId != null) {
                                IconButton(onClick = { onScanInFolder(currentFolderId!!) }) {
                                    Icon(Icons.Outlined.AddAPhoto, contentDescription = "Scan into folder")
                                }
                            }
                            IconButton(onClick = { showCreateFolderDialog = true }) {
                                Icon(Icons.Outlined.CreateNewFolder, contentDescription = "New folder")
                            }
                            IconButton(onClick = {
                                val next = if (viewDensity == ViewDensity.COMPACT_LIST) {
                                    ViewDensity.GRID_2COL
                                } else {
                                    ViewDensity.COMPACT_LIST
                                }
                                scope.launch { preferencesRepository.setViewDensity(next) }
                            }) {
                                Icon(
                                    imageVector = if (viewDensity == ViewDensity.COMPACT_LIST) {
                                        Icons.Outlined.GridView
                                    } else {
                                        Icons.AutoMirrored.Outlined.ViewList
                                    },
                                    contentDescription = "Toggle grid/list"
                                )
                            }
                            IconButton(onClick = { showHeaderMenu = true }) {
                                Icon(Icons.Outlined.MoreVert, contentDescription = "Options")
                            }
                            DropdownMenu(
                                expanded = showHeaderMenu,
                                onDismissRequest = { showHeaderMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Import PDF") },
                                    leadingIcon = { Icon(Icons.Outlined.PictureAsPdf, contentDescription = null) },
                                    onClick = {
                                        showHeaderMenu = false
                                        importLauncher.launch(arrayOf("application/pdf"))
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Import Images") },
                                    leadingIcon = { Icon(Icons.Outlined.PhotoLibrary, contentDescription = null) },
                                    onClick = {
                                        showHeaderMenu = false
                                        importLauncher.launch(arrayOf("image/*"))
                                    }
                                )
                                HorizontalDivider()
                                val nextSort = if (sortOption == DocumentSortOption.MODIFIED_DESC) {
                                    DocumentSortOption.NAME_ASC
                                } else {
                                    DocumentSortOption.MODIFIED_DESC
                                }
                                DropdownMenuItem(
                                    text = { Text("Sort: ${sortOption.label}") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Sort, contentDescription = null) },
                                    onClick = {
                                        showHeaderMenu = false
                                        sortOption = nextSort
                                    }
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = {
                                        Text(if (deletedDocs.isNotEmpty()) "Trash (${deletedDocs.size})" else "Trash")
                                    },
                                    leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null) },
                                    onClick = {
                                        showHeaderMenu = false
                                        showTrash = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Settings") },
                                    leadingIcon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                                    onClick = {
                                        showHeaderMenu = false
                                        onOpenSettings()
                                    }
                                )
                            }
                        }
                    }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (!showTrash && currentFolderId != null) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = DoxivaSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    item {
                        TextButton(onClick = { currentFolderId = null }) {
                            Text("All Docs")
                        }
                    }
                    items(breadcrumbs, key = { it.id }) { crumb ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("/", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { currentFolderId = crumb.id }) {
                                Text(crumb.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            if (childFolders.isEmpty() && scopedDocs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(DoxivaSpacing.lg),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = when {
                            trimmedQuery.isNotEmpty() -> "No matching documents"
                            showTrash -> "Trash is empty"
                            else -> "No documents yet"
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else if (viewDensity == ViewDensity.COMPACT_LIST) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = DoxivaSpacing.md, vertical = DoxivaSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(childFolders, key = { "folder_${it.id}" }) { folder ->
                        FolderItemCard(
                            folder = folder,
                            docCount = folderDocCounts[folder.id] ?: 0,
                            isGridCard = false,
                            onClick = { currentFolderId = folder.id },
                            onRename = { renamingFolder = folder },
                            onDelete = { deletingFolder = folder }
                        )
                    }
                    items(scopedDocs, key = { "doc_${it.id}" }) { doc ->
                        val isSelected = doc.id in selectedDocIds
                        CompactDocumentItem(
                            doc = doc,
                            isTrash = showTrash,
                            showThumbnail = true,
                            isGridCard = false,
                            isSelected = isSelected,
                            isSelectionMode = isSelectionMode,
                            pageRepository = pageRepository,
                            storageAdapter = storageAdapter,
                            onClick = {
                                if (!showTrash) {
                                    if (isSelectionMode) {
                                        selectedDocIds = if (isSelected) {
                                            selectedDocIds - doc.id
                                        } else {
                                            selectedDocIds + doc.id
                                        }
                                    } else {
                                        onOpenDocumentDetail(doc.id)
                                    }
                                }
                            },
                            onLongPress = {
                                if (!showTrash && !isSelectionMode) {
                                    selectedDocIds = setOf(doc.id)
                                }
                            },
                            onOpen = { onOpenDocumentDetail(doc.id) },
                            onMove = { movingDoc = doc },
                            onRename = { renamingDoc = doc },
                            onPdfTools = { onOpenPdfTools(doc.id) },
                            onExport = { exportingDoc = doc },
                            onCopy = {
                                scope.launch {
                                    showFeedback(managementCoordinator.copyDocument(doc.id), "Duplicated")
                                }
                            },
                            onDelete = { deletingDoc = doc },
                            onRestore = {
                                scope.launch {
                                    showFeedback(documentRepository.restore(doc.id), "Restored")
                                }
                            },
                            onHardDelete = { hardDeletingDocId = doc.id }
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 10.dp, vertical = DoxivaSpacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    gridItems(childFolders, key = { "folder_${it.id}" }) { folder ->
                        FolderItemCard(
                            folder = folder,
                            docCount = folderDocCounts[folder.id] ?: 0,
                            isGridCard = true,
                            onClick = { currentFolderId = folder.id },
                            onRename = { renamingFolder = folder },
                            onDelete = { deletingFolder = folder }
                        )
                    }
                    gridItems(scopedDocs, key = { "doc_${it.id}" }) { doc ->
                        val isSelected = doc.id in selectedDocIds
                        CompactDocumentItem(
                            doc = doc,
                            isTrash = showTrash,
                            showThumbnail = true,
                            isGridCard = true,
                            isSelected = isSelected,
                            isSelectionMode = isSelectionMode,
                            pageRepository = pageRepository,
                            storageAdapter = storageAdapter,
                            onClick = {
                                if (!showTrash) {
                                    if (isSelectionMode) {
                                        selectedDocIds = if (isSelected) {
                                            selectedDocIds - doc.id
                                        } else {
                                            selectedDocIds + doc.id
                                        }
                                    } else {
                                        onOpenDocumentDetail(doc.id)
                                    }
                                }
                            },
                            onLongPress = {
                                if (!showTrash && !isSelectionMode) {
                                    selectedDocIds = setOf(doc.id)
                                }
                            },
                            onOpen = { onOpenDocumentDetail(doc.id) },
                            onMove = { movingDoc = doc },
                            onRename = { renamingDoc = doc },
                            onPdfTools = { onOpenPdfTools(doc.id) },
                            onExport = { exportingDoc = doc },
                            onCopy = {
                                scope.launch {
                                    showFeedback(managementCoordinator.copyDocument(doc.id), "Duplicated")
                                }
                            },
                            onDelete = { deletingDoc = doc },
                            onRestore = {
                                scope.launch {
                                    showFeedback(documentRepository.restore(doc.id), "Restored")
                                }
                            },
                            onHardDelete = { hardDeletingDocId = doc.id }
                        )
                    }
                }
            }
        }
    }

    if (showCreateFolderDialog) {
        var name by remember { mutableStateOf("") }
        val focusRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
        AlertDialog(
            onDismissRequest = { showCreateFolderDialog = false },
            title = { Text("New Folder") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val trimmed = name.trim()
                    if (trimmed.isNotEmpty()) {
                        scope.launch {
                            val now = System.currentTimeMillis()
                            val res = folderRepository.save(
                                Folder(name = trimmed, parentId = currentFolderId, createdAt = now, updatedAt = now)
                            )
                            showFeedback(res, "Created \"$trimmed\"")
                        }
                    }
                    showCreateFolderDialog = false
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFolderDialog = false }) { Text("Cancel") }
            }
        )
    }

    renamingFolder?.let { target ->
        var newName by remember(target.id) { mutableStateOf(target.name) }
        val focusRequester = remember { FocusRequester() }
        LaunchedEffect(target.id) { focusRequester.requestFocus() }
        AlertDialog(
            onDismissRequest = { renamingFolder = null },
            title = { Text("Rename Folder") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        showFeedback(folderRepository.rename(target.id, newName), "Renamed folder")
                        renamingFolder = null
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renamingFolder = null }) { Text("Cancel") }
            }
        )
    }

    deletingFolder?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingFolder = null },
            title = { Text("Delete Folder?") },
            text = { Text("Delete \"${target.name}\"? Documents and subfolders inside will move up to the parent folder.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        showFeedback(managementCoordinator.deleteFolderSafely(target.id), "Folder deleted")
                        if (currentFolderId == target.id) currentFolderId = target.parentId
                        deletingFolder = null
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deletingFolder = null }) { Text("Cancel") }
            }
        )
    }

    renamingDoc?.let { target ->
        var newTitle by remember(target.id) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { renamingDoc = null },
            title = { Text("Rename") },
            text = {
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    label = { Text("Title") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        showFeedback(documentRepository.rename(target.id, newTitle), "Renamed")
                        renamingDoc = null
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renamingDoc = null }) { Text("Cancel") }
            }
        )
    }

    movingDoc?.let { target ->
        MoveToFolderSheet(
            documentTitle = target.title,
            currentFolderId = target.folderId,
            folders = allFolders,
            onSelectFolder = { destinationId ->
                scope.launch {
                    val msg = if (destinationId == null) {
                        "Removed from folder"
                    } else {
                        "Moved to ${folderMap[destinationId]?.name ?: "folder"}"
                    }
                    showFeedback(documentRepository.moveToFolder(target.id, destinationId), msg)
                    movingDoc = null
                }
            },
            onCreateAndMove = { folderName ->
                scope.launch {
                    val now = System.currentTimeMillis()
                    val folder = Folder(name = folderName, parentId = currentFolderId, createdAt = now, updatedAt = now)
                    when (val created = folderRepository.save(folder)) {
                        is AppResult.Success -> {
                            showFeedback(
                                documentRepository.moveToFolder(target.id, created.data.id),
                                "Moved to ${created.data.name}"
                            )
                        }
                        is AppResult.Error -> showFeedback(created, null)
                    }
                    movingDoc = null
                }
            },
            onDismiss = { movingDoc = null }
        )
    }

    exportingDoc?.let { target ->
        val wmEnabled by preferencesRepository.watermarkOnShareEnabled.collectAsStateWithLifecycle(initialValue = false)
        val wmText by preferencesRepository.watermarkText.collectAsStateWithLifecycle(initialValue = "For verification only")
        ExportBottomSheet(
            documentId = target.id,
            documentTitle = target.title,
            pageCount = target.pageCount,
            exportService = exportService,
            defaultWatermarkEnabled = wmEnabled,
            defaultWatermarkText = wmText,
            onDismiss = { exportingDoc = null }
        )
    }

    if (showDeleteSelection) {
        val ids = selectedDocIds
        val label = if (ids.size == 1) "1 document" else "${ids.size} documents"
        AlertDialog(
            onDismissRequest = { if (!deletingSelection) showDeleteSelection = false },
            title = { Text("Move $label to Trash?") },
            text = { Text("You can restore the selected documents from Trash.") },
            confirmButton = {
                TextButton(
                    enabled = !deletingSelection,
                    onClick = {
                        deletingSelection = true
                        scope.launch {
                            try {
                                val result = managementCoordinator.bulkSoftDeleteDocuments(ids)
                                if (result is AppResult.Success) selectedDocIds = emptySet()
                                showFeedback(result, "Moved $label to Trash")
                            } finally {
                                deletingSelection = false
                                showDeleteSelection = false
                            }
                        }
                    }
                ) { Text("Move to Trash", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(enabled = !deletingSelection, onClick = { showDeleteSelection = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    deletingDoc?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingDoc = null },
            title = { Text("Move to Trash?") },
            text = { Text("Move \"${target.title}\" to Trash?") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        showFeedback(documentRepository.softDelete(target.id), "Moved to Trash")
                        deletingDoc = null
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deletingDoc = null }) { Text("Cancel") }
            }
        )
    }

    hardDeletingDocId?.let { id ->
        AlertDialog(
            onDismissRequest = { hardDeletingDocId = null },
            title = { Text("Delete Permanently?") },
            text = { Text("This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        showFeedback(storageCoordinator.permanentlyDeleteDocument(id), "Deleted permanently")
                        hardDeletingDocId = null
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { hardDeletingDocId = null }) { Text("Cancel") }
            }
        )
    }

    if (showEmptyTrashDialog) {
        AlertDialog(
            onDismissRequest = { showEmptyTrashDialog = false },
            title = { Text("Empty Trash?") },
            text = { Text("Permanently remove all ${deletedDocs.size} documents?") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        deletedDocs.forEach { doc ->
                            storageCoordinator.permanentlyDeleteDocument(doc.id)
                        }
                        showEmptyTrashDialog = false
                    }
                }) { Text("Empty Trash", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyTrashDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun FolderItemCard(
    folder: Folder,
    docCount: Int,
    isGridCard: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        if (!isGridCard) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Folder,
                    contentDescription = folder.name,
                    tint = FolderTint,
                    modifier = Modifier.size(44.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = folder.name,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$docCount ${if (docCount == 1) "doc" else "docs"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = { showMenu = true }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "Folder options")
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        DropdownMenuItem(text = { Text("Rename") }, onClick = { showMenu = false; onRename() })
                        DropdownMenuItem(
                            text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                            onClick = { showMenu = false; onDelete() }
                        )
                    }
                }
            }
        } else {
            Column {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.75f)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Folder,
                        contentDescription = folder.name,
                        tint = FolderTint,
                        modifier = Modifier.size(54.dp)
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 0.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = folder.name,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "$docCount",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { showMenu = true }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "Folder options")
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(text = { Text("Rename") }, onClick = { showMenu = false; onRename() })
                            DropdownMenuItem(
                                text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                onClick = { showMenu = false; onDelete() }
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CompactDocumentItem(
    doc: Document,
    isTrash: Boolean = false,
    showThumbnail: Boolean = false,
    isGridCard: Boolean = true,
    isSelected: Boolean = false,
    isSelectionMode: Boolean = false,
    pageRepository: DocumentPageRepository? = null,
    storageAdapter: StorageAdapter? = null,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)? = null,
    onOpen: () -> Unit = onClick,
    onMove: (() -> Unit)? = null,
    onRename: (() -> Unit)? = null,
    onPdfTools: (() -> Unit)? = null,
    onExport: (() -> Unit)? = null,
    onCopy: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onRestore: (() -> Unit)? = null,
    onHardDelete: (() -> Unit)? = null
) {
    var showMenu by remember { mutableStateOf(false) }

    val thumbBitmap by produceState<Bitmap?>(
        initialValue = null,
        showThumbnail,
        doc.id,
        doc.pageCount
    ) {
        if (!showThumbnail || pageRepository == null || storageAdapter == null) return@produceState
        val pagesRes = pageRepository.getByDocument(doc.id)
        val firstRef = (pagesRes as? AppResult.Success)
            ?.data
            ?.minByOrNull { it.pageOrder }
            ?.let { it.processedImagePath ?: it.originalImagePath }
            ?: return@produceState
        val bytesRes = storageAdapter.read(firstRef)
        if (bytesRes is AppResult.Success) {
            value = withContext(Dispatchers.Default) {
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                BitmapFactory.decodeByteArray(bytesRes.data, 0, bytesRes.data.size, opts)
            }
        }
    }

    // Selection animations
    val selectionScale by animateFloatAsState(
        targetValue = if (isSelected) 0.98f else 1f,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "selectionScale"
    )
    val selectionElevation by animateDpAsState(
        targetValue = if (isSelected) 6.dp else 0.dp,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "selectionElevation"
    )
    val selectionBorderWidth by animateDpAsState(
        targetValue = if (isSelected) 3.dp else 1.dp,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "selectionBorderWidth"
    )
    val selectionOverlayAlpha by animateFloatAsState(
        targetValue = if (isSelected) 0.22f else 0f,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "selectionOverlayAlpha"
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongPress
            )
            .graphicsLayer {
                scaleX = selectionScale
                scaleY = selectionScale
            },
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = selectionBorderWidth,
            color = if (isSelected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.9f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            }
        ),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = selectionElevation)
    ) {
        Box {
            if (showThumbnail && !isGridCard) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .width(58.dp)
                            .height(76.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        val bmp = thumbBitmap
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = doc.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Description,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = doc.title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = formatCompactDocMeta(doc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    // Hide overflow menu while in selection mode
                    if (!isSelectionMode) {
                        DocumentOverflowMenu(
                            isTrash = isTrash,
                            showMenu = showMenu,
                            onShowMenu = { showMenu = it },
                            onOpen = onOpen,
                            onMove = onMove,
                            onRename = onRename,
                            onPdfTools = onPdfTools,
                            onExport = onExport,
                            onCopy = onCopy,
                            onDelete = onDelete,
                            onRestore = onRestore,
                            onHardDelete = onHardDelete
                        )
                    }
                }
            } else {
                Column {
                    if (showThumbnail) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(0.75f)
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            val bmp = thumbBitmap
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = doc.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.Description,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 8.dp, end = 0.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = doc.title,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = formatCompactDocMeta(doc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        // Hide overflow menu while in selection mode
                        if (!isSelectionMode) {
                            DocumentOverflowMenu(
                                isTrash = isTrash,
                                showMenu = showMenu,
                                onShowMenu = { showMenu = it },
                                onOpen = onOpen,
                                onMove = onMove,
                                onRename = onRename,
                                onPdfTools = onPdfTools,
                                onExport = onExport,
                                onCopy = onCopy,
                                onDelete = onDelete,
                                onRestore = onRestore,
                                onHardDelete = onHardDelete
                            )
                        }
                    }
                }
            }

            // Selection tint overlay with gradient
            if (isSelected) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .alpha(selectionOverlayAlpha)
                        .background(
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                )
                            )
                        )
                )
            }

            // Selection indicator icon (top-right corner) - Improved design
            if (isSelectionMode) {
                val indicatorScale by animateFloatAsState(
                    targetValue = if (isSelected) 1.1f else 0.9f,
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                    label = "indicatorScale"
                )
                val indicatorSize by animateDpAsState(
                    targetValue = if (isSelected) 26.dp else 22.dp,
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                    label = "indicatorSize"
                )

                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(indicatorSize)
                        .graphicsLayer {
                            scaleX = indicatorScale
                            scaleY = indicatorScale
                        }
                        .background(
                            brush = if (isSelected) {
                                Brush.radialGradient(
                                    colors = listOf(
                                        MaterialTheme.colorScheme.primary,
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)
                                    )
                                )
                            } else {
                                Brush.radialGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = 0.95f),
                                        Color.White.copy(alpha = 0.85f)
                                    )
                                )
                            },
                            shape = CircleShape
                        )
                        .clip(CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isSelected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                        contentDescription = if (isSelected) "Selected" else "Not selected",
                        tint = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(if (isSelected) 18.dp else 16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DocumentOverflowMenu(
    isTrash: Boolean,
    showMenu: Boolean,
    onShowMenu: (Boolean) -> Unit,
    onOpen: () -> Unit,
    onMove: (() -> Unit)?,
    onRename: (() -> Unit)?,
    onPdfTools: (() -> Unit)?,
    onExport: (() -> Unit)?,
    onCopy: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onRestore: (() -> Unit)?,
    onHardDelete: (() -> Unit)?
) {
    IconButton(onClick = { onShowMenu(true) }, modifier = Modifier.size(28.dp)) {
        Icon(Icons.Outlined.MoreVert, contentDescription = "More")
        DropdownMenu(expanded = showMenu, onDismissRequest = { onShowMenu(false) }) {
            if (isTrash) {
                onRestore?.let { action ->
                    DropdownMenuItem(text = { Text("Restore") }, onClick = { onShowMenu(false); action() })
                }
                onHardDelete?.let { action ->
                    DropdownMenuItem(text = { Text("Delete Permanently") }, onClick = { onShowMenu(false); action() })
                }
            } else {
                DropdownMenuItem(text = { Text("Open") }, onClick = { onShowMenu(false); onOpen() })
                onMove?.let { action -> DropdownMenuItem(text = { Text("Move") }, onClick = { onShowMenu(false); action() }) }
                onRename?.let { action -> DropdownMenuItem(text = { Text("Rename") }, onClick = { onShowMenu(false); action() }) }
                onPdfTools?.let { action -> DropdownMenuItem(text = { Text("PDF Tools") }, onClick = { onShowMenu(false); action() }) }
                onExport?.let { action -> DropdownMenuItem(text = { Text("Export") }, onClick = { onShowMenu(false); action() }) }
                onCopy?.let { action -> DropdownMenuItem(text = { Text("Duplicate") }, onClick = { onShowMenu(false); action() }) }
                onDelete?.let { action ->
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                        onClick = { onShowMenu(false); action() }
                    )
                }
            }
        }
    }
}
