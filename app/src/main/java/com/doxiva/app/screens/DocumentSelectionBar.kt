package com.doxiva.app.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.doxiva.core.data.repository.DocumentPageRepository
import com.doxiva.core.storage.DocumentStorageLayout
import com.doxiva.core.storage.StorageAdapter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.pdf.DocumentExportService
import com.doxiva.core.data.repository.FolderRepository
import com.doxiva.core.data.repository.UserPreferencesRepository
import com.doxiva.core.data.storage.DocumentManagementCoordinator
import com.doxiva.core.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private enum class Destination(val heading: String) {
    MOVE("Move to folder"), COPY("Copy to folder"), MERGE("Save merged document in")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DocumentSelectionBar(
    pageRepository: DocumentPageRepository,
    storage: StorageAdapter,
    documents: List<Document>,
    currentFolderId: String?,
    folders: List<Folder>,
    folderRepository: FolderRepository,
    preferences: UserPreferencesRepository,
    management: DocumentManagementCoordinator,
    exporter: DocumentExportService,
    onDelete: () -> Unit,
    onSelected: (Set<String>) -> Unit,
    onOpen: (String) -> Unit,
    feedback: (AppResult<*>, String?) -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var destination by remember { mutableStateOf<Destination?>(null) }
    var order by remember { mutableStateOf<List<Document>>(emptyList()) }
    var folderId by remember { mutableStateOf<String?>(null) }
    var trash by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var title by remember { mutableStateOf("") }
    val ids = documents.map { it.id }.toSet()
    if (documents.isEmpty()) return

    fun runAction(message: String, action: suspend () -> Unit) {
        if (busy != null) return
        busy = message
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                feedback(AppResult.Error(AppError.Unknown("Could not complete action", e)), null)
            } finally {
                busy = null
            }
        }
    }

    fun choose(target: String?) {
        val operation = destination ?: return
        destination = null
        when (operation) {
            Destination.MERGE -> folderId = target
            Destination.MOVE -> runAction("Moving documents…") {
                val result = management.bulkMoveDocuments(ids, target)
                feedback(result, "Moved ${ids.size} documents")
                if (result is AppResult.Success) onSelected(emptySet())
            }
            Destination.COPY -> runAction("Copying documents…") {
                val pending = ids.toMutableSet()
                for (id in ids) {
                    val result = management.copyDocument(id, target, useSourceFolder = false)
                    if (result is AppResult.Error) {
                        onSelected(pending.toSet())
                        feedback(result, null)
                        return@runAction
                    }
                    pending.remove(id)
                }
                feedback(AppResult.Success(Unit), "Copied ${ids.size} documents")
                onSelected(emptySet())
            }
        }
    }

    Surface(shadowElevation = 6.dp, tonalElevation = 2.dp) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 6.dp, vertical = 8.dp)) {
            SelectionAction("Delete", Icons.Outlined.DeleteOutline, onClick = onDelete)
            SelectionAction("Share", Icons.Outlined.Share) {
                runAction("Preparing PDFs…") {
                    val result = shareDocuments(context, documents, exporter, preferences)
                    if (result is AppResult.Error) feedback(result, null)
                }
            }
            SelectionAction("Move", Icons.AutoMirrored.Outlined.DriveFileMove) { destination = Destination.MOVE }
            SelectionAction("Copy", Icons.Outlined.ContentCopy) { destination = Destination.COPY }
            SelectionAction("Merge", Icons.Outlined.Merge, enabled = documents.size >= 2) {
                order = documents
                folderId = if (documents.all { it.folderId == documents.first().folderId })
                    documents.first().folderId else currentFolderId
                title = "Merged " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
                trash = false
            }
        }
    }

    destination?.let { operation ->
        MoveToFolderSheet(
            heading = operation.heading,
            creatingDocument = true,
            documentTitle = if (operation == Destination.MERGE) title else "${documents.size} selected",
            currentFolderId = currentFolderId,
            folders = folders,
            onSelectFolder = ::choose,
            onCreateAndMove = { name ->
                scope.launch {
                    val now = System.currentTimeMillis()
                    when (val result = folderRepository.save(
                        Folder(name = name, parentId = currentFolderId, createdAt = now, updatedAt = now)
                    )) {
                        is AppResult.Success -> choose(result.data.id)
                        is AppResult.Error -> {
                            destination = null
                            feedback(result, null)
                        }
                    }
                }
            },
            onDismiss = { destination = null }
        )
    }
    if (order.isNotEmpty() && destination == null && busy == null) {
        if (exporting) {
            val watermark by preferences.watermarkOnShareEnabled.collectAsState(initial = false)
            val text by preferences.watermarkText.collectAsState(initial = "For verification only")
            ExportBottomSheet(
                documentId = order.first().id,
                documentTitle = title.trim(),
                pageCount = order.sumOf { it.pageCount },
                exportService = exporter,
                combinedIds = order.map { it.id },
                defaultWatermarkEnabled = watermark,
                defaultWatermarkText = text,
                onDismiss = { exporting = false }
            )
        } else {
            MergeSheet(
                pageRepository, storage,
                order, title, trash, folders, folders.find { it.id == folderId }?.name ?: "Docs",
                onTitle = { title = it },
                onOrder = { order = it },
                onTrash = { trash = it },
                onFolder = { destination = Destination.MERGE },
                onDismiss = { order = emptyList() },
                onExport = { exporting = true },
                onMerge = {
                    runAction("Merging documents…") {
                        when (val result = management.combinePages(
                            order.map { it.id }, title.trim(), folderId, trashOriginals = trash,
                            onProgress = { n, total -> busy = "Merging page $n of $total" }
                        )) {
                            is AppResult.Success -> {
                                onSelected(emptySet())
                                onOpen(result.data)
                            }
                            is AppResult.Error -> {
                                android.widget.Toast.makeText(context, result.error.message, android.widget.Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            )
        }
    }
    busy?.let {
        AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text(it) },
            text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
            confirmButton = {}
        )
    }
}

@Composable
private fun RowScope.SelectionAction(
    label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit
) {
    val color = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        label == "Delete" -> MaterialTheme.colorScheme.error
        label == "Merge" -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Column(
        Modifier.weight(1f).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(icon, null, tint = color)
        Text(label, style = MaterialTheme.typography.labelMedium, color = color)
    }
}

internal suspend fun shareDocuments(
    context: Context, documents: List<Document>, exporter: DocumentExportService,
    preferences: UserPreferencesRepository
): AppResult<Unit> {
    val watermark = if (preferences.watermarkOnShareEnabled.first())
        preferences.watermarkText.first().ifBlank { "For verification only" } else null
    val options = context.getSharedPreferences("workflow", Context.MODE_PRIVATE)
    val quality = options.getString("quality", "High")
    val level = when (quality) {
        "Small" -> 80
        "Custom" -> options.getInt("compression", 50)
        else -> 45
    }
    val uris = ArrayList<Uri>()
    val directory = File(context.cacheDir, "pdf_exports/${UUID.randomUUID()}")
    for ((index, doc) in documents.withIndex()) {
        val request = ExportRequest(
            doc.id, doc.title, ExportScope.WHOLE_DOCUMENT,
            pdfPreset = if (quality == "High") DocumentPdfExportPreset.NORMAL else DocumentPdfExportPreset.COMPRESSED,
            compressionPercent = level, watermarkText = watermark
        )
        when (val result = exporter.exportCombined(request, listOf(doc.id))) {
            is AppResult.Error -> return result
            is AppResult.Success -> uris.add(withContext(Dispatchers.IO) {
                directory.mkdirs()
                val file = File(directory, if (documents.size == 1) result.data.fileName else "${index + 1}-${result.data.fileName}")
                file.writeBytes(result.data.bytes)
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            })
        }
    }
    val intent = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    intent.type = "application/pdf"
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(intent, "Share PDFs"))
    return AppResult.Success(Unit)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MergeSheet(
    pageRepository: DocumentPageRepository, storage: StorageAdapter,
    documents: List<Document>, title: String, trash: Boolean, folders: List<Folder>, destination: String,
    onTitle: (String) -> Unit, onOrder: (List<Document>) -> Unit,
    onTrash: (Boolean) -> Unit, onFolder: () -> Unit,
    onDismiss: () -> Unit, onExport: () -> Unit, onMerge: () -> Unit
) {
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var sorting by remember { mutableStateOf(false) }
    fun move(from: Int, to: Int) {
        onOrder(documents.toMutableList().apply { add(to, removeAt(from)) })
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).imePadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Merge documents", style = MaterialTheme.typography.headlineSmall)
                    Text("${documents.size} documents • ${documents.sumOf { it.pageCount }} pages",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "Cancel merge") }
            }
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false).fillMaxWidth()
                    .reorderList(listState, documents.map { it.id }, onMove = ::move),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                item {
                    OutlinedTextField(
                        title, onTitle, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Document name") }, shape = RoundedCornerShape(14.dp)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Hold and drag to reorder", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        Box {
                            TextButton(onClick = { sorting = true }) {
                                Icon(Icons.AutoMirrored.Outlined.Sort, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Sort")
                            }
                            DropdownMenu(expanded = sorting, onDismissRequest = { sorting = false }) {
                                DropdownMenuItem(text = { Text("Name A–Z") }, onClick = {
                                    onOrder(documents.sortedBy { it.title.lowercase() })
                                    sorting = false
                                })
                                DropdownMenuItem(text = { Text("Newest first") }, onClick = {
                                    onOrder(documents.sortedByDescending { it.updatedAt })
                                    sorting = false
                                })
                                DropdownMenuItem(text = { Text("Reverse order") }, onClick = {
                                    onOrder(documents.reversed())
                                    sorting = false
                                })
                            }
                        }
                    }
                }
                itemsIndexed(documents, key = { _, doc -> doc.id }) { index, doc ->
                    Surface(
                        modifier = Modifier.animateItem(),
                        shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Outlined.DragIndicator, "Hold and drag to reorder", Modifier.size(18.dp))
                            MergePreview(doc, pageRepository, storage)
                            Column(Modifier.weight(1f)) {
                                Text("${index + 1}. ${doc.title}", maxLines = 2,
                                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                                Text("${doc.pageCount} ${if (doc.pageCount == 1) "page" else "pages"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (documents.any { it.folderId != documents.first().folderId }) {
                                    Text(folders.find { it.id == doc.folderId }?.name ?: "Docs",
                                        maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    IconButton(enabled = index > 0, onClick = { move(index, index - 1) }) {
                                        Icon(Icons.Outlined.KeyboardArrowUp, "Move ${doc.title} up")
                                    }
                                    IconButton(enabled = index < documents.lastIndex, onClick = { move(index, index + 1) }) {
                                        Icon(Icons.Outlined.KeyboardArrowDown, "Move ${doc.title} down")
                                    }
                                    IconButton(enabled = documents.size > 1, onClick = { onOrder(documents - doc) }) {
                                        Icon(Icons.Outlined.Close, "Exclude ${doc.title} from merge", Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth().clickable(onClick = onFolder).padding(vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Folder, null, tint = MaterialTheme.colorScheme.primary)
                        Text("Save in $destination", Modifier.weight(1f).padding(horizontal = 12.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Change", color = MaterialTheme.colorScheme.primary)
                    }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().toggleable(trash, role = Role.Checkbox, onValueChange = onTrash)
                        .padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = trash, onCheckedChange = null)
                        Text("Move originals to Trash after merging", Modifier.padding(start = 12.dp),
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (trash) {
                Text("Merge will move ${documents.size} originals to Trash. Export keeps them.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onExport, enabled = title.isNotBlank(), modifier = Modifier.weight(1f)) {
                    Text("Export PDF")
                }
                Button(onClick = onMerge, enabled = title.isNotBlank() && documents.size >= 2,
                    modifier = Modifier.weight(1f)) { Text("Merge") }
            }
        }
    }
}

@Composable
private fun MergePreview(doc: Document, repository: DocumentPageRepository, storage: StorageAdapter) {
    var expanded by remember(doc.id) { mutableStateOf(false) }
    val pages by produceState<List<DocumentPage>?>(null, doc.id, doc.updatedAt) {
        value = (repository.getByDocument(doc.id) as? AppResult.Success)?.data
            ?.sortedBy { it.pageOrder }.orEmpty()
    }
    val first = pages?.firstOrNull()
    val thumbnail by produceState<Bitmap?>(null, first, doc.updatedAt) {
        value = first?.let { loadPageThumbnail(it, storage) }
    }
    Surface(
        onClick = { expanded = true },
        enabled = first != null,
        modifier = Modifier.width(80.dp).height(108.dp),
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp
    ) {
        Box(contentAlignment = Alignment.Center) {
            val bitmap = thumbnail
            when {
                bitmap != null -> Image(
                    bitmap.asImageBitmap(), "Preview ${doc.title}", Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
                pages == null -> CircularProgressIndicator(Modifier.size(20.dp))
                else -> Icon(Icons.Outlined.Description, "Preview ${doc.title}")
            }
        }
    }
    val loaded = pages.orEmpty()
    if (expanded && loaded.isNotEmpty()) {
        FullScreenPageViewer(
            documentTitle = doc.title,
            pages = loaded,
            storageAdapter = storage,
            readOnly = true,
            onDismiss = { expanded = false }
        )
    }
}

internal suspend fun loadPageThumbnail(page: DocumentPage, storage: StorageAdapter): Bitmap? =
    withContext(Dispatchers.IO) {
        val refs = listOfNotNull(
            DocumentStorageLayout.pageThumbnailRef(page.documentId, page.id),
            page.processedImagePath,
            page.originalImagePath
        )
        for (ref in refs) {
            val bytes = (storage.read(ref) as? AppResult.Success)?.data ?: continue
            // Older imports may have no thumbnail. Bound decoded memory for full camera images.
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            options.inJustDecodeBounds = false
            options.inSampleSize = 1
            while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 640) {
                options.inSampleSize *= 2
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.let { return@withContext it }
        }
        null
    }
