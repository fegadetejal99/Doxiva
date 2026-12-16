package com.doxiva.app.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.doxiva.core.data.repository.DocumentGroupRepository
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.data.repository.FolderRepository
import com.doxiva.core.data.storage.DocumentManagementCoordinator
import com.doxiva.core.data.storage.DocumentStorageCoordinator
import com.doxiva.core.model.Document
import com.doxiva.core.ui.components.EmptyStateCard
import com.doxiva.core.ui.theme.DoxivaSpacing
import kotlinx.coroutines.launch

enum class DocumentFilterTab(val label: String) {
    ALL("All"),
    RECENT("Recent"),
    FAVORITES("Favorites"),
    TRASH("Trash")
}

enum class DocumentSortOption(val label: String) {
    MODIFIED_DESC("Modified (newest)"),
    CREATED_DESC("Created (newest)"),
    NAME_ASC("Name (A-Z)")
}

enum class ViewLayoutMode {
    LIST,
    GRID
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DocumentsScreen(
    documentRepository: DocumentRepository,
    folderRepository: FolderRepository,
    groupRepository: DocumentGroupRepository,
    managementCoordinator: DocumentManagementCoordinator,
    storageCoordinator: DocumentStorageCoordinator,
    onOpenDocumentDetail: (String) -> Unit,
    onOpenPdfTools: (String?) -> Unit
) {
    val scope = rememberCoroutineScope()
    val allDocs by documentRepository.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val recentDocs by documentRepository.observeRecent(limit = 15).collectAsStateWithLifecycle(initialValue = emptyList())
    val favoriteDocs by documentRepository.observeFavorites().collectAsStateWithLifecycle(initialValue = emptyList())
    val deletedDocs by documentRepository.observeDeleted().collectAsStateWithLifecycle(initialValue = emptyList())
    val folders by folderRepository.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val groups by groupRepository.observeAllGroups().collectAsStateWithLifecycle(initialValue = emptyList())

    var activeTab by remember { mutableStateOf(DocumentFilterTab.ALL) }
    var activeTag by remember { mutableStateOf<String?>(null) }
    var sortOption by remember { mutableStateOf(DocumentSortOption.MODIFIED_DESC) }
    var layoutMode by remember { mutableStateOf(ViewLayoutMode.LIST) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showEmptyTrashDialog by remember { mutableStateOf(false) }

    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val isSelectionMode = selectedIds.isNotEmpty()

    var renamingDoc by remember { mutableStateOf<Document?>(null) }
    var movingDocIds by remember { mutableStateOf<Set<String>?>(null) }
    var groupingDocIds by remember { mutableStateOf<Set<String>?>(null) }
    var deletingDocIds by remember { mutableStateOf<Set<String>?>(null) }
    var hardDeletingDocId by remember { mutableStateOf<String?>(null) }

    val baseList = when (activeTab) {
        DocumentFilterTab.ALL -> allDocs
        DocumentFilterTab.RECENT -> recentDocs
        DocumentFilterTab.FAVORITES -> favoriteDocs
        DocumentFilterTab.TRASH -> deletedDocs
    }

    val displayedDocs = remember(baseList, sortOption, activeTag) {
        val tagFiltered = if (activeTag == null) {
            baseList
        } else {
            baseList.filter { doc -> doc.tags.any { it.equals(activeTag, ignoreCase = true) } }
        }
        when (sortOption) {
            DocumentSortOption.MODIFIED_DESC -> tagFiltered.sortedByDescending { it.updatedAt }
            DocumentSortOption.CREATED_DESC -> tagFiltered.sortedByDescending { it.createdAt }
            DocumentSortOption.NAME_ASC -> tagFiltered.sortedBy { it.title.lowercase() }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(DoxivaSpacing.md)
    ) {
        if (isSelectionMode) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = DoxivaSpacing.sm, vertical = DoxivaSpacing.xs),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { selectedIds = emptySet() }) {
                            Icon(Icons.Outlined.Close, contentDescription = "Clear selection")
                        }
                        Text("${selectedIds.size} selected", style = MaterialTheme.typography.titleMedium)
                    }
                    Row {
                        IconButton(onClick = {
                            selectedIds = displayedDocs.map { it.id }.toSet()
                        }) {
                            Icon(Icons.Outlined.CheckBox, contentDescription = "Select all")
                        }
                        IconButton(onClick = { movingDocIds = selectedIds }) {
                            Icon(Icons.AutoMirrored.Outlined.DriveFileMove, contentDescription = "Move selected")
                        }
                        IconButton(onClick = { groupingDocIds = selectedIds }) {
                            Icon(Icons.Outlined.CollectionsBookmark, contentDescription = "Add selected to group")
                        }
                        IconButton(onClick = { deletingDocIds = selectedIds }) {
                            Icon(Icons.Outlined.Delete, contentDescription = "Delete selected")
                        }
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Documents",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        layoutMode = if (layoutMode == ViewLayoutMode.LIST) ViewLayoutMode.GRID else ViewLayoutMode.LIST
                    }) {
                        Icon(
                            imageVector = if (layoutMode == ViewLayoutMode.LIST) Icons.Outlined.GridView else Icons.AutoMirrored.Outlined.ViewList,
                            contentDescription = "Toggle grid/list"
                        )
                    }
                    IconButton(onClick = { showSortMenu = true }) {
                        Icon(Icons.AutoMirrored.Outlined.Sort, contentDescription = "Sort")
                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false }
                        ) {
                            DocumentSortOption.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.label) },
                                    onClick = {
                                        sortOption = option
                                        showSortMenu = false
                                    }
                                )
                            }
                        }
                    }
                    OutlinedButton(onClick = { onOpenPdfTools(null) }) {
                        Icon(Icons.Outlined.PictureAsPdf, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("PDF")
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(DoxivaSpacing.sm))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)
        ) {
            DocumentFilterTab.entries.forEach { tab ->
                FilterChip(
                    selected = activeTab == tab,
                    onClick = {
                        activeTab = tab
                        selectedIds = emptySet()
                    },
                    label = { Text(tab.label) }
                )
            }
            if (activeTab == DocumentFilterTab.TRASH && deletedDocs.isNotEmpty()) {
                OutlinedButton(onClick = { showEmptyTrashDialog = true }) {
                    Icon(Icons.Outlined.Delete, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Empty Trash")
                }
            }
        }

        if (activeTab != DocumentFilterTab.TRASH) {
            Spacer(modifier = Modifier.height(DoxivaSpacing.xs))
            val quickTags = remember { listOf("Personal", "Bills", "Property", "Medical", "Receipts", "Insurance") }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)
            ) {
                quickTags.forEach { tag ->
                    FilterChip(
                        selected = activeTag == tag,
                        onClick = {
                            activeTag = if (activeTag == tag) null else tag
                        },
                        label = { Text(tag) }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(DoxivaSpacing.sm))

        if (displayedDocs.isEmpty()) {
            EmptyStateCard(
                icon = Icons.Outlined.Description,
                title = when (activeTab) {
                    DocumentFilterTab.ALL -> "No documents stored"
                    DocumentFilterTab.RECENT -> "No recent documents"
                    DocumentFilterTab.FAVORITES -> "No favorite documents"
                    DocumentFilterTab.TRASH -> "Trash is empty"
                },
                description = when (activeTab) {
                    DocumentFilterTab.TRASH -> "Deleted documents appear here for recovery before permanent removal."
                    else -> "Documents saved to Doxiva will appear here."
                }
            )
        } else if (layoutMode == ViewLayoutMode.LIST) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)) {
                items(displayedDocs, key = { it.id }) { doc ->
                    DocumentItemCard(
                        doc = doc,
                        isTrash = activeTab == DocumentFilterTab.TRASH,
                        isSelected = doc.id in selectedIds,
                        isSelectionMode = isSelectionMode,
                        onClick = {
                            if (isSelectionMode) {
                                selectedIds = if (doc.id in selectedIds) selectedIds - doc.id else selectedIds + doc.id
                            } else {
                                onOpenDocumentDetail(doc.id)
                            }
                        },
                        onLongClick = {
                            selectedIds = selectedIds + doc.id
                        },
                        onToggleFavorite = {
                            scope.launch { documentRepository.setFavorite(doc.id, !doc.isFavorite) }
                        },
                        onRename = { renamingDoc = doc },
                        onMove = { movingDocIds = setOf(doc.id) },
                        onAddToGroup = { groupingDocIds = setOf(doc.id) },
                        onCopy = { scope.launch { managementCoordinator.copyDocument(doc.id) } },
                        onDelete = { deletingDocIds = setOf(doc.id) },
                        onRestore = { scope.launch { documentRepository.restore(doc.id) } },
                        onHardDelete = { hardDeletingDocId = doc.id }
                    )
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 160.dp),
                verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.sm),
                horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.sm)
            ) {
                items(displayedDocs, key = { it.id }) { doc ->
                    DocumentItemCard(
                        doc = doc,
                        isTrash = activeTab == DocumentFilterTab.TRASH,
                        isSelected = doc.id in selectedIds,
                        isSelectionMode = isSelectionMode,
                        onClick = {
                            if (isSelectionMode) {
                                selectedIds = if (doc.id in selectedIds) selectedIds - doc.id else selectedIds + doc.id
                            } else {
                                onOpenDocumentDetail(doc.id)
                            }
                        },
                        onLongClick = {
                            selectedIds = selectedIds + doc.id
                        },
                        onToggleFavorite = {
                            scope.launch { documentRepository.setFavorite(doc.id, !doc.isFavorite) }
                        },
                        onRename = { renamingDoc = doc },
                        onMove = { movingDocIds = setOf(doc.id) },
                        onAddToGroup = { groupingDocIds = setOf(doc.id) },
                        onCopy = { scope.launch { managementCoordinator.copyDocument(doc.id) } },
                        onDelete = { deletingDocIds = setOf(doc.id) },
                        onRestore = { scope.launch { documentRepository.restore(doc.id) } },
                        onHardDelete = { hardDeletingDocId = doc.id }
                    )
                }
            }
        }
    }

    renamingDoc?.let { target ->
        var newTitle by remember(target.id) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { renamingDoc = null },
            title = { Text("Rename Document") },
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
                        renamingDoc = null
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renamingDoc = null }) { Text("Cancel") }
            }
        )
    }

    movingDocIds?.let { ids ->
        AlertDialog(
            onDismissRequest = { movingDocIds = null },
            title = { Text("Move ${ids.size} ${if (ids.size == 1) "document" else "documents"} to") },
            text = {
                Column {
                    TextButton(onClick = {
                        scope.launch {
                            managementCoordinator.bulkMoveDocuments(ids, null)
                            movingDocIds = null
                            selectedIds = emptySet()
                        }
                    }) { Text("Root (No Folder)") }
                    folders.forEach { folder ->
                        TextButton(onClick = {
                            scope.launch {
                                managementCoordinator.bulkMoveDocuments(ids, folder.id)
                                movingDocIds = null
                                selectedIds = emptySet()
                            }
                        }) { Text(folder.name) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { movingDocIds = null }) { Text("Cancel") }
            }
        )
    }

    groupingDocIds?.let { ids ->
        AlertDialog(
            onDismissRequest = { groupingDocIds = null },
            title = { Text("Add ${ids.size} ${if (ids.size == 1) "document" else "documents"} to Group") },
            text = {
                if (groups.isEmpty()) {
                    Text("No groups created yet. Create a group from Home > Groups first.")
                } else {
                    Column {
                        groups.forEach { group ->
                            TextButton(onClick = {
                                scope.launch {
                                    groupRepository.addDocumentsToGroup(group.id, ids)
                                    groupingDocIds = null
                                    selectedIds = emptySet()
                                }
                            }) { Text(group.name) }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { groupingDocIds = null }) { Text("Cancel") }
            }
        )
    }

    deletingDocIds?.let { ids ->
        AlertDialog(
            onDismissRequest = { deletingDocIds = null },
            title = { Text("Move to Trash?") },
            text = {
                Text("Move ${ids.size} ${if (ids.size == 1) "document" else "documents"} to Trash? Physical files remain safe until permanently deleted.")
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        managementCoordinator.bulkSoftDeleteDocuments(ids)
                        deletingDocIds = null
                        selectedIds = emptySet()
                    }
                }) { Text("Move to Trash") }
            },
            dismissButton = {
                TextButton(onClick = { deletingDocIds = null }) { Text("Cancel") }
            }
        )
    }

    hardDeletingDocId?.let { id ->
        AlertDialog(
            onDismissRequest = { hardDeletingDocId = null },
            title = { Text("Delete Permanently?") },
            text = { Text("This will permanently remove the document and its local files. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        storageCoordinator.permanentlyDeleteDocument(id)
                        hardDeletingDocId = null
                    }
                }) { Text("Delete Forever") }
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
            text = { Text("Permanently remove all ${deletedDocs.size} trashed documents? This cannot be undone.") },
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DocumentItemCard(
    doc: Document,
    isTrash: Boolean,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onAddToGroup: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onRestore: () -> Unit,
    onHardDelete: () -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surface
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(DoxivaSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                if (isSelectionMode) {
                    Checkbox(checked = isSelected, onCheckedChange = { onClick() })
                }
                Column {
                    Text(text = doc.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "${doc.pageCount} pages",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (!isSelectionMode) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!isTrash) {
                        IconButton(onClick = onToggleFavorite) {
                            Icon(
                                imageVector = if (doc.isFavorite) Icons.Outlined.Star else Icons.Outlined.StarOutline,
                                contentDescription = "Favorite"
                            )
                        }
                    }
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "Actions")
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false }
                        ) {
                            if (isTrash) {
                                DropdownMenuItem(
                                    text = { Text("Restore") },
                                    leadingIcon = { Icon(Icons.Outlined.RestoreFromTrash, null) },
                                    onClick = {
                                        showMenu = false
                                        onRestore()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete Permanently") },
                                    leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                                    onClick = {
                                        showMenu = false
                                        onHardDelete()
                                    }
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text("Rename") },
                                    leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                                    onClick = {
                                        showMenu = false
                                        onRename()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Move") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.DriveFileMove, null) },
                                    onClick = {
                                        showMenu = false
                                        onMove()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Add to Group") },
                                    leadingIcon = { Icon(Icons.Outlined.CollectionsBookmark, null) },
                                    onClick = {
                                        showMenu = false
                                        onAddToGroup()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Copy") },
                                    leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
                                    onClick = {
                                        showMenu = false
                                        onCopy()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete") },
                                    leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                                    onClick = {
                                        showMenu = false
                                        onDelete()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
