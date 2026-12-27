package com.doxiva.app.screens

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import com.doxiva.core.data.pdf.parsePageRange
import com.doxiva.core.data.pdf.ExportPayload
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportBottomSheet(
    documentId: String,
    documentTitle: String,
    pageCount: Int,
    initialPageIndex: Int = 0,
    exportService: DocumentExportService,
    defaultWatermarkEnabled: Boolean = false,
    defaultWatermarkText: String = "For verification only",
    combinedIds: List<String>? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var exportScope by remember { mutableStateOf(ExportScope.WHOLE_DOCUMENT) }
    var selectedPageIndex by remember {
        mutableIntStateOf(initialPageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0)))
    }
    var singlePageFormat by remember { mutableStateOf(SinglePageExportFormat.JPG) }
    val prefs = remember { context.getSharedPreferences("workflow", android.content.Context.MODE_PRIVATE) }
    var quality by remember { mutableStateOf(prefs.getString("quality", "High") ?: "High") }
    val pdfPreset = if (quality == "High") DocumentPdfExportPreset.NORMAL else DocumentPdfExportPreset.COMPRESSED
    var custom by remember { mutableIntStateOf(prefs.getInt("compression", 50)) }
    val compressionPercent = when (quality) { "Small" -> 80; "Balanced" -> 45; else -> custom }
    var range by remember { mutableStateOf("") }
    var showRange by remember { mutableStateOf(false) }
    val activeRange = if (showRange && exportScope == ExportScope.WHOLE_DOCUMENT) range else ""
    val indexes = remember(activeRange, pageCount) { parsePageRange(activeRange, pageCount) }
    var preview by remember { mutableStateOf<ExportPayload?>(null) }
    var watermarkEnabled by remember(defaultWatermarkEnabled) { mutableStateOf(defaultWatermarkEnabled) }
    var isExporting by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var pendingSaveBytes by remember { mutableStateOf<ByteArray?>(null) }

    val request = remember(
        documentId, documentTitle, exportScope, selectedPageIndex,
        singlePageFormat, pdfPreset, compressionPercent, watermarkEnabled, defaultWatermarkText
    ) {
        ExportRequest(
            documentId = documentId,
            documentTitle = documentTitle,
            scope = exportScope,
            pageIndex = selectedPageIndex,
            singlePageFormat = singlePageFormat,
            pdfPreset = pdfPreset,
            compressionPercent = compressionPercent,
            watermarkText = if (watermarkEnabled) defaultWatermarkText.ifBlank { "For verification only" } else null
        )
    }

    suspend fun renderExport(): AppResult<ExportPayload> {
        prefs.edit().putString("quality", quality).putInt("compression", custom).apply()
        return if (exportScope == ExportScope.WHOLE_DOCUMENT) {
            exportService.exportCombined(request, combinedIds ?: listOf(documentId), activeRange)
        } else exportService.export(request)
    }

    preview?.let { payload ->
        var page by remember(payload) { mutableIntStateOf(0) }
        val count = if (exportScope == ExportScope.WHOLE_DOCUMENT) indexes?.size ?: 1 else 1
        val image by produceState<android.graphics.Bitmap?>(null, page, payload) {
            value = null
            value = if (payload.mimeType == "application/pdf") renderPdfPagePreview(context, payload.bytes, page)
                else withContext(Dispatchers.Default) {
                    android.graphics.BitmapFactory.decodeByteArray(payload.bytes, 0, payload.bytes.size,
                        android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 })
                }
        }
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text("Preview • " + android.text.format.Formatter.formatFileSize(context, payload.bytes.size.toLong())) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().weight(1f, fill = false).verticalPageDrag(page, count) { page = it }, contentAlignment = Alignment.Center) {
                        image?.let { Image(it.asImageBitmap(), "Export preview page ${page + 1}", Modifier.fillMaxWidth()) }
                            ?: CircularProgressIndicator()
                    }
                    if (count > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(enabled = page > 0, onClick = { page-- }) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Previous") }
                        Text("${page + 1} / $count")
                        IconButton(enabled = page + 1 < count, onClick = { page++ }) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Next") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { preview = null }) { Text("Done") } }
        )
    }

    val isPdfOutput = exportScope == ExportScope.WHOLE_DOCUMENT ||
        singlePageFormat == SinglePageExportFormat.PDF
    val badgeLabel = when {
        exportScope == ExportScope.WHOLE_DOCUMENT -> "PDF"
        else -> singlePageFormat.label.uppercase()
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
                        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                            ?: error("Output unavailable")
                    }.isSuccess
                }
                isError = !ok
                statusMessage = if (ok) "Saved to device" else "Failed to save file"
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DoxivaSpacing.md)
                .padding(bottom = DoxivaSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header with file icon badge + output filename preview
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isPdfOutput) Icons.Outlined.PictureAsPdf else Icons.Outlined.Image,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Export $badgeLabel",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = request.fileName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = if (exportScope == ExportScope.WHOLE_DOCUMENT) {
                                "${pageCount}p"
                            } else {
                                "p${selectedPageIndex + 1}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                if (combinedIds != null) {
                    Text("${combinedIds.size} documents • $pageCount pages • Originals unchanged",
                        style = MaterialTheme.typography.bodyMedium)
                } else {
                    // Segmented Scope Selector
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            ExportScope.entries.forEach { option ->
                                val selected = exportScope == option
                                Surface(
                                    shape = RoundedCornerShape(9.dp),
                                    color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                                    tonalElevation = if (selected) 2.dp else 0.dp,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(9.dp))
                                        .clickable { exportScope = option }
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 10.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = option.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onSurface
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Scope-specific options
                if (exportScope == ExportScope.WHOLE_DOCUMENT) {
                    if (pageCount > 1) {
                        TextButton(onClick = { showRange = !showRange }) {
                            Text(if (showRange) "Use all pages" else "All $pageCount pages • Choose pages")
                        }
                        if (showRange) OutlinedTextField(range, { range = it.take(160) },
                            label = { Text("Pages, e.g. 1, 3-5") }, isError = indexes == null,
                            singleLine = true, modifier = Modifier.fillMaxWidth(),
                            supportingText = { Text(if (indexes == null) "Choose pages from 1 to $pageCount" else "${indexes.size} selected") })
                    }
                    Text("PDF quality", style = MaterialTheme.typography.titleSmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("High", "Balanced", "Small", "Custom").forEach { name ->
                            Surface(
                                onClick = { quality = name }, modifier = Modifier.weight(if (name == "Balanced") 1.3f else 1f),
                                shape = RoundedCornerShape(12.dp),
                                color = if (quality == name) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                                    Text(name, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                    if (quality == "Custom") {
                        val strengthLabel = when {
                            compressionPercent < 35 -> "Light"
                            compressionPercent < 70 -> "Medium"
                            else -> "Strong"
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Compression level",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "$strengthLabel ($compressionPercent%)",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Slider(
                                    value = compressionPercent.toFloat(),
                                    onValueChange = { custom = it.toInt() },
                                    valueRange = 10f..90f,
                                    steps = 7
                                )
                                val guidance = when {
                                    compressionPercent < 35 -> "Minimal quality loss — best for printing and sharp text."
                                    compressionPercent < 65 -> "Recommended balance — clear text with a much smaller file."
                                    else -> "Smallest file — may soften fine text or signatures."
                                }
                                Text(
                                    text = guidance,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    if (pageCount > 1) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                            ) {
                                IconButton(
                                    enabled = selectedPageIndex > 0,
                                    onClick = { selectedPageIndex-- }
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                                        contentDescription = "Previous page"
                                    )
                                }
                                Text(
                                    text = "Page ${selectedPageIndex + 1} of $pageCount",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                IconButton(
                                    enabled = selectedPageIndex < pageCount - 1,
                                    onClick = { selectedPageIndex++ }
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                        contentDescription = "Next page"
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SinglePageExportFormat.entries.forEach { fmt ->
                            val selected = singlePageFormat == fmt
                            val subtitle = when (fmt) {
                                SinglePageExportFormat.JPG -> "Photo"
                                SinglePageExportFormat.PNG -> "Lossless"
                                SinglePageExportFormat.PDF -> "1-page"
                            }
                            ExportOptionCard(
                                title = fmt.label,
                                subtitle = subtitle,
                                selected = selected,
                                onClick = { singlePageFormat = fmt },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // Quick Watermark toggle (initialized from Settings -> Privacy & Sharing)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { watermarkEnabled = !watermarkEnabled }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Watermark", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                text = if (watermarkEnabled) "\"$defaultWatermarkText\"" else "Off — original unwatermarked file",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = watermarkEnabled,
                            onCheckedChange = { watermarkEnabled = it }
                        )
                    }
                }
            }
            TextButton(enabled = !isExporting && indexes != null, onClick = {
                scope.launch {
                    isExporting = true
                    statusMessage = null
                    try {
                        when (val result = renderExport()) {
                            is AppResult.Success -> preview = result.data
                            is AppResult.Error -> { isError = true; statusMessage = result.error.message }
                        }
                    } finally { isExporting = false }
                }
            }) { Text("Preview & check file size") }

            // Inline progress / status banner
            if (isExporting) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("Preparing file…", style = MaterialTheme.typography.bodySmall)
                    }
                }
            } else {
                statusMessage?.let { msg ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isError) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (isError) Icons.Outlined.ErrorOutline else Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = if (isError) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isError) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                }
                            )
                        }
                    }
                }
            }

            // Primary action buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    enabled = !isExporting && indexes != null,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    onClick = {
                        scope.launch {
                            isExporting = true
                            statusMessage = null
                            when (val res = renderExport()) {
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
                    Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Save", maxLines = 1, softWrap = false)
                }

                Button(
                    enabled = !isExporting && indexes != null,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    onClick = {
                        scope.launch {
                            isExporting = true
                            statusMessage = null
                            when (val res = renderExport()) {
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
                                    if (shareResult.isFailure) {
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
                    Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Share", maxLines = 1, softWrap = false)
                }
            }

            Spacer(modifier = Modifier.height(2.dp))
        }
    }
}

@Composable
private fun ExportOptionCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                softWrap = false
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
