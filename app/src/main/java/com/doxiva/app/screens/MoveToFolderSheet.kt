package com.doxiva.app.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.doxiva.core.model.Folder
import com.doxiva.core.ui.theme.DoxivaSpacing

private val MoveFolderTint = Color(0xFFE5B342)

private data class FolderRowEntry(
    val folder: Folder,
    val depth: Int
)

private fun buildOrderedFolderTree(folders: List<Folder>): List<FolderRowEntry> {
    val byParent = folders.groupBy { it.parentId }
    val result = mutableListOf<FolderRowEntry>()
    val visited = mutableSetOf<String>()

    fun visit(parentId: String?, depth: Int) {
        val children = byParent[parentId].orEmpty().sortedBy { it.name.lowercase() }
        for (child in children) {
            if (visited.add(child.id)) {
                result.add(FolderRowEntry(child, depth))
                visit(child.id, depth + 1)
            }
        }
    }

    visit(null, 0)
    // Catch any orphaned folders just in case
    folders.sortedBy { it.name.lowercase() }.forEach { folder ->
        if (visited.add(folder.id)) {
            result.add(FolderRowEntry(folder, 0))
        }
    }
    return result
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoveToFolderSheet(
    documentTitle: String,
    currentFolderId: String?,
    folders: List<Folder>,
    onSelectFolder: (String?) -> Unit,
    onCreateAndMove: ((String) -> Unit)? = null,
    creatingDocument: Boolean = false,
    heading: String? = null,
    onDismiss: () -> Unit
) {
    val tree = remember(folders) { buildOrderedFolderTree(folders) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(currentFolderId) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("workflow", android.content.Context.MODE_PRIVATE) }
    val recent = remember { prefs.getString("recentFolders", "").orEmpty().split(",").filter { it.isNotBlank() } }
    val matches = tree.filter { it.folder.name.contains(query.trim(), ignoreCase = true) }
    var showNewFolderDialog by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DoxivaSpacing.md)
                .padding(bottom = DoxivaSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = heading ?: if (creatingDocument) "Save to Folder" else "Move to Folder",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = documentTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (onCreateAndMove != null && tree.isNotEmpty()) {
                    TextButton(onClick = { showNewFolderDialog = true }) {
                        Icon(
                            imageVector = Icons.Outlined.CreateNewFolder,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("New")
                    }
                }
            }

            if (tree.size > 4) {
                OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("Search folders") },
                    modifier = Modifier.fillMaxWidth())
            }
            if (creatingDocument || currentFolderId != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { selected = null }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (selected == null) "✓ Docs" else "Docs",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Show directly in Docs",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                if (tree.isNotEmpty()) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                }
            }

            if (tree.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = DoxivaSpacing.lg),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "No folders created yet",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (onCreateAndMove != null) {
                        FilledTonalButton(onClick = { showNewFolderDialog = true }) {
                            Icon(
                                imageVector = Icons.Outlined.CreateNewFolder,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Create New Folder")
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false)
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val shortcuts = recent.mapNotNull { id -> tree.find { it.folder.id == id } }
                    if (query.isEmpty() && tree.size > 4 && shortcuts.isNotEmpty()) {
                        item { Text("Recent locations", style = MaterialTheme.typography.labelMedium) }
                        items(shortcuts, key = { "recent-" + it.folder.id }) { entry ->
                            Text(entry.folder.name, Modifier.fillMaxWidth().clickable { selected = entry.folder.id }.padding(12.dp))
                        }
                        item { Text("All folders", style = MaterialTheme.typography.labelMedium) }
                    }
                    if (matches.isEmpty()) item { Text("No matching folders") }
                    items(matches, key = { it.folder.id }) { entry ->
                        val isCurrent = entry.folder.id == selected
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isCurrent) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                            } else {
                                Color.Transparent
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = creatingDocument || !isCurrent) {
                                    selected = entry.folder.id
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = (12 + entry.depth.coerceAtMost(6) * 20).dp,
                                        end = 12.dp,
                                        top = 10.dp,
                                        bottom = 10.dp
                                    ),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Folder,
                                    contentDescription = null,
                                    tint = MoveFolderTint,
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = entry.folder.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isCurrent) {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = "Current folder",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val name = folders.find { it.id == selected }?.name ?: "Docs"
            androidx.compose.material3.Button(
                modifier = Modifier.fillMaxWidth(),
                enabled = (creatingDocument || selected != currentFolderId) && (selected == null || folders.any { it.id == selected }),
                onClick = {
                    selected?.let { id ->
                        prefs.edit().putString("recentFolders", (listOf(id) + recent).distinct().take(3).joinToString(",")).apply()
                    }
                    onSelectFolder(selected)
                }
            ) {
                val verb = when {
                    heading?.startsWith("Copy") == true -> "Copy"
                    !creatingDocument || heading?.startsWith("Move") == true -> "Move"
                    heading != null -> "Choose"
                    else -> "Save to"
                }
                Text("$verb • $name", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }

    if (showNewFolderDialog && onCreateAndMove != null) {
        var name by remember { mutableStateOf("") }
        val focusRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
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
                TextButton(
                    enabled = name.trim().isNotEmpty(),
                    onClick = {
                        val trimmed = name.trim()
                        showNewFolderDialog = false
                        onCreateAndMove(trimmed)
                    }
                ) { Text(if (creatingDocument) "Create & Save" else "Create & Move") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") }
            }
        )
    }
}
