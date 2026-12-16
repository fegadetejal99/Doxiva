package com.doxiva.app.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.repository.DocumentGroupRepository
import com.doxiva.core.data.repository.FolderRepository
import com.doxiva.core.data.search.SearchRepository
import com.doxiva.core.model.DocumentCategory
import com.doxiva.core.model.DocumentSearchResult
import com.doxiva.core.model.SearchFilter
import com.doxiva.core.ui.components.EmptyStateCard
import com.doxiva.core.ui.theme.DoxivaSpacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    searchRepository: SearchRepository,
    folderRepository: FolderRepository,
    groupRepository: DocumentGroupRepository,
    onBack: () -> Unit,
    onOpenDocument: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val folders by folderRepository.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val groups by groupRepository.observeAllGroups().collectAsStateWithLifecycle(initialValue = emptyList())

    var filter by remember { mutableStateOf(SearchFilter()) }
    var sortOption by remember { mutableStateOf(DocumentSortOption.MODIFIED_DESC) }
    var results by remember { mutableStateOf<List<DocumentSearchResult>>(emptyList()) }
    var statusText by remember { mutableStateOf<String?>(null) }

    val sortedResults = remember(results, sortOption) {
        when (sortOption) {
            DocumentSortOption.MODIFIED_DESC -> results.sortedByDescending { it.document.updatedAt }
            DocumentSortOption.CREATED_DESC -> results.sortedByDescending { it.document.createdAt }
            DocumentSortOption.NAME_ASC -> results.sortedBy { it.document.title.lowercase() }
        }
    }

    var showCategoryPicker by remember { mutableStateOf(false) }
    var showFolderPicker by remember { mutableStateOf(false) }
    var showGroupPicker by remember { mutableStateOf(false) }

    LaunchedEffect(filter) {
        delay(120)
        val res = searchRepository.search(filter)
        if (res is AppResult.Success) {
            results = res.data
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Search Documents") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        scope.launch {
                            val res = searchRepository.rebuildIndex()
                            if (res is AppResult.Success) {
                                statusText = "Rebuilt index (${res.data} documents)"
                                val refreshed = searchRepository.search(filter)
                                if (refreshed is AppResult.Success) results = refreshed.data
                            }
                        }
                    }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Rebuild index")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(DoxivaSpacing.md)
        ) {
            OutlinedTextField(
                value = filter.query,
                onValueChange = { filter = filter.copy(query = it) },
                placeholder = { Text("Search title, OCR text, tags, ref #, issuer, folder, group...") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = {
                    if (filter.query.isNotEmpty()) {
                        IconButton(onClick = { filter = filter.copy(query = "") }) {
                            Icon(Icons.Outlined.Clear, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(DoxivaSpacing.sm))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)
            ) {
                FilterChip(
                    selected = filter.favoritesOnly,
                    onClick = { filter = filter.copy(favoritesOnly = !filter.favoritesOnly) },
                    label = { Text("Favorites") }
                )
                FilterChip(
                    selected = filter.category != null,
                    onClick = { showCategoryPicker = true },
                    label = { Text(filter.category ?: "Category") }
                )
                FilterChip(
                    selected = filter.folderId != null,
                    onClick = { showFolderPicker = true },
                    label = {
                        Text(folders.firstOrNull { it.id == filter.folderId }?.name ?: "Folder")
                    }
                )
                FilterChip(
                    selected = filter.groupId != null,
                    onClick = { showGroupPicker = true },
                    label = {
                        Text(groups.firstOrNull { it.id == filter.groupId }?.name ?: "Group")
                    }
                )
                FilterChip(
                    selected = filter.dateFromMillis != null,
                    onClick = {
                        val sevenDaysAgo = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
                        filter = if (filter.dateFromMillis == null) {
                            filter.copy(dateFromMillis = sevenDaysAgo)
                        } else {
                            filter.copy(dateFromMillis = null)
                        }
                    },
                    label = { Text("Last 7 days") }
                )
                FilterChip(
                    selected = sortOption != DocumentSortOption.MODIFIED_DESC,
                    onClick = {
                        sortOption = when (sortOption) {
                            DocumentSortOption.MODIFIED_DESC -> DocumentSortOption.NAME_ASC
                            DocumentSortOption.NAME_ASC -> DocumentSortOption.CREATED_DESC
                            DocumentSortOption.CREATED_DESC -> DocumentSortOption.MODIFIED_DESC
                        }
                    },
                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Sort, contentDescription = null) },
                    label = { Text(sortOption.label) }
                )
            }

            statusText?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(modifier = Modifier.height(DoxivaSpacing.sm))

            if (sortedResults.isEmpty()) {
                EmptyStateCard(
                    icon = Icons.Outlined.Search,
                    title = "No matching documents",
                    description = "Try a different keyword or adjust active filters."
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)) {
                    items(sortedResults, key = { it.document.id }) { hit ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenDocument(hit.document.id) },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(modifier = Modifier.padding(DoxivaSpacing.md)) {
                                Text(
                                    text = highlightTerms(hit.document.title, filter.query),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)) {
                                    Text(
                                        text = "${hit.document.pageCount} pages",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (hit.matchedFields.isNotEmpty()) {
                                        Text(
                                            text = "• Matched: ${hit.matchedFields.joinToString(", ")}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                hit.matchedSnippet?.let { snippet ->
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = highlightTerms(snippet, filter.query),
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

    if (showCategoryPicker) {
        AlertDialog(
            onDismissRequest = { showCategoryPicker = false },
            title = { Text("Filter by Category") },
            text = {
                Column {
                    TextButton(onClick = {
                        filter = filter.copy(category = null)
                        showCategoryPicker = false
                    }) { Text("All Categories") }
                    DocumentCategory.entries.forEach { cat ->
                        TextButton(onClick = {
                            filter = filter.copy(category = cat.displayName)
                            showCategoryPicker = false
                        }) { Text(cat.displayName) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showCategoryPicker = false }) { Text("Cancel") } }
        )
    }

    if (showFolderPicker) {
        AlertDialog(
            onDismissRequest = { showFolderPicker = false },
            title = { Text("Filter by Folder") },
            text = {
                Column {
                    TextButton(onClick = {
                        filter = filter.copy(folderId = null)
                        showFolderPicker = false
                    }) { Text("All Folders") }
                    folders.forEach { folder ->
                        TextButton(onClick = {
                            filter = filter.copy(folderId = folder.id)
                            showFolderPicker = false
                        }) { Text(folder.name) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showFolderPicker = false }) { Text("Cancel") } }
        )
    }

    if (showGroupPicker) {
        AlertDialog(
            onDismissRequest = { showGroupPicker = false },
            title = { Text("Filter by Group") },
            text = {
                Column {
                    TextButton(onClick = {
                        filter = filter.copy(groupId = null)
                        showGroupPicker = false
                    }) { Text("All Groups") }
                    groups.forEach { group ->
                        TextButton(onClick = {
                            filter = filter.copy(groupId = group.id)
                            showGroupPicker = false
                        }) { Text(group.name) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showGroupPicker = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun highlightTerms(text: String, query: String) = buildAnnotatedString {
    val tokens = query.trim().split(Regex("""\s+""")).filter { it.isNotBlank() }
    if (tokens.isEmpty()) {
        append(text)
        return@buildAnnotatedString
    }
    val highlightBg = MaterialTheme.colorScheme.primaryContainer
    val lower = text.lowercase()
    var index = 0
    while (index < text.length) {
        var matchedToken: String? = null
        for (token in tokens) {
            if (lower.startsWith(token.lowercase(), startIndex = index)) {
                matchedToken = text.substring(index, index + token.length)
                break
            }
        }
        if (matchedToken != null) {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, background = highlightBg)) {
                append(matchedToken)
            }
            index += matchedToken.length
        } else {
            append(text[index])
            index++
        }
    }
}
