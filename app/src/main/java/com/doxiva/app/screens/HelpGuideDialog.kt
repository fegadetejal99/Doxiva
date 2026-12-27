package com.doxiva.app.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private data class HelpSectionItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val bullets: List<String>
)

private val doxivaHelpSections = listOf(
    HelpSectionItem(
        id = "capture",
        title = "Scan & Import",
        subtitle = "Camera, Gallery, PDF & Share Sheet",
        icon = Icons.Outlined.DocumentScanner,
        bullets = listOf(
            "Tap Scan to capture single or multi-page documents with CameraX.",
            "Use + in Docs to import images or PDFs, scan, or create a folder.",
            "Share images or PDFs from any other app straight into Doxiva via the Android Share Sheet.",
            "Tap Review after capture. Hold and drag thumbnails to reorder. Enable Review every crop in Settings → Scanning for guided editing.",
            "Inside any folder, tapping Scan automatically saves the new document into that folder."
        )
    ),
    HelpSectionItem(
        id = "id_card",
        title = "ID Card Dual-Side Scan",
        subtitle = "Guide-box crop, layouts & tap-to-rotate",
        icon = Icons.Outlined.Badge,
        bullets = listOf(
            "Toggle ID Card mode on the camera screen to capture Front, then Back.",
            "Initial crop locks onto the white guide box (with a safety margin) and snaps strictly inside it so clutter doesn't pull corners out.",
            "After scanning both sides, choose Top / Bottom (portrait A4), Side by Side (landscape A4), or 2 Pages.",
            "Tap any card directly in the preview to rotate it 90° clockwise, and tap Swap to flip Front ↔ Back while keeping rotations."
        )
    ),
    HelpSectionItem(
        id = "filters",
        title = "Crop, Rotate & Filters",
        subtitle = "8 flatbed modes, 11 sliders & Restore",
        icon = Icons.Outlined.AutoAwesome,
        bullets = listOf(
            "Adjust Corners offers 4 corner handles, 4 edge bars, a 2.8× magnifier loupe, and non-inversion guards.",
            "Original: unmodified cropped image.",
            "Auto: removes shadows while retaining original card colors (ideal for PAN, Aadhaar, and Driving Licences).",
            "Magic: vivid color flatbed scan with stronger shadow leveling.",
            "Restore: selectively darkens and sharpens faint/faded lines without over-sharpening bold text.",
            "Gray & B&W: crisp office grayscale and shadow-flattened monochrome copier output.",
            "Clean: plain-white flatbed scan for paper bills, invoices, and receipts.",
            "Photo: natural tones for glossy photos. Plus 11 fine-tune sliders and Before/After toggle.",
            "Re-crop, rotate, or re-enhance any saved page anytime — originals stay untouched."
        )
    ),
    HelpSectionItem(
        id = "organize",
        title = "Folders, Search & Reminders",
        subtitle = "Nested hierarchy, Trash & alerts",
        icon = Icons.Outlined.FolderOpen,
        bullets = listOf(
            "Use the controls next to Favorites to sort, filter by date or type, and switch views.",
            "Hold a document to select it. Use the action bar to delete, share, move, copy or merge. Tap the selection count to review.",
            "In Merge, hold and drag documents to reorder. Export PDF previews the combined result without moving originals.",
            "Scroll vertically to read. Choose Horizontal paging from the menu for side-to-side swiping. Choose Pages to rearrange or select pages for rotation, extraction and deletion.",
            "Create nested folders, move documents between folders, or remove them back to the main list.",
            "Move to Folder lets you create a brand-new folder and move in one tap.",
            "Search live across folders, titles, categories, tags, issuer, recipient, and reference numbers.",
            "Deleted items go to Trash where you can restore them or Empty Trash.",
            "Set expiry/renewal reminders on any document from its menu."
        )
    ),
    HelpSectionItem(
        id = "export",
        title = "Export, Compress & Watermark",
        subtitle = "PDF/JPG/PNG, size slider & privacy stamp",
        icon = Icons.Outlined.Share,
        bullets = listOf(
            "Export the Whole Document as PDF or the Current Page as JPG, PNG, or PDF.",
            "Choose High, Balanced, Small or Custom. Choose pages with a range like 1, 3-5. Preview to check size and watermark.",
            "Watermark on Share stamps a light diagonal privacy watermark (default text in Settings, toggle per share).",
            "Save directly to your device or share to any app."
        )
    ),
    HelpSectionItem(
        id = "pdf_studio",
        title = "PDF Studio",
        subtitle = "Sign, notes, split, merge & lock",
        icon = Icons.Outlined.PictureAsPdf,
        bullets = listOf(
            "Open any saved document → PDF to preview pages, sign, add note stamps, split, or lock.",
            "Use Save for a PDF on your device. More tools → Save a copy to Docs creates image pages for further editing.",
            "Draw and save reusable transparent signatures; drag, pinch to resize, and rotate with your fingers.",
            "Includes Undo, page rotate/delete, merge PDFs, PDF-to-JPG export, and password protection."
        )
    ),
    HelpSectionItem(
        id = "backup",
        title = "Storage, Backup & Drive",
        subtitle = "Private storage, ZIP, folder sync and Drive",
        icon = Icons.Outlined.CloudUpload,
        bullets = listOf(
            "By default, files are stored privately inside Doxiva's app storage (uninstalling deletes them unless backed up).",
            "Export a ZIP for recovery. Review duplicates, conflicts and missing files before restoring.",
            "Choose a private folder to sync readable PDFs. Review outside changes before importing. Use Manage to change folders or disconnect.",
            "In Backup & Restore, manage Google Drive sync separately from your ZIP backups. Logs are in Advanced sync options."
        )
    ),
    HelpSectionItem(
        id = "security",
        title = "Security & Privacy",
        subtitle = "PIN lock, Biometrics & local-first",
        icon = Icons.Outlined.Lock,
        bullets = listOf(
            "Enable App PIN Lock (4–8 digits) with optional Biometric Unlock and auto-lock timeout.",
            "Forgot PIN requires device authentication. Without it, you need your existing PIN.",
            "No ads and no mandatory accounts — camera is used only for scanning, and internet only when you enable Drive sync."
        )
    )
)

@Composable
internal fun HelpGuideDialog(onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val expandedMap = remember {
        mutableStateMapOf<String, Boolean>().apply {
            doxivaHelpSections.firstOrNull()?.let { this[it.id] = true }
        }
    }

    val filtered = remember(query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            doxivaHelpSections
        } else {
            doxivaHelpSections.filter { section ->
                section.title.lowercase().contains(q) ||
                    section.subtitle.lowercase().contains(q) ||
                    section.bullets.any { it.lowercase().contains(q) }
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 24.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.background,
            tonalElevation = 2.dp
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Help & Feature Guide",
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Text(
                            text = "Tap any topic to expand details",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close guide")
                    }
                }

                // Search bar
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search features (e.g. watermark, ID card)…") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Outlined.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                )

                if (filtered.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No matching help topics for \"$query\"",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        itemsIndexed(filtered, key = { _, item -> item.id }) { _, section ->
                            val isExpanded = query.isNotBlank() || (expandedMap[section.id] == true)
                            HelpTopicCard(
                                section = section,
                                expanded = isExpanded,
                                onToggle = {
                                    expandedMap[section.id] = !(expandedMap[section.id] ?: false)
                                }
                            )
                        }
                        item { Spacer(modifier = Modifier.height(8.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun HelpTopicCard(
    section: HelpSectionItem,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onToggle),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (expanded) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            }
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = section.icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = section.title,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = section.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp, start = 4.dp, end = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    section.bullets.forEach { bullet ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 6.dp)
                                    .size(6.dp)
                                    .background(MaterialTheme.colorScheme.primary, CircleShape)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = bullet,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}
