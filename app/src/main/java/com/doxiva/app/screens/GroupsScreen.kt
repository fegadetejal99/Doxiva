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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import com.doxiva.core.data.repository.DocumentGroupRepository
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.model.DocumentGroup
import com.doxiva.core.ui.components.EmptyStateCard
import com.doxiva.core.ui.theme.DoxivaSpacing
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupsScreen(
    groupRepository: DocumentGroupRepository,
    onBack: () -> Unit,
    onOpenGroup: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val groups by groupRepository.observeGroupsWithCount()
        .collectAsStateWithLifecycle(initialValue = emptyList())

    var showCreateDialog by remember { mutableStateOf(false) }
    var renamingGroup by remember { mutableStateOf<DocumentGroup?>(null) }
    var deletingGroup by remember { mutableStateOf<DocumentGroup?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Document Groups") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showCreateDialog = true }) {
                Icon(Icons.Outlined.Add, contentDescription = "New Group")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(DoxivaSpacing.md)
        ) {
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
                Spacer(modifier = Modifier.height(DoxivaSpacing.sm))
            }

            if (groups.isEmpty()) {
                EmptyStateCard(
                    icon = Icons.Outlined.CollectionsBookmark,
                    title = "No document groups",
                    description = "Groups let you collect related documents across folders without duplicating files."
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)) {
                    items(groups, key = { it.group.id }) { item ->
                        var showMenu by remember { mutableStateOf(false) }
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenGroup(item.group.id) },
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
                                        imageVector = Icons.Outlined.CollectionsBookmark,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(modifier = Modifier.width(DoxivaSpacing.sm))
                                    Column {
                                        Text(item.group.name, style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            text = "${item.documentCount} ${if (item.documentCount == 1) "document" else "documents"}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                IconButton(onClick = { showMenu = true }) {
                                    Icon(Icons.Outlined.MoreVert, contentDescription = "Group actions")
                                    DropdownMenu(
                                        expanded = showMenu,
                                        onDismissRequest = { showMenu = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Rename") },
                                            leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                                            onClick = {
                                                showMenu = false
                                                renamingGroup = item.group
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Delete Group") },
                                            leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                                            onClick = {
                                                showMenu = false
                                                deletingGroup = item.group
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
    }

    if (showCreateDialog) {
        var name by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("New Group") },
            text = {
                Column {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Group name") },
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.height(DoxivaSpacing.xs))
                    OutlinedTextField(
                        value = desc,
                        onValueChange = { desc = it },
                        label = { Text("Description (optional)") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val res = groupRepository.saveGroup(
                            DocumentGroup(
                                name = name,
                                description = desc.trim().ifEmpty { null },
                                createdAt = System.currentTimeMillis()
                            )
                        )
                        if (res is AppResult.Error) errorMessage = res.error.message
                        else errorMessage = null
                        showCreateDialog = false
                    }
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            }
        )
    }

    renamingGroup?.let { target ->
        var newName by remember(target.id) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renamingGroup = null },
            title = { Text("Rename Group") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Group name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val res = groupRepository.renameGroup(target.id, newName)
                        if (res is AppResult.Error) errorMessage = res.error.message
                        renamingGroup = null
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renamingGroup = null }) { Text("Cancel") }
            }
        )
    }

    deletingGroup?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingGroup = null },
            title = { Text("Delete Group?") },
            text = {
                Text("Delete \"${target.name}\"? Documents in this group will NOT be deleted.")
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        groupRepository.deleteGroup(target.id)
                        deletingGroup = null
                    }
                }) { Text("Delete Group") }
            },
            dismissButton = {
                TextButton(onClick = { deletingGroup = null }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupDetailScreen(
    groupId: String,
    groupRepository: DocumentGroupRepository,
    documentRepository: DocumentRepository,
    onBack: () -> Unit,
    onOpenDocumentDetail: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val groups by groupRepository.observeAllGroups().collectAsStateWithLifecycle(initialValue = emptyList())
    val groupDocs by groupRepository.observeDocumentsInGroup(groupId).collectAsStateWithLifecycle(initialValue = emptyList())
    val allDocs by documentRepository.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())

    val currentGroup = groups.firstOrNull { it.id == groupId }
    var showAddDocsDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(currentGroup?.name ?: "Group") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAddDocsDialog = true }) {
                Icon(Icons.Outlined.Add, contentDescription = "Add documents to group")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(DoxivaSpacing.md)
        ) {
            if (groupDocs.isEmpty()) {
                EmptyStateCard(
                    icon = Icons.Outlined.Description,
                    title = "No documents in group",
                    description = "Tap + to add existing documents to this group."
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)) {
                    items(groupDocs, key = { it.id }) { doc ->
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
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(doc.title, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = "${doc.pageCount} pages",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = {
                                    scope.launch {
                                        groupRepository.removeDocumentFromGroup(groupId, doc.id)
                                    }
                                }) {
                                    Icon(
                                        imageVector = Icons.Outlined.RemoveCircleOutline,
                                        contentDescription = "Remove from group"
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDocsDialog) {
        val existingIds = groupDocs.map { it.id }.toSet()
        val availableDocs = allDocs.filter { it.id !in existingIds }
        var pickedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

        AlertDialog(
            onDismissRequest = { showAddDocsDialog = false },
            title = { Text("Add Documents to Group") },
            text = {
                if (availableDocs.isEmpty()) {
                    Text("All documents are already in this group.")
                } else {
                    Column {
                        availableDocs.forEach { doc ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        pickedIds = if (doc.id in pickedIds) pickedIds - doc.id else pickedIds + doc.id
                                    },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = doc.id in pickedIds,
                                    onCheckedChange = {
                                        pickedIds = if (doc.id in pickedIds) pickedIds - doc.id else pickedIds + doc.id
                                    }
                                )
                                Text(doc.title)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = pickedIds.isNotEmpty(),
                    onClick = {
                        scope.launch {
                            groupRepository.addDocumentsToGroup(groupId, pickedIds)
                            showAddDocsDialog = false
                        }
                    }
                ) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { showAddDocsDialog = false }) { Text("Cancel") }
            }
        )
    }
}
