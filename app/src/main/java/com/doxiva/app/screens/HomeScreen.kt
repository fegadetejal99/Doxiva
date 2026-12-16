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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.doxiva.core.data.repository.DocumentGroupRepository
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.data.repository.FolderRepository
import com.doxiva.core.ui.components.EmptyStateCard
import com.doxiva.core.ui.components.SectionHeader
import com.doxiva.core.ui.theme.DoxivaSpacing

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    documentRepository: DocumentRepository,
    folderRepository: FolderRepository,
    groupRepository: DocumentGroupRepository,
    onStartScan: () -> Unit,
    onOpenDocuments: () -> Unit,
    onOpenFolders: () -> Unit,
    onOpenGroups: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenPdfTools: () -> Unit,
    onOpenDocumentDetail: (String) -> Unit
) {
    val recentDocuments by documentRepository.observeRecent(limit = 5)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val favoriteDocuments by documentRepository.observeFavorites()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val folderCount by folderRepository.observeCount()
        .collectAsStateWithLifecycle(initialValue = 0)
    val groups by groupRepository.observeGroupsWithCount()
        .collectAsStateWithLifecycle(initialValue = emptyList())

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(DoxivaSpacing.md)
    ) {
        // App branding header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = Icons.Outlined.DocumentScanner,
                contentDescription = "Doxiva",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )
            Spacer(modifier = Modifier.width(DoxivaSpacing.sm))
            Column {
                Text(
                    text = "Doxiva",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Private, local-first document scanner",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(DoxivaSpacing.md))

        // Prominent Search Bar
        Surface(
            onClick = onOpenSearch,
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DoxivaSpacing.md, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = "Search",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.width(DoxivaSpacing.sm))
                Text(
                    text = "Search documents, OCR text, tags...",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(DoxivaSpacing.md))

        // Primary Scan CTA
        Button(
            onClick = onStartScan,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            shape = RoundedCornerShape(14.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.DocumentScanner,
                contentDescription = null,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(DoxivaSpacing.sm))
            Text(
                text = "Scan Document",
                style = MaterialTheme.typography.titleMedium
            )
        }

        Spacer(modifier = Modifier.height(DoxivaSpacing.md))

        // Compact Quick Access row (Folders, Groups, PDF Studio)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs),
            modifier = Modifier.fillMaxWidth()
        ) {
            AssistChip(
                onClick = onOpenFolders,
                label = { Text("Folders ($folderCount)") },
                leadingIcon = { Icon(Icons.Outlined.Folder, contentDescription = null) }
            )
            AssistChip(
                onClick = onOpenGroups,
                label = { Text("Groups (${groups.size})") },
                leadingIcon = { Icon(Icons.Outlined.CollectionsBookmark, contentDescription = null) }
            )
            AssistChip(
                onClick = onOpenPdfTools,
                label = { Text("PDF Studio") },
                leadingIcon = { Icon(Icons.Outlined.PictureAsPdf, contentDescription = null) }
            )
        }

        if (favoriteDocuments.isNotEmpty()) {
            Spacer(modifier = Modifier.height(DoxivaSpacing.lg))
            SectionHeader(
                title = "Favorites",
                actionLabel = "All",
                onActionClick = onOpenDocuments
            )
            Spacer(modifier = Modifier.height(DoxivaSpacing.xs))
            favoriteDocuments.take(3).forEach { doc ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp)
                        .clickable { onOpenDocumentDetail(doc.id) },
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(DoxivaSpacing.md),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Star,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(DoxivaSpacing.sm))
                        Column {
                            Text(doc.title, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "${doc.pageCount} ${if (doc.pageCount == 1) "page" else "pages"}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(DoxivaSpacing.lg))

        // Recent documents section
        SectionHeader(
            title = "Recent Documents",
            actionLabel = "View all",
            onActionClick = onOpenDocuments
        )
        Spacer(modifier = Modifier.height(DoxivaSpacing.xs))

        if (recentDocuments.isEmpty()) {
            EmptyStateCard(
                icon = Icons.Outlined.Description,
                title = "No documents yet",
                description = "Tap Scan Document above to capture pages or import photos from your gallery."
            )
        } else {
            recentDocuments.forEach { doc ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = DoxivaSpacing.xs)
                        .clickable { onOpenDocumentDetail(doc.id) },
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(DoxivaSpacing.md),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = doc.title,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "${doc.pageCount} ${if (doc.pageCount == 1) "page" else "pages"}" +
                                    (doc.category?.let { " • $it" } ?: ""),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        FilledTonalButton(onClick = { onOpenDocumentDetail(doc.id) }) {
                            Text("Open")
                        }
                    }
                }
            }
        }
    }
}
