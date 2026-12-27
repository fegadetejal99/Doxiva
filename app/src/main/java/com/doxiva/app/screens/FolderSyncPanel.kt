package com.doxiva.app.screens

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.doxiva.app.DoxivaApplication
import com.doxiva.app.FolderWorker
import com.doxiva.core.database.FolderLink
import com.doxiva.core.database.FolderReview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

@Composable
internal fun FolderSyncPanel(legacy: String?) {
    val context = LocalContext.current
    val container = (context.applicationContext as DoxivaApplication).container
    val service = container.folderSync
    val dao = container.database.folderSyncDao()
    val connection by remember { dao.observe() }.collectAsStateWithLifecycle(null)
    val tree = connection?.tree.orEmpty()
    val queue by remember(tree) { dao.reviews(tree) }.collectAsStateWithLifecycle(emptyList())
    val pending = queue.filterNot { it.ignored }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var dialog by remember { mutableStateOf("") }
    var showIgnored by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<List<FolderReview>>(emptyList()) }
    var cleanup by remember { mutableStateOf<List<FolderLink>>(emptyList()) }
    var cleanupTree by remember { mutableStateOf("") }
    var candidate by remember { mutableStateOf<Uri?>(null) }
    fun runAction(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = ""
        dialog = ""
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "Could not finish. Check folder access, available space and file validity. Sync again to refresh."
            } finally {
                busy = false
            }
        }
    }
    fun previewCleanup(target: String) = runAction {
        cleanupTree = target
        cleanup = service.cleanupPreview(target)
        dialog = "Remove managed copies?"
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            candidate = uri
            dialog = "Connect folder?"
        }
    }
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        FolderWorker.enqueue(context)
    }
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Folder sync", style = MaterialTheme.typography.titleMedium)
        val active = connection
        if (active == null) {
            Text("Keep individual PDFs in a folder. Review incoming files before importing.",
                style = MaterialTheme.typography.bodySmall)
            if (legacy != null) Text("Your previous ZIP folder is available in the picker. Existing archives stay unchanged.")
            OutlinedButton(enabled = !busy, onClick = { picker.launch(legacy?.let(Uri::parse)) }) { Text("Choose folder") }
        } else {
            Text("${active.status} · ${DocumentsContract.getTreeDocumentId(Uri.parse(tree)).substringAfterLast(':')}")
            if (active.lastSuccess > 0) Text("Last synced ${DateFormat.getDateTimeInstance().format(Date(active.lastSuccess))}",
                style = MaterialTheme.typography.bodySmall)
            if (active.status == "Syncing") LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(active.message, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy && active.status != "Syncing" && active.status != "Paused", onClick = { FolderWorker.enqueue(context, true) }) { Text("Sync now") }
                OutlinedButton(enabled = !busy, onClick = { dialog = "Manage folder" }) { Text("Manage") }
            }
            if (pending.isNotEmpty()) Button(enabled = !busy, onClick = { showIgnored = false; dialog = "Review files" }) {
                Text("Review files (${pending.size})")
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
    }

    if (dialog == "Review files") {
        AlertDialog(onDismissRequest = { dialog = "" }, title = { Text("Review files") }, text = {
            LazyColumn(Modifier.heightIn(max = 440.dp)) {
                items(if (showIgnored) queue.filter { it.ignored } else pending, key = { it.uri }) { item ->
                    Text(item.path)
                    Text("${item.kind} · ${item.size / 1024} KB", style = MaterialTheme.typography.bodySmall)
                    Row {
                        TextButton(onClick = { selected = listOf(item); dialog = "Review" }) { Text("Review") }
                        if (!showIgnored && item.kind != "Missing") TextButton(onClick = {
                            runAction { service.resolve(item, "Ignore"); FolderWorker.enqueue(context); dialog = "Review files" }
                        }) { Text("Ignore") }
                    }
                    HorizontalDivider()
                }
            }
        }, confirmButton = {
            val fresh = pending.filter { it.kind == "New" }
            if (!showIgnored && fresh.size > 1) TextButton(onClick = { selected = fresh; dialog = "Review" }) {
                Text("Review ${fresh.size} new files")
            }
        }, dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Done") } })
    } else if (dialog == "Review") {
        val first = selected.first()
        if (first.kind == "Missing") {
            AlertDialog(onDismissRequest = { dialog = "" }, title = { Text("External copy missing") }, text = {
                Column {
                    Text(first.path)
                    Text("Your Doxiva document is still available.")
                    for ((action, label) in listOf("Restore" to "Restore external copy", "Local only" to "Keep in Doxiva only",
                        "Trash" to "Move Doxiva document to trash…")) {
                        TextButton(onClick = {
                            if (action == "Trash") dialog = "Move to trash?"
                            else runAction { service.resolve(first, action); FolderWorker.enqueue(context) }
                        }) { Text(label) }
                    }
                }
            }, confirmButton = { TextButton(onClick = { dialog = "" }) { Text("Cancel") } })
        } else {
            ReviewImport(selected, onCancel = { dialog = "Review files" }) { folder, category, date, replace ->
                runAction {
                    for (item in selected) service.approve(item, folder, category, date, replace)
                    FolderWorker.enqueue(context)
                }
            }
        }
    } else if (dialog.isNotEmpty()) {
        AlertDialog(onDismissRequest = { dialog = "" }, title = { Text(dialog) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when (dialog) {
                    "Connect folder?" -> Text("Doxiva will copy documents as readable PDFs and check for changes periodically. Anyone with access to this folder can read them. Choose a private folder. Existing ZIPs and the old folder will be kept.")
                    "Manage folder" -> {
                        if (queue.any { it.ignored }) TextButton(onClick = {
                            showIgnored = true
                            dialog = "Review files"
                        }) { Text("Review ignored files") }
                        TextButton(onClick = { dialog = ""; picker.launch(Uri.parse(tree)) }) { Text("Change or reconnect folder") }
                        if (connection?.previous?.isNotEmpty() == true) {
                            TextButton(onClick = { previewCleanup(connection!!.previous) }) { Text("Review old folder cleanup") }
                        }
                        TextButton(onClick = { dialog = "Disconnect backup folder?" }) { Text("Disconnect folder") }
                    }
                    "Disconnect backup folder?" -> {
                        Text("Sync will stop. Your documents will remain in Doxiva.")
                        TextButton(onClick = { runAction { service.disconnect(tree) } }) { Text("Keep files in both locations") }
                        TextButton(onClick = { previewCleanup(tree) }) { Text("Review managed copies for removal") }
                    }
                    "Remove managed copies?" -> {
                        Text("Only these verified Doxiva copies will be removed. Original and pending files stay in place.")
                        cleanup.forEach { Text(it.path) }
                        if (cleanup.isEmpty()) Text("No eligible copies found.")
                    }
                    "Move to trash?" -> Text("Move the Doxiva document for ${selected.first().path} to trash?")
                }
            }
        }, confirmButton = {
            when (dialog) {
                "Connect folder?" -> TextButton(onClick = {
                    val uri = checkNotNull(candidate)
                    runAction {
                        context.contentResolver.takePersistableUriPermission(uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        service.connect(uri.toString())
                        container.userPreferencesRepository.setBackupFolderUri(null)
                        if (android.os.Build.VERSION.SDK_INT >= 33) notify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        else FolderWorker.enqueue(context)
                    }
                }) { Text("Connect and sync") }
                "Move to trash?" -> TextButton(onClick = { runAction { service.resolve(selected.first(), "Trash") } }) { Text("Move to trash") }
                "Remove managed copies?" -> TextButton(enabled = cleanup.isNotEmpty(), onClick = {
                    runAction { service.cleanup(cleanupTree, cleanup) }
                }) { Text("Remove ${cleanup.size} copies") }
            }
        }, dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Cancel") } })
    }
}

@Composable
private fun ReviewImport(
    items: List<FolderReview>, onCancel: () -> Unit,
    approve: (String?, String?, Long?, Boolean) -> Unit
) {
    val container = (LocalContext.current.applicationContext as DoxivaApplication).container
    val folders by remember { container.folderRepository.observeAll() }.collectAsStateWithLifecycle(emptyList())
    var destination by remember { mutableStateOf<String?>(null) }
    var category by remember { mutableStateOf("") }
    var date by remember { mutableStateOf("") }
    val parsed = runCatching { LocalDate.parse(date).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
    val item = items.first()
    val single = items.size == 1
    var confirmed by remember { mutableStateOf(false) }
    val bitmap by produceState<android.graphics.Bitmap?>(null, item) {
        if (single) value = runCatching { container.folderSync.preview(item) }.getOrNull()
    }
    val ready = confirmed && destination != null && (parsed != null || date.isBlank()) && (!single || bitmap != null)
    AlertDialog(onDismissRequest = onCancel, title = { Text(if (single) item.kind else "Import ${items.size} files") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (single) {
                    bitmap?.let { Image(it.asImageBitmap(), "Preview", Modifier.fillMaxWidth().height(180.dp)) }
                        ?: Text("Checking preview… If unavailable, check the file and sync again.")
                }
                items.forEach { Text(it.path, style = MaterialTheme.typography.bodySmall) }
                Text("Choose destination")
                val byId = folders.associateBy { it.id }
                for (id in listOf("") + byId.keys) {
                    val path = generateSequence(byId[id]) { byId[it.parentId] }.take(60).map { it.name }.toList().asReversed()
                    TextButton(onClick = { destination = id; confirmed = false }) {
                        Text((if (destination == id) "✓ " else "") + path.joinToString(" / ").ifBlank { "Documents" })
                    }
                }
                OutlinedTextField(category, { category = it }, label = { Text("Category (optional)") })
                OutlinedTextField(date, { date = it }, label = { Text("Date YYYY-MM-DD") }, isError = date.isNotEmpty() && parsed == null)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(confirmed, { confirmed = it })
                    Text("I verified the destination and patient, if applicable.")
                }
                if (single && item.kind in listOf("Modified", "Moved")) {
                    TextButton(enabled = ready, onClick = {
                        approve(destination?.ifBlank { null }, category.ifBlank { null }, parsed, true)
                    }) { Text(if (item.kind == "Moved") "Move existing record" else "Update and keep previous copy") }
                }
            }
        }, confirmButton = {
            Button(enabled = ready, onClick = { approve(destination?.ifBlank { null }, category.ifBlank { null }, parsed, false) }) {
                Text(if (item.documentId.isEmpty()) "Import" else "Keep both")
            }
        }, dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } })
}
