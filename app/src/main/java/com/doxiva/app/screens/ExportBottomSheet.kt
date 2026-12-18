package com.doxiva.app.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.pdf.DocumentExportService
import com.doxiva.core.model.DocumentPdfExportPreset
import com.doxiva.core.model.ExportRequest
import com.doxiva.core.model.ExportScope
import com.doxiva.core.model.SinglePageExportFormat
import com.doxiva.core.ui.theme.DoxivaSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExportBottomSheet(
    documentId: String,
    documentTitle: String,
    pageCount: Int,
    initialPageIndex: Int = 0,
    exportService: DocumentExportService,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var exportScope by remember { mutableStateOf(ExportScope.WHOLE_DOCUMENT) }
    var selectedPageIndex by remember {
        mutableIntStateOf(initialPageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0)))
    }
    var singlePageFormat by remember { mutableStateOf(SinglePageExportFormat.JPG) }
    var pdfPreset by remember { mutableStateOf(DocumentPdfExportPreset.NORMAL) }
    var isExporting by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var pendingSaveBytes by remember { mutableStateOf<ByteArray?>(null) }

    val request = remember(documentId, documentTitle, exportScope, selectedPageIndex, singlePageFormat, pdfPreset) {
        ExportRequest(
            documentId = documentId,
            documentTitle = documentTitle,
            scope = exportScope,
            pageIndex = selectedPageIndex,
            singlePageFormat = singlePageFormat,
            pdfPreset = pdfPreset
        )
    }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(request.mimeType)
    ) { uri ->
        val bytes = pendingSaveBytes
        pendingSaveBytes = null
        if (uri != null && bytes != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("Output unavailable")
                    }.isSuccess
                }
                isError = !ok
                statusMessage = if (ok) "Saved ${request.fileName}" else "Failed to save file"
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DoxivaSpacing.md)
                .padding(bottom = DoxivaSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.sm)
        ) {
            Text(text = "Export", style = MaterialTheme.typography.titleLarge)

            Text(text = "Scope", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportScope.entries.forEach { option ->
                    FilterChip(
                        selected = exportScope == option,
                        onClick = { exportScope = option },
                        label = { Text(option.label) }
                    )
                }
            }

            if (exportScope == ExportScope.SINGLE_PAGE) {
                if (pageCount > 1) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        TextButton(
                            enabled = selectedPageIndex > 0,
                            onClick = { selectedPageIndex-- }
                        ) { Text("Prev") }
                        Text("Page ${selectedPageIndex + 1} of $pageCount", style = MaterialTheme.typography.bodyMedium)
                        TextButton(
                            enabled = selectedPageIndex < pageCount - 1,
                            onClick = { selectedPageIndex++ }
                        ) { Text("Next") }
                    }
                }
                Text(text = "Format", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SinglePageExportFormat.entries.forEach { fmt ->
                        FilterChip(
                            selected = singlePageFormat == fmt,
                            onClick = { singlePageFormat = fmt },
                            label = { Text(fmt.label) }
                        )
                    }
                }
            } else {
                Text(text = "Quality", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DocumentPdfExportPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = pdfPreset == preset,
                            onClick = { pdfPreset = preset },
                            label = { Text(preset.label) }
                        )
                    }
                }
            }

            HorizontalDivider()
            Text(
                text = request.fileName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (isExporting) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Preparing export...", style = MaterialTheme.typography.bodySmall)
                }
            }

            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.sm)
            ) {
                OutlinedButton(
                    enabled = !isExporting && pageCount > 0,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        scope.launch {
                            isExporting = true
                            statusMessage = null
                            when (val res = exportService.export(request)) {
                                is AppResult.Success -> {
                                    pendingSaveBytes = res.data.bytes
                                    createDocumentLauncher.launch(res.data.fileName)
                                }
                                is AppResult.Error -> {
                                    isError = true
                                    statusMessage = res.error.message
                                }
                            }
                            isExporting = false
                        }
                    }
                ) {
                    Text("Save to Device")
                }

                Button(
                    enabled = !isExporting && pageCount > 0,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        scope.launch {
                            isExporting = true
                            statusMessage = null
                            when (val res = exportService.export(request)) {
                                is AppResult.Success -> {
                                    val shareResult = runCatching {
                                        val intent = withContext(Dispatchers.IO) {
                                            val exportDir = File(context.cacheDir, "pdf_exports").apply { mkdirs() }
                                            val file = File(exportDir, res.data.fileName)
                                            file.writeBytes(res.data.bytes)
                                            val uri = FileProvider.getUriForFile(
                                                context,
                                                "${context.packageName}.fileprovider",
                                                file
                                            )
                                            Intent(Intent.ACTION_SEND).apply {
                                                type = res.data.mimeType
                                                putExtra(Intent.EXTRA_STREAM, uri)
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                        }
                                        withContext(Dispatchers.Main) {
                                            context.startActivity(Intent.createChooser(intent, "Share document"))
                                        }
                                    }
                                    if (shareResult.isSuccess) {
                                        isError = false
                                        statusMessage = "Shared ${res.data.fileName}"
                                    } else {
                                        isError = true
                                        statusMessage = "Unable to share file"
                                    }
                                }
                                is AppResult.Error -> {
                                    isError = true
                                    statusMessage = res.error.message
                                }
                            }
                            isExporting = false
                        }
                    }
                ) {
                    Text("Share")
                }
            }
            Spacer(modifier = Modifier.height(DoxivaSpacing.xs))
        }
    }
}
