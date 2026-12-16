package com.doxiva.app.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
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
import com.doxiva.core.data.repository.DocumentGroupRepository
import com.doxiva.core.data.repository.DocumentMetadataRepository
import com.doxiva.core.data.repository.DocumentPageRepository
import com.doxiva.core.data.repository.DocumentRepository
import com.doxiva.core.data.repository.FolderRepository
import com.doxiva.core.data.reminder.DocumentReminderService
import com.doxiva.core.data.service.OcrService
import com.doxiva.core.data.storage.DocumentManagementCoordinator
import com.doxiva.core.model.Document
import com.doxiva.core.model.DocumentPage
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
    groupRepository: DocumentGroupRepository,
    metadataRepository: DocumentMetadataRepository,
    ocrService: OcrService,
    storageAdapter: StorageAdapter,
    managementCoordinator: DocumentManagementCoordinator,
    reminderService: DocumentReminderService,
    onBack: () -> Unit,
    onOpenPdfTools: (String) -> Unit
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
    val allGroups by groupRepository.observeAllGroups()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val docGroups by groupRepository.observeGroupsForDocument(documentId)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val metadata by metadataRepository.observeMetadata(documentId)
        .collectAsStateWithLifecycle(initialValue = null)

    var showRenameDialog by remember { mutableStateOf(false) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var showGroupsDialog by remember { mutableStateOf(false) }
    var showMetadataDialog by remember { mutableStateOf(false) }
    var showReminderDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        showReminderDialog = true
    }
    var isRunningOcr by remember { mutableStateOf(false) }
    var ocrError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(documentId) {
        val res = documentRepository.getById(documentId)
        if (res is AppResult.Success) {
            document = res.data
        }
    }

    val currentDoc = document
    val dateFormat = remember { SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.US) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(currentDoc?.title ?: "Document") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (currentDoc != null) {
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
                        IconButton(onClick = { showRenameDialog = true }) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Rename")
                        }
                        IconButton(onClick = { showDeleteConfirm = true }) {
                            Icon(Icons.Outlined.Delete, contentDescription = "Delete")
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        if (currentDoc == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(DoxivaSpacing.md),
            verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.md)
        ) {
            item {
                Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(DoxivaSpacing.md)) {
                        Text(currentDoc.title, style = MaterialTheme.typography.titleLarge)
                        Spacer(modifier = Modifier.height(DoxivaSpacing.xs))
                        Text(
                            text = "${currentDoc.pageCount} pages • ${currentDoc.documentType} • ${currentDoc.storageProvider.name}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Created: ${dateFormat.format(Date(currentDoc.createdAt))}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Modified: ${dateFormat.format(Date(currentDoc.updatedAt))}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (docGroups.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(DoxivaSpacing.xs))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)) {
                                docGroups.forEach { grp ->
                                    AssistChip(
                                        onClick = { showGroupsDialog = true },
                                        label = { Text(grp.name) },
                                        leadingIcon = { Icon(Icons.Outlined.CollectionsBookmark, null) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.sm)
                ) {
                    OutlinedButton(
                        onClick = { onOpenPdfTools(currentDoc.id) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.PictureAsPdf, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("PDF")
                    }
                    OutlinedButton(
                        onClick = { showMoveDialog = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.FolderOpen, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Move")
                    }
                    OutlinedButton(
                        onClick = { showGroupsDialog = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.CollectionsBookmark, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Groups")
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                managementCoordinator.copyDocument(currentDoc.id)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Copy")
                    }
                }
            }

            item {
                Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(DoxivaSpacing.md)) {
                        Text("OCR & Metadata", style = MaterialTheme.typography.titleMedium)
                        Spacer(modifier = Modifier.height(DoxivaSpacing.xs))
                        val meta = metadata
                        if (meta != null) {
                            Text(
                                text = "Category: ${meta.category ?: "Unclassified"} • ${if (meta.isUserVerified) "Verified" else "Auto-extracted"}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            meta.issuer?.let {
                                Text("Issuer: $it", style = MaterialTheme.typography.bodyMedium)
                            }
                            meta.referenceNumber?.let {
                                Text("Ref: $it", style = MaterialTheme.typography.bodyMedium)
                            }
                            meta.ocrText?.take(180)?.let { preview ->
                                Spacer(modifier = Modifier.height(DoxivaSpacing.xs))
                                Text(
                                    text = preview + if ((meta.ocrText?.length ?: 0) > 180) "..." else "",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            Text(
                                text = "No OCR text or metadata extracted yet.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        ocrError?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Spacer(modifier = Modifier.height(DoxivaSpacing.sm))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.sm)
                        ) {
                            OutlinedButton(
                                enabled = !isRunningOcr,
                                onClick = {
                                    scope.launch {
                                        isRunningOcr = true
                                        ocrError = null
                                        val res = ocrService.analyzeAndSaveMetadata(currentDoc.id)
                                        if (res is AppResult.Error) {
                                            ocrError = res.error.message
                                        } else {
                                            val refreshed = documentRepository.getById(currentDoc.id)
                                            if (refreshed is AppResult.Success) document = refreshed.data
                                        }
                                        isRunningOcr = false
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.DocumentScanner, contentDescription = null)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(if (isRunningOcr) "Running OCR..." else "Run OCR")
                            }
                            OutlinedButton(
                                onClick = { showMetadataDialog = true },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.Edit, contentDescription = null)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Edit Metadata")
                            }
                        }
                        Spacer(modifier = Modifier.height(DoxivaSpacing.xs))
                        OutlinedButton(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    showReminderDialog = true
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Outlined.NotificationsActive, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                activeReminder?.let {
                                    "Reminder: ${dateFormat.format(Date(it.triggerAt))}"
                                } ?: "Set Expiry / Renewal Reminder"
                            )
                        }
                    }
                }
            }

            itemsIndexed(pages, key = { _, p -> p.id }) { idx, page ->
                DocumentPagePreviewItem(
                    page = page,
                    pageNumber = idx + 1,
                    storageAdapter = storageAdapter
                )
            }
        }
    }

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
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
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
        AlertDialog(
            onDismissRequest = { showMoveDialog = false },
            title = { Text("Move to Folder") },
            text = {
                Column {
                    TextButton(onClick = {
                        scope.launch {
                            documentRepository.moveToFolder(currentDoc.id, null)
                            document = currentDoc.copy(folderId = null)
                            showMoveDialog = false
                        }
                    }) { Text("Root (No Folder)") }
                    folders.forEach { folder ->
                        TextButton(onClick = {
                            scope.launch {
                                documentRepository.moveToFolder(currentDoc.id, folder.id)
                                document = currentDoc.copy(folderId = folder.id)
                                showMoveDialog = false
                            }
                        }) { Text(folder.name) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showMoveDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showGroupsDialog && currentDoc != null) {
        var selectedGroupIds by remember(docGroups) {
            mutableStateOf(docGroups.map { it.id }.toSet())
        }
        AlertDialog(
            onDismissRequest = { showGroupsDialog = false },
            title = { Text("Manage Document Groups") },
            text = {
                if (allGroups.isEmpty()) {
                    Text("No groups created yet.")
                } else {
                    Column {
                        allGroups.forEach { group ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedGroupIds = if (group.id in selectedGroupIds) {
                                            selectedGroupIds - group.id
                                        } else {
                                            selectedGroupIds + group.id
                                        }
                                    },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = group.id in selectedGroupIds,
                                    onCheckedChange = {
                                        selectedGroupIds = if (group.id in selectedGroupIds) {
                                            selectedGroupIds - group.id
                                        } else {
                                            selectedGroupIds + group.id
                                        }
                                    }
                                )
                                Text(group.name)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        groupRepository.setGroupsForDocument(currentDoc.id, selectedGroupIds)
                        showGroupsDialog = false
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showGroupsDialog = false }) { Text("Cancel") }
            }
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
}

@Composable
private fun DocumentPagePreviewItem(
    page: DocumentPage,
    pageNumber: Int,
    storageAdapter: StorageAdapter
) {
    val bitmap by produceState<Bitmap?>(initialValue = null, page.id, page.processedImagePath, page.originalImagePath) {
        val ref = page.processedImagePath ?: page.originalImagePath ?: return@produceState
        val bytesRes = storageAdapter.read(ref)
        if (bytesRes is AppResult.Success) {
            value = withContext(Dispatchers.Default) {
                val bytes = bytesRes.data
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            }
        }
    }

    Card(shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(DoxivaSpacing.sm)) {
            Text(
                text = "Page $pageNumber" + if (page.processedImagePath != null) " (Enhanced)" else "",
                style = MaterialTheme.typography.labelLarge
            )
            Spacer(modifier = Modifier.height(DoxivaSpacing.xs))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(320.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap!!.asImageBitmap(),
                        contentDescription = "Page $pageNumber",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    CircularProgressIndicator()
                }
            }
        }
    }
}
