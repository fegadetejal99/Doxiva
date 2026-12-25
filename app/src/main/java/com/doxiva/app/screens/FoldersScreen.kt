package com.doxiva.app.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.data.repository.FolderRepository
import com.doxiva.core.data.storage.DocumentManagementCoordinator
import com.doxiva.core.model.Folder
import com.doxiva.core.ui.components.EmptyStateCard
import com.doxiva.core.ui.theme.DoxivaSpacing
import kotlinx.coroutines.launch

@Composable
fun FoldersScreen(
    folderRepository: FolderRepository,
    documentRepository: DocumentRepository,
    managementCoordinator: DocumentManagementCoordinator,
    onOpenDocumentDetail: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val allFolders by folderRepository.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val allDocs by documentRepository.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())

    var currentFolderId by remember { mutableStateOf<String?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var renamingFolder by remember { mutableStateOf<Folder?>(null) }
    var movingFolder by remember { mutableStateOf<Folder?>(null) }
    var deletingFolder by remember { mutableStateOf<Folder?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val folderMap = remember(allFolders) { allFolders.associateBy { it.id } }

    val breadcrumbs = remember(currentFolderId, folderMap) {
        val path = mutableListOf<Folder>()
        var cursor = currentFolderId
        val visited = mutableSetOf<String>()
        while (cursor != null && visited.add(cursor)) {
            val f = folderMap[cursor] ?: break
            path.add(0, f)
            cursor = f.parentId
        }
        path
    }

    val childFolders = remember(allFolders, currentFolderId) {
        allFolders.filter { it.parentId == currentFolderId }
    }
    val folderDocuments = remember(allDocs, currentFolderId) {
        allDocs.filter { it.folderId == currentFolderId }
    }

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(onClick = { showCreateDialog = true }) {
                Icon(Icons.Outlined.CreateNewFolder, contentDescription = "New Folder")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(DoxivaSpacing.md)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (currentFolderId != null) {
                    IconButton(onClick = {
                        currentFolderId = folderMap[currentFolderId]?.parentId
                    }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Up")
                    }
                }
                Text(
                    text = folderMap[currentFolderId]?.name ?: "Folders",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            // Breadcrumbs
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item {
                    TextButton(onClick = { currentFolderId = null }) {
                        Text("Root")
                    }
                }
                items(breadcrumbs, key = { it.id }) { crumb ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(">")
                        TextButton(onClick = { currentFolderId = crumb.id }) {
                            Text(crumb.name)
                        }
                    }
                }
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
                        modifier = Modifier.padding(DoxivaSpacing.sm)
                    )
                }
                Spacer(modifier = Modifier.height(DoxivaSpacing.xs))
            }

            Spacer(modifier = Modifier.height(DoxivaSpacing.sm))

            if (childFolders.isEmpty() && folderDocuments.isEmpty()) {
                EmptyStateCard(
                    icon = Icons.Outlined.Folder,
                    title = "Empty folder",
                    description = "Tap the + button to create a subfolder here."
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)) {
                    items(childFolders, key = { "folder_${it.id}" }) { folder ->
                        var showMenu by remember { mutableStateOf(false) }
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { currentFolderId = folder.id },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(DoxivaSpacing.md),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Outlined.Folder,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(modifier = Modifier.width(DoxivaSpacing.sm))
                                    Text(text = folder.name, style = MaterialTheme.typography.titleMedium)
                                }
                                IconButton(onClick = { showMenu = true }) {
                                    Icon(Icons.Outlined.MoreVert, contentDescription = "Folder actions")
                                    DropdownMenu(
                                        expanded = showMenu,
                                        onDismissRequest = { showMenu = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Rename") },
                                            leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                                            onClick = {
                                                showMenu = false
                                                renamingFolder = folder
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Move") },
                                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.DriveFileMove, null) },
                                            onClick = {
                                                showMenu = false
                                                movingFolder = folder
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Delete") },
                                            leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                                            onClick = {
                                                showMenu = false
                                                deletingFolder = folder
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    items(folderDocuments, key = { "doc_${it.id}" }) { doc ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenDocumentDetail(doc.id) },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(DoxivaSpacing.md),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Description,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                                Spacer(modifier = Modifier.width(DoxivaSpacing.sm))
                                Column {
                                    Text(doc.title, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${doc.pageCount} pages",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("New Folder") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Folder name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val now = System.currentTimeMillis()
                    scope.launch {
                        val res = folderRepository.save(
                            Folder(
                                name = name.trim(),
                                parentId = currentFolderId,
                                createdAt = now,
                                updatedAt = now
                            )
                        )
                        if (res is AppResult.Error) {
                            errorMessage = res.error.message
                        } else {
                            errorMessage = null
                        }
                        showCreateDialog = false
                    }
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            }
        )
    }

    renamingFolder?.let { target ->
        var newName by remember(target.id) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renamingFolder = null },
            title = { Text("Rename Folder") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Folder name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val res = folderRepository.rename(target.id, newName)
                        if (res is AppResult.Error) errorMessage = res.error.message
                        renamingFolder = null
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renamingFolder = null }) { Text("Cancel") }
            }
        )
    }

    movingFolder?.let { target ->
        AlertDialog(
            onDismissRequest = { movingFolder = null },
            title = { Text("Move \"${target.name}\" to") },
            text = {
                Column {
                    TextButton(onClick = {
                        scope.launch {
                            val res = folderRepository.moveFolder(target.id, null)
                            if (res is AppResult.Error) errorMessage = res.error.message
                            movingFolder = null
                        }
                    }) { Text("Root") }
                    allFolders.filter { it.id != target.id }.forEach { candidate ->
                        TextButton(onClick = {
                            scope.launch {
                                val res = folderRepository.moveFolder(target.id, candidate.id)
                                if (res is AppResult.Error) errorMessage = res.error.message
                                movingFolder = null
                            }
                        }) { Text(candidate.name) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { movingFolder = null }) { Text("Cancel") }
            }
        )
    }

    deletingFolder?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingFolder = null },
            title = { Text("Delete Folder?") },
            text = {
                Text("Delete \"${target.name}\"? Any subfolders and documents inside will be safely moved up to the parent folder.")
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val res = managementCoordinator.deleteFolderSafely(target.id)
                        if (res is AppResult.Error) errorMessage = res.error.message
                        deletingFolder = null
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deletingFolder = null }) { Text("Cancel") }
            }
        )
    }
}
