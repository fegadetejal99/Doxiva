package com.doxiva.app.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.pdf.DocumentExportService
import com.doxiva.core.data.repository.DocumentGroupRepository
import com.doxiva.core.data.repository.DocumentPageRepository
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.data.repository.FolderRepository
import com.doxiva.core.data.repository.UserPreferencesRepository
import com.doxiva.core.data.storage.DocumentManagementCoordinator
import com.doxiva.core.data.storage.DocumentStorageCoordinator
import com.doxiva.core.model.Document
import com.doxiva.core.model.DocumentGroup
import com.doxiva.core.model.DocumentGroupingMode
import com.doxiva.core.model.ViewDensity
import com.doxiva.core.storage.StorageAdapter
import com.doxiva.core.ui.theme.DoxivaSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class DocumentSortOption(val label: String) {
    MODIFIED_DESC("Newest First"),
    NAME_ASC("Title A–Z"),
    CREATED_DESC("Created First")
}

internal fun formatCompactDocMeta(doc: Document): String {
    val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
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
    groupRepository: DocumentGroupRepository,
    preferencesRepository: UserPreferencesRepository,
    managementCoordinator: DocumentManagementCoordinator,
    storageCoordinator: DocumentStorageCoordinator,
    exportService: DocumentExportService,
    onOpenDocumentDetail: (String) -> Unit,
    onOpenPdfTools: (String?) -> Unit,
    onOpenSettings: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val allDocs by documentRepository.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val deletedDocs by documentRepository.observeDeleted().collectAsStateWithLifecycle(initialValue = emptyList())
    val folders by folderRepository.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val groups by groupRepository.observeAllGroups().collectAsStateWithLifecycle(initialValue = emptyList())
    val viewDensity by preferencesRepository.viewDensity.collectAsStateWithLifecycle(initialValue = ViewDensity.COMPACT_LIST)
    val groupingMode by preferencesRepository.groupingMode.collectAsStateWithLifecycle(initialValue = DocumentGroupingMode.NONE)

    var showTrash by remember { mutableStateOf(false) }
    var sortOption by remember { mutableStateOf(DocumentSortOption.MODIFIED_DESC) }
    var showHeaderMenu by remember { mutableStateOf(false) }

    var renamingDoc by remember { mutableStateOf<Document?>(null) }
    var movingDoc by remember { mutableStateOf<Document?>(null) }
    var groupingDoc by remember { mutableStateOf<Document?>(null) }
    var exportingDoc by remember { mutableStateOf<Document?>(null) }
    var deletingDoc by remember { mutableStateOf<Document?>(null) }
    var hardDeletingDocId by remember { mutableStateOf<String?>(null) }
    var showEmptyTrashDialog by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    val showErrorIfAny: (AppResult<*>, String?) -> Unit = { res, okMsg ->
        scope.launch {
            if (res is AppResult.Error) {
                snackbarHostState.showSnackbar(res.error.message)
            } else if (okMsg != null) {
                snackbarHostState.showSnackbar(okMsg)
            }
        }
    }

    val baseList = if (showTrash) deletedDocs else allDocs
    val displayedDocs = remember(baseList, sortOption) {
        when (sortOption) {
            DocumentSortOption.MODIFIED_DESC -> baseList.sortedByDescending { it.updatedAt }
            DocumentSortOption.CREATED_DESC -> baseList.sortedByDescending { it.createdAt }
            DocumentSortOption.NAME_ASC -> baseList.sortedBy { it.title.lowercase() }
        }
    }

    val folderNameMap = remember(folders) { folders.associate { it.id to it.name } }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = {
                    Column {
                        Text(
                            text = if (showTrash) "Trash" else "Documents",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${displayedDocs.size} ${if (displayedDocs.size == 1) "document" else "documents"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    if (showTrash) {
                        IconButton(onClick = { showTrash = false }) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                actions = {
                    if (showTrash) {
                        TextButton(
                            enabled = deletedDocs.isNotEmpty(),
                            onClick = { showEmptyTrashDialog = true }
                        ) {
                            Text("Empty")
                        }
                    } else {
                        IconButton(onClick = { showHeaderMenu = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "Options")
                        }
                        DropdownMenu(
                            expanded = showHeaderMenu,
                            onDismissRequest = { showHeaderMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Compact List") },
                                trailingIcon = if (viewDensity == ViewDensity.COMPACT_LIST) {
                                    { Icon(Icons.Outlined.Check, contentDescription = null) }
                                } else null,
                                onClick = {
                                    showHeaderMenu = false
                                    scope.launch { preferencesRepository.setViewDensity(ViewDensity.COMPACT_LIST) }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("2-Col Grid") },
                                trailingIcon = if (viewDensity == ViewDensity.GRID_2COL) {
                                    { Icon(Icons.Outlined.Check, contentDescription = null) }
                                } else null,
                                onClick = {
                                    showHeaderMenu = false
                                    scope.launch { preferencesRepository.setViewDensity(ViewDensity.GRID_2COL) }
                                }
                            )
                            HorizontalDivider()
                            DocumentGroupingMode.entries.forEach { mode ->
                                DropdownMenuItem(
                                    text = { Text("Group: ${mode.label}") },
                                    trailingIcon = if (groupingMode == mode) {
                                        { Icon(Icons.Outlined.Check, contentDescription = null) }
                                    } else null,
                                    onClick = {
                                        showHeaderMenu = false
                                        scope.launch { preferencesRepository.setGroupingMode(mode) }
                                    }
                                )
                            }
                            HorizontalDivider()
                            listOf(DocumentSortOption.MODIFIED_DESC, DocumentSortOption.NAME_ASC).forEach { opt ->
                                DropdownMenuItem(
                                    text = { Text("Sort: ${opt.label}") },
                                    trailingIcon = if (sortOption == opt) {
                                        { Icon(Icons.Outlined.Check, contentDescription = null) }
                                    } else null,
                                    onClick = {
                                        showHeaderMenu = false
                                        sortOption = opt
                                    }
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Trash (${deletedDocs.size})") },
                                onClick = {
                                    showHeaderMenu = false
                                    showTrash = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Settings") },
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
    ) { innerPadding ->
        if (displayedDocs.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(DoxivaSpacing.lg),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = if (showTrash) "Trash is empty" else "No documents yet",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            val sections: List<Pair<String?, List<Document>>> = if (!showTrash && groupingMode == DocumentGroupingMode.BY_FOLDER) {
                displayedDocs.groupBy { it.folderId }
                    .entries
                    .sortedBy { (folderId, _) -> folderNameMap[folderId] ?: "Root" }
                    .map { (folderId, docs) -> (folderNameMap[folderId] ?: "Root") to docs }
            } else {
                listOf(null to displayedDocs)
            }

            // If user selected BY_GROUP, collect group memberships reactively
            val groupMemberships = if (!showTrash && groupingMode == DocumentGroupingMode.BY_GROUP && groups.isNotEmpty()) {
                groups.mapNotNull { group ->
                    val docsInGroup by groupRepository.observeDocumentsInGroup(group.id)
                        .collectAsStateWithLifecycle(initialValue = emptyList())
                    val docIds = docsInGroup.map { it.id }.toSet()
                    val matched = displayedDocs.filter { it.id in docIds }
                    if (matched.isEmpty()) null else group.name to matched
                }
            } else emptyList()

            val effectiveSections = if (!showTrash && groupingMode == DocumentGroupingMode.BY_GROUP) {
                val groupedIds = groupMemberships.flatMap { (_, docs) -> docs.map { it.id } }.toSet()
                val ungrouped = displayedDocs.filter { it.id !in groupedIds }
                buildList {
                    addAll(groupMemberships)
                    if (ungrouped.isNotEmpty()) add("Ungrouped" to ungrouped)
                }.ifEmpty { listOf(null to displayedDocs) }
            } else sections

            if (viewDensity == ViewDensity.COMPACT_LIST) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(horizontal = DoxivaSpacing.md, vertical = DoxivaSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    effectiveSections.forEach { (header, docs) ->
                        if (header != null) {
                            item(key = "hdr_$header") {
                                Text(
                                    text = header.uppercase(Locale.US),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                                )
                            }
                        }
                        items(docs, key = { "${header ?: "flat"}_${it.id}" }) { doc ->
                            CompactDocumentItem(
                                doc = doc,
                                isTrash = showTrash,
                                onClick = { if (!showTrash) onOpenDocumentDetail(doc.id) },
                                onOpen = { onOpenDocumentDetail(doc.id) },
                                onGroup = { groupingDoc = doc },
                                onMove = { movingDoc = doc },
                                onRename = { renamingDoc = doc },
                                onPdfTools = { onOpenPdfTools(doc.id) },
                                onExport = { exportingDoc = doc },
                                onCopy = { scope.launch { managementCoordinator.copyDocument(doc.id) } },
                                onDelete = { deletingDoc = doc },
                                onRestore = { scope.launch { documentRepository.restore(doc.id) } },
                                onHardDelete = { hardDeletingDocId = doc.id }
                            )
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(horizontal = DoxivaSpacing.md, vertical = DoxivaSpacing.sm),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    effectiveSections.forEach { (header, docs) ->
                        if (header != null) {
                            item(
                                key = "hdr_$header",
                                span = { GridItemSpan(2) }
                            ) {
                                Text(
                                    text = header.uppercase(Locale.US),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                                )
                            }
                        }
                        gridItems(docs, key = { "${header ?: "flat"}_${it.id}" }) { doc ->
                            CompactDocumentItem(
                                doc = doc,
                                isTrash = showTrash,
                                showThumbnail = true,
                                pageRepository = pageRepository,
                                storageAdapter = storageAdapter,
                                onClick = { if (!showTrash) onOpenDocumentDetail(doc.id) },
                                onOpen = { onOpenDocumentDetail(doc.id) },
                                onGroup = { groupingDoc = doc },
                                onMove = { movingDoc = doc },
                                onRename = { renamingDoc = doc },
                                onPdfTools = { onOpenPdfTools(doc.id) },
                                onExport = { exportingDoc = doc },
                                onCopy = { scope.launch { managementCoordinator.copyDocument(doc.id) } },
                                onDelete = { deletingDoc = doc },
                                onRestore = { scope.launch { documentRepository.restore(doc.id) } },
                                onHardDelete = { hardDeletingDocId = doc.id }
                            )
                        }
                    }
                }
            }
        }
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
                        documentRepository.rename(target.id, newTitle)
                            .also { showErrorIfAny(it, "Renamed") }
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
        AlertDialog(
            onDismissRequest = { movingDoc = null },
            title = { Text("Move to Folder") },
            text = {
                Column {
                    TextButton(onClick = {
                        scope.launch {
                            documentRepository.moveToFolder(target.id, null)
                                .also { showErrorIfAny(it, "Moved to Root") }
                            movingDoc = null
                        }
                    }) { Text("Root") }
                    folders.forEach { folder ->
                        TextButton(onClick = {
                            scope.launch {
                                documentRepository.moveToFolder(target.id, folder.id)
                                    .also { showErrorIfAny(it, "Moved to ${folder.name}") }
                                movingDoc = null
                            }
                        }) { Text(folder.name) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { movingDoc = null }) { Text("Cancel") }
            }
        )
    }

    groupingDoc?.let { target ->
        AssignGroupsDialog(
            documentId = target.id,
            allGroups = groups,
            groupRepository = groupRepository,
            onDismiss = { groupingDoc = null }
        )
    }

    exportingDoc?.let { target ->
        ExportBottomSheet(
            documentId = target.id,
            documentTitle = target.title,
            pageCount = target.pageCount,
            exportService = exportService,
            onDismiss = { exportingDoc = null }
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
                        documentRepository.softDelete(target.id)
                            .also { showErrorIfAny(it, "Moved to Trash") }
                        deletingDoc = null
                    }
                }) { Text("Delete") }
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
                        storageCoordinator.permanentlyDeleteDocument(id)
                            .also { showErrorIfAny(it, "Deleted permanently") }
                        hardDeletingDocId = null
                    }
                }) { Text("Delete") }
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
                }) { Text("Empty Trash") }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyTrashDialog = false }) { Text("Cancel") }
            }
        )
    }
}

/**
 * Compact metadata-first document item containing strictly 3 elements:
 * title (single line, ellipsis), one concise metadata line (single line, ellipsis),
 * and a trailing overflow icon button.
 */
@Composable
fun CompactDocumentItem(
    doc: Document,
    isTrash: Boolean = false,
    showThumbnail: Boolean = false,
    pageRepository: DocumentPageRepository? = null,
    storageAdapter: StorageAdapter? = null,
    onClick: () -> Unit,
    onOpen: () -> Unit = onClick,
    onGroup: (() -> Unit)? = null,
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

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column {
            if (showThumbnail) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = thumbBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = doc.title,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize().padding(6.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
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
            IconButton(
                onClick = { showMenu = true },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(Icons.Outlined.MoreVert, contentDescription = "More")
                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false }
                ) {
                    if (isTrash) {
                        onRestore?.let { action ->
                            DropdownMenuItem(
                                text = { Text("Restore") },
                                onClick = { showMenu = false; action() }
                            )
                        }
                        onHardDelete?.let { action ->
                            DropdownMenuItem(
                                text = { Text("Delete Permanently") },
                                onClick = { showMenu = false; action() }
                            )
                        }
                    } else {
                        DropdownMenuItem(
                            text = { Text("Open") },
                            onClick = { showMenu = false; onOpen() }
                        )
                        onGroup?.let { action ->
                            DropdownMenuItem(
                                text = { Text("Group") },
                                onClick = { showMenu = false; action() }
                            )
                        }
                        onMove?.let { action ->
                            DropdownMenuItem(
                                text = { Text("Move") },
                                onClick = { showMenu = false; action() }
                            )
                        }
                        onRename?.let { action ->
                            DropdownMenuItem(
                                text = { Text("Rename") },
                                onClick = { showMenu = false; action() }
                            )
                        }
                        onPdfTools?.let { action ->
                            DropdownMenuItem(
                                text = { Text("PDF Tools") },
                                onClick = { showMenu = false; action() }
                            )
                        }
                        onExport?.let { action ->
                            DropdownMenuItem(
                                text = { Text("Export") },
                                onClick = { showMenu = false; action() }
                            )
                        }
                        onCopy?.let { action ->
                            DropdownMenuItem(
                                text = { Text("Duplicate") },
                                onClick = { showMenu = false; action() }
                            )
                        }
                        onDelete?.let { action ->
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                onClick = { showMenu = false; action() }
                            )
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun AssignGroupsDialog(
    documentId: String,
    allGroups: List<DocumentGroup>,
    groupRepository: DocumentGroupRepository,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val assignedGroups by groupRepository.observeGroupsForDocument(documentId)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val assignedIds = remember(assignedGroups) { assignedGroups.map { it.id }.toSet() }
    var newGroupName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Assign Groups") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                allGroups.forEach { group ->
                    val checked = group.id in assignedIds
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch {
                                    if (checked) {
                                        groupRepository.removeDocumentFromGroup(group.id, documentId)
                                    } else {
                                        groupRepository.addDocumentToGroup(group.id, documentId)
                                    }
                                }
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Text(text = group.name, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = newGroupName,
                    onValueChange = { newGroupName = it },
                    label = { Text("New group") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (newGroupName.isNotBlank()) {
                    TextButton(onClick = {
                        val trimmed = newGroupName.trim()
                        scope.launch {
                            val res = groupRepository.saveGroup(
                                DocumentGroup(name = trimmed, createdAt = System.currentTimeMillis())
                            )
                            if (res is AppResult.Success) {
                                groupRepository.addDocumentToGroup(res.data.id, documentId)
                            }
                            newGroupName = ""
                        }
                    }) {
                        Text("+ Create & Assign")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    )
}
