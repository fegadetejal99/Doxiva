package com.doxiva.app.screens

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.doxiva.app.BuildConfig
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.drive.DriveConnectOutcome
import com.doxiva.core.data.drive.GoogleAuthManager
import com.doxiva.core.data.drive.GoogleDriveConnectionState
import com.doxiva.core.data.repository.UserPreferencesRepository
import com.doxiva.core.data.security.PinLockManager
import com.doxiva.core.data.service.SyncService
import com.doxiva.core.data.sync.BackupRestoreService
import com.doxiva.core.data.sync.DoxivaSyncScheduler
import com.doxiva.core.database.dao.SyncStatusDao
import com.doxiva.core.model.AutoLockTimeout
import com.doxiva.core.model.ConflictResolutionChoice
import com.doxiva.core.model.SyncConflict
import com.doxiva.core.model.SyncStatus
import com.doxiva.core.model.ThemeMode
import com.doxiva.core.storage.StorageAdapter
import com.doxiva.core.storage.StorageUsage
import com.doxiva.core.ui.theme.DoxivaSpacing
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(
    preferencesRepository: UserPreferencesRepository,
    googleAuthManager: GoogleAuthManager,
    syncService: SyncService,
    backupRestoreService: BackupRestoreService,
    pinLockManager: PinLockManager,
    localStorage: StorageAdapter,
    remoteStorage: StorageAdapter,
    syncStatusDao: SyncStatusDao,
    onBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val themeMode by preferencesRepository.themeMode
        .collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
    val autoSyncEnabled by preferencesRepository.autoSyncEnabled
        .collectAsStateWithLifecycle(initialValue = false)
    val watermarkOnShareEnabled by preferencesRepository.watermarkOnShareEnabled
        .collectAsStateWithLifecycle(initialValue = false)
    val watermarkText by preferencesRepository.watermarkText
        .collectAsStateWithLifecycle(initialValue = "For verification only")
    val backupFolderUri by preferencesRepository.backupFolderUri
        .collectAsStateWithLifecycle(initialValue = null)
    var watermarkDraft by remember(watermarkText) { mutableStateOf(watermarkText) }
    var isBackingUpToFolder by remember { mutableStateOf(false) }
    val securityState by pinLockManager.securityState.collectAsStateWithLifecycle()
    val driveState by googleAuthManager.connectionState.collectAsStateWithLifecycle()
    val syncLogs by syncService.observeLogs(20).collectAsStateWithLifecycle(initialValue = emptyList())
    val syncRecords by syncStatusDao.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())

    var localUsage by remember { mutableStateOf<StorageUsage?>(null) }
    var driveUsage by remember { mutableStateOf<StorageUsage?>(null) }
    LaunchedEffect(driveState) {
        val res = localStorage.getUsage()
        if (res is AppResult.Success) localUsage = res.data
        if (driveState is GoogleDriveConnectionState.Connected) {
            val dRes = remoteStorage.getUsage()
            if (dRes is AppResult.Success) driveUsage = dRes.data
        } else {
            driveUsage = null
        }
    }

    val pendingCount = syncRecords.count {
        it.status == SyncStatus.PENDING || it.status == SyncStatus.UPLOADING || it.status == SyncStatus.LOCAL_ONLY
    }
    val failedCount = syncRecords.count { it.status == SyncStatus.FAILED }
    val conflictCount = syncRecords.count { it.status == SyncStatus.CONFLICT }
    val lastSyncedAt = syncRecords.mapNotNull { it.lastSyncedAt }.maxOrNull()
    val dateFormat = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.US) }

    var driveStatusMessage by remember { mutableStateOf<String?>(null) }
    var isSyncing by remember { mutableStateOf(false) }
    var conflicts by remember { mutableStateOf<List<SyncConflict>>(emptyList()) }
    var showLogsDialog by remember { mutableStateOf(false) }
    var showDriveGuideDialog by remember { mutableStateOf(false) }
    var showHelpGuideDialog by remember { mutableStateOf(false) }
    var confirmDisable by remember { mutableStateOf(false) }
    var showSetPinDialog by remember { mutableStateOf(false) }
    var cloudBackupExpanded by remember(driveState, autoSyncEnabled) {
        mutableStateOf(autoSyncEnabled || driveState is GoogleDriveConnectionState.Connected)
    }
    var backupMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val workflow = remember { context.getSharedPreferences("workflow", android.content.Context.MODE_PRIVATE) }
    var section by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var restoreWarning by remember { mutableStateOf(false) }
    var advancedSync by remember { mutableStateOf(false) }
    var lastBackup by remember { mutableStateOf(workflow.getLong("lastBackup", 0L)) }
    fun recordBackup() {
        lastBackup = System.currentTimeMillis()
        workflow.edit().putLong("lastBackup", lastBackup).apply()
    }
    androidx.activity.compose.BackHandler(enabled = section != null) { section = null }
    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = context.contentResolver.openOutputStream(uri)?.use { out ->
                    backupRestoreService.exportBackup(out)
                }
                backupMessage = when (res) {
                    is AppResult.Success -> { recordBackup(); "Exported backup (${res.data} documents)" }
                    is AppResult.Error -> res.error.message
                    null -> "Unable to open destination file"
                }
            }
        }
    }

    val restoreBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = context.contentResolver.openInputStream(uri)?.use { input ->
                    backupRestoreService.restoreBackup(input)
                }
                backupMessage = when (res) {
                    is AppResult.Success ->
                        "Restored ${res.data.documentsRestored} docs, ${res.data.foldersRestored} folders, ${res.data.groupsRestored} groups"
                    is AppResult.Error -> res.error.message
                    null -> "Unable to open backup file"
                }
            }
        }
    }

    val pickBackupFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(uri, flags)
            }
            scope.launch {
                preferencesRepository.setBackupFolderUri(uri.toString())
                backupMessage = "Backup folder saved"
            }
        }
    }

    val consentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val handled = googleAuthManager.handleAuthorizationResult(result.data)
            driveStatusMessage = if (handled is AppResult.Success) {
                "Connected to Google Drive"
            } else {
                (handled as AppResult.Error).error.message
            }
        } else {
            driveStatusMessage = "Google Drive sign-in cancelled"
        }
    }

    val scroll = rememberScrollState()
    androidx.compose.runtime.LaunchedEffect(section) { scroll.scrollTo(0) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = DoxivaSpacing.md, vertical = DoxivaSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            onBack?.let { back ->
                IconButton(onClick = { if (section != null) section = null else back() }) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                }
            }
            Text(
                text = section ?: "Settings",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        if (section == null) {
            val summary = listOf(
                "Appearance" to themeMode.name.lowercase().replaceFirstChar { it.uppercase() },
                "Scanning" to "Crop, filters and document names",
                "Sharing" to "PDF quality and export preferences",
                "Backup & Restore" to if (lastBackup == 0L) "Device backup and Google Drive" else "Last backup • " + dateFormat.format(Date(lastBackup)),
                "Security & Privacy" to if (securityState.appLockEnabled) "App lock enabled" else "App lock off",
                "About" to "Help and feature guide"
            )
            summary.forEach { (label, description) ->
                Card(onClick = { section = label }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(label, style = MaterialTheme.typography.titleMedium)
                            Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("›", style = MaterialTheme.typography.headlineSmall)
                    }
                }
            }
        }
        if (section == "Scanning" || section == "Sharing") WorkflowOptions(workflow, section == "Scanning")
        // 1. Appearance — compact segmented selector
        if (section == "Appearance") SettingsSection(title = "Appearance") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ThemeMode.entries.forEach { mode ->
                    val label = when (mode) {
                        ThemeMode.SYSTEM -> "System"
                        ThemeMode.LIGHT -> "Light"
                        ThemeMode.DARK -> "Dark"
                    }
                    val selected = themeMode == mode
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { scope.launch { preferencesRepository.setThemeMode(mode) } }
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(vertical = 10.dp)
                                .fillMaxWidth(),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }
        }

        // 2. Backup & Restore — unified local + folder + optional Google Drive
        if (section == "Backup & Restore") SettingsSection(title = "Backup & Restore") {
            Text(if (lastBackup == 0L) "No backup recorded on this device"
                else "Last device backup • " + dateFormat.format(Date(lastBackup)), Modifier.padding(14.dp))
            // Storage overview
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val usageText = localUsage?.let {
                    val mb = it.usedBytes / (1024f * 1024f)
                    val availGb = it.availableBytes / (1024f * 1024f * 1024f)
                    "${"%.1f".format(mb)} MB used • ${"%.1f".format(availGb)} GB free"
                } ?: "Private app storage"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Device Backup (.zip)", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            usageText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                backupMessage?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { exportBackupLauncher.launch("doxiva_backup.zip") },
                        modifier = Modifier.weight(1f).height(40.dp)
                    ) { Text("Export .zip") }
                    OutlinedButton(
                        onClick = { restoreWarning = true },
                        modifier = Modifier.weight(1f).height(40.dp)
                    ) { Text("Restore .zip") }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            // Quick Backup Folder (SAF)
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val folderLabel = remember(backupFolderUri) {
                    val raw = backupFolderUri ?: return@remember null
                    runCatching {
                        val docId = DocumentsContract.getTreeDocumentId(Uri.parse(raw))
                        docId.substringAfterLast(':').ifBlank { docId }
                    }.getOrElse { raw }
                }
                Text("Backup Folder", style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = if (folderLabel != null) {
                        "Saving to: $folderLabel"
                    } else {
                        "Optional — create a new subfolder (e.g. Doxiva Backups)."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (isBackingUpToFolder) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = !isBackingUpToFolder,
                        onClick = { pickBackupFolderLauncher.launch(null) },
                        modifier = Modifier.height(40.dp)
                    ) { Text(if (backupFolderUri == null) "Choose Folder" else "Change") }
                    if (backupFolderUri != null) {
                        Button(
                            enabled = !isBackingUpToFolder,
                            modifier = Modifier.height(40.dp),
                            onClick = {
                                val treeUriStr = backupFolderUri ?: return@Button
                                scope.launch {
                                    isBackingUpToFolder = true
                                    val result = runCatching {
                                        val treeUri = Uri.parse(treeUriStr)
                                        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(
                                            treeUri,
                                            DocumentsContract.getTreeDocumentId(treeUri)
                                        )
                                        val fileName = "Doxiva_Backup_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}.zip"
                                        val targetUri = DocumentsContract.createDocument(
                                            context.contentResolver,
                                            parentDocUri,
                                            "application/zip",
                                            fileName
                                        ) ?: error("Unable to create backup file in selected folder")
                                        val res = context.contentResolver.openOutputStream(targetUri)?.use { out ->
                                            backupRestoreService.exportBackup(out)
                                        } ?: error("Unable to open backup file stream")
                                        when (res) {
                                            is AppResult.Success -> { recordBackup(); "Backed up ${res.data} docs to ${folderLabel ?: "folder"}" }
                                            is AppResult.Error -> res.error.message
                                        }
                                    }
                                    backupMessage = result.getOrElse { it.message ?: "Backup failed" }
                                    isBackingUpToFolder = false
                                }
                            }
                        ) { Text("Back Up Now") }
                        TextButton(
                            onClick = {
                                scope.launch {
                                    preferencesRepository.setBackupFolderUri(null)
                                    backupMessage = "Backup folder cleared"
                                }
                            }
                        ) { Text("Clear") }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            // Cloud Backup toggle (Google Drive OAuth)
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Google Drive sync", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = if (cloudBackupExpanded) {
                                when (val s = driveState) {
                                    is GoogleDriveConnectionState.Connected -> "Connected"
                                    is GoogleDriveConnectionState.Disconnected -> "Not connected"
                                    is GoogleDriveConnectionState.NeedsReauthorization -> s.reason
                                }
                            } else {
                                if (driveState is GoogleDriveConnectionState.Connected) "Connected" else "Not connected"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    TextButton(onClick = { cloudBackupExpanded = !cloudBackupExpanded }) {
                        Text(if (cloudBackupExpanded) "Hide" else "Manage")
                    }
                }
                if (cloudBackupExpanded) {
                    driveUsage?.let { dUsage ->
                        val usedMb = dUsage.usedBytes / (1024f * 1024f)
                        val availGb = dUsage.availableBytes / (1024f * 1024f * 1024f)
                        Text(
                            text = "Drive: ${"%.1f".format(usedMb)} MB used • ${"%.1f".format(availGb)} GB free",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "Last sync: ${lastSyncedAt?.let { dateFormat.format(Date(it)) } ?: "Never"} • Pending: $pendingCount" +
                            if (failedCount > 0) " • Failed: $failedCount" else "" +
                            if (conflictCount > 0) " • Conflicts: $conflictCount" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    driveStatusMessage?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                    if (isSyncing) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (driveState !is GoogleDriveConnectionState.Connected) {
                            Button(
                                modifier = Modifier.height(40.dp),
                                onClick = {
                                    scope.launch {
                                        when (val res = googleAuthManager.requestDriveAuthorization()) {
                                            is AppResult.Success -> when (val outcome = res.data) {
                                                is DriveConnectOutcome.Connected ->
                                                    driveStatusMessage = "Connected to Google Drive"
                                                is DriveConnectOutcome.NeedsUserConsent ->
                                                    consentLauncher.launch(
                                                        IntentSenderRequest.Builder(outcome.pendingIntent).build()
                                                    )
                                            }
                                            is AppResult.Error -> driveStatusMessage = res.error.message
                                        }
                                    }
                                }
                            ) { Text("Connect Drive") }
                        } else {
                            Button(
                                enabled = !isSyncing,
                                modifier = Modifier.height(40.dp),
                                onClick = {
                                    scope.launch {
                                        isSyncing = true
                                        val res = syncService.syncNow()
                                        driveStatusMessage = when (res) {
                                            is AppResult.Success -> {
                                                val s = res.data
                                                "Synced: ${s.uploadedCount} up, ${s.downloadedCount} down, ${s.failedCount} failed"
                                            }
                                            is AppResult.Error -> res.error.message
                                        }
                                        val cRes = syncService.getConflicts()
                                        if (cRes is AppResult.Success) conflicts = cRes.data
                                        isSyncing = false
                                    }
                                }
                            ) { Text("Sync Now") }
                            OutlinedButton(
                                modifier = Modifier.height(40.dp),
                                onClick = {
                                    scope.launch {
                                        preferencesRepository.setAutoSyncEnabled(false)
                                        DoxivaSyncScheduler.setAutoSyncEnabled(context, false)
                                        googleAuthManager.disconnect()
                                        driveStatusMessage = "Disconnected"
                                    }
                                }
                            ) { Text("Disconnect") }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Auto-sync in background", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = autoSyncEnabled,
                            enabled = driveState is GoogleDriveConnectionState.Connected,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    preferencesRepository.setAutoSyncEnabled(enabled)
                                    DoxivaSyncScheduler.setAutoSyncEnabled(context, enabled)
                                }
                            }
                        )
                    }
                    TextButton(onClick = { advancedSync = !advancedSync }) { Text("Advanced sync options") }
                    if (advancedSync) {
                        TextButton(onClick = { showLogsDialog = true }) { Text("Logs (${syncLogs.size})") }
                        TextButton(onClick = { showDriveGuideDialog = true }) { Text("Developer setup guide") }
                    }
                }
            }
        }

        // 3. Security & Privacy — combined into one tidy card
        if (section == "Security & Privacy") SettingsSection(title = "Security & Privacy") {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("App PIN Lock", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (securityState.appLockEnabled) "Enabled" else "Off",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = securityState.appLockEnabled,
                        onCheckedChange = { checked ->
                            if (checked) showSetPinDialog = true else confirmDisable = true
                        }
                    )
                }

                if (securityState.appLockEnabled) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Biometric Unlock", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = securityState.biometricEnabled,
                            onCheckedChange = { pinLockManager.setBiometricEnabled(it) }
                        )
                    }
                    Text(
                        "Auto-lock timeout",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AutoLockTimeout.entries.forEach { timeout ->
                            val selected = securityState.autoLockTimeout == timeout
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { pinLockManager.setAutoLockTimeout(timeout) }
                            ) {
                                Text(
                                    text = timeout.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Watermark on Share", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Light diagonal stamp on exported/shared files",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = watermarkOnShareEnabled,
                        onCheckedChange = { enabled ->
                            scope.launch { preferencesRepository.setWatermarkOnShareEnabled(enabled) }
                        }
                    )
                }
                if (watermarkOnShareEnabled) {
                    OutlinedTextField(
                        value = watermarkDraft,
                        onValueChange = { watermarkDraft = it },
                        label = { Text("Watermark text") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(
                            enabled = watermarkDraft.trim() != watermarkText.trim(),
                            onClick = { scope.launch { preferencesRepository.setWatermarkText(watermarkDraft) } }
                        ) { Text("Save text") }
                    }
                }
            }
        }

        // 4. About & Help
        if (section == "About") SettingsSection(title = "About") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showHelpGuideDialog = true }
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Help & Feature Guide", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Learn how to use every Doxiva feature",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    "Open",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Doxiva", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "v${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.height(DoxivaSpacing.md))
    }

    if (restoreWarning) {
        AlertDialog(
            onDismissRequest = { restoreWarning = false },
            title = { Text("Restore from a ZIP backup?") },
            text = { Text("This imports documents, folders and groups. Matching records may be updated. Save a backup of this device first.") },
            confirmButton = { TextButton(onClick = {
                restoreWarning = false
                restoreBackupLauncher.launch(arrayOf("application/zip"))
            }) { Text("Choose backup") } },
            dismissButton = { TextButton(onClick = { restoreWarning = false }) { Text("Cancel") } }
        )
    }
    if (conflicts.isNotEmpty()) {
        val activeConflict = conflicts.first()
        AlertDialog(
            onDismissRequest = { conflicts = emptyList() },
            title = { Text("Sync Conflict Detected") },
            text = {
                Text("\"${activeConflict.documentTitle}\" was modified both locally and on Google Drive. Choose which version to keep:")
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        scope.launch {
                            syncService.resolveConflict(activeConflict.documentId, ConflictResolutionChoice.KEEP_LOCAL)
                            conflicts = conflicts.drop(1)
                        }
                    }) { Text("Keep Local") }
                    TextButton(onClick = {
                        scope.launch {
                            syncService.resolveConflict(activeConflict.documentId, ConflictResolutionChoice.KEEP_REMOTE)
                            conflicts = conflicts.drop(1)
                        }
                    }) { Text("Keep Drive") }
                    TextButton(onClick = {
                        scope.launch {
                            syncService.resolveConflict(activeConflict.documentId, ConflictResolutionChoice.KEEP_BOTH)
                            conflicts = conflicts.drop(1)
                        }
                    }) { Text("Keep Both") }
                }
            },
            dismissButton = {
                TextButton(onClick = { conflicts = emptyList() }) { Text("Later") }
            }
        )
    }

    if (showHelpGuideDialog) {
        HelpGuideDialog(onDismiss = { showHelpGuideDialog = false })
    }

    if (showDriveGuideDialog) {
        AlertDialog(
            onDismissRequest = { showDriveGuideDialog = false },
            title = { Text("Google Drive Sync Setup") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Normal users only need to tap Connect Google Drive → Allow once the app developer/publisher completes this one-time setup:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text("1. Open console.cloud.google.com and create or select a project.", style = MaterialTheme.typography.bodySmall)
                    Text("2. Go to APIs & Services → Library and enable Google Drive API.", style = MaterialTheme.typography.bodySmall)
                    Text("3. Go to APIs & Services → OAuth consent screen:\n   • Choose External\n   • Add scope: .../auth/drive.file\n   • Add your Gmail under Test users (while in Testing mode).", style = MaterialTheme.typography.bodySmall)
                    Text("4. Go to Credentials → Create Credentials → OAuth client ID → Android:\n   • Package name: com.doxiva.app\n   • Add your APK signing keystore SHA-1 fingerprint.", style = MaterialTheme.typography.bodySmall)
                    Text("5. Save, wait 2–5 minutes, then return here and tap Connect Google Drive → Allow.", style = MaterialTheme.typography.bodySmall)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "No setup option: use Backup & Restore → Choose Folder or Export Backup below to save your documents to any folder or cloud app immediately.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showDriveGuideDialog = false }) {
                    Text("Got it")
                }
            }
        )
    }

    if (showLogsDialog) {
        AlertDialog(
            onDismissRequest = { showLogsDialog = false },
            title = { Text("Recent Sync Logs") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (syncLogs.isEmpty()) {
                        Text("No sync activity recorded yet.")
                    } else {
                        syncLogs.take(10).forEach { log ->
                            Text("${log.action} [${log.status}]: ${log.message}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLogsDialog = false }) { Text("Close") }
            },
            dismissButton = {
                if (syncLogs.isNotEmpty()) {
                    TextButton(onClick = {
                        scope.launch {
                            syncService.clearLogs()
                        }
                    }) {
                        Text("Clear Logs", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        )
    }

    if (confirmDisable) {
        var pin by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { confirmDisable = false },
            title = { Text("Turn off app lock?") },
            text = {
                Column {
                    OutlinedTextField(pin, { if (it.length <= 8 && it.all(Char::isDigit)) pin = it },
                        label = { Text("Current PIN") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    when (val result = pinLockManager.verifyAndUnlock(pin)) {
                        is AppResult.Error -> error = result.error.message
                        is AppResult.Success -> if (result.data) {
                            pinLockManager.disableAppLock()
                            confirmDisable = false
                        } else error = "Incorrect PIN"
                    }
                }) { Text("Turn off") }
            },
            dismissButton = { TextButton(onClick = { confirmDisable = false }) { Text("Cancel") } }
        )
    }

    if (showSetPinDialog) {
        var pin by remember { mutableStateOf("") }
        var confirmPin by remember { mutableStateOf("") }
        var pinError by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showSetPinDialog = false },
            title = { Text("Set Application PIN") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.xs)) {
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) pin = it },
                        label = { Text("PIN (4-8 digits)") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = confirmPin,
                        onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) confirmPin = it },
                        label = { Text("Confirm PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true
                    )
                    pinError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (pin != confirmPin) {
                        pinError = "PINs do not match"
                    } else {
                        when (val res = pinLockManager.setPin(pin)) {
                            is AppResult.Success -> showSetPinDialog = false
                            is AppResult.Error -> pinError = res.error.message
                        }
                    }
                }) { Text("Save PIN") }
            },
            dismissButton = {
                TextButton(onClick = { showSetPinDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(content = content)
        }
    }
}

@Composable
private fun WorkflowOptions(prefs: android.content.SharedPreferences, scanning: Boolean) {
    if (scanning) {
        listOf("automaticCrop" to "Detect page edges automatically", "reviewCrops" to "Review every crop").forEach { (key, label) ->
            var checked by remember(key) { mutableStateOf(prefs.getBoolean(key, key == "automaticCrop")) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f))
                Switch(checked, { checked = it; prefs.edit().putBoolean(key, it).apply() })
            }
        }
        var prefix by remember { mutableStateOf(prefs.getString("prefix", "Scan").orEmpty()) }
        OutlinedTextField(prefix, {
            prefix = it.take(50)
            prefs.edit().putString("prefix", prefix.trim().ifBlank { "Scan" }).apply()
        }, label = { Text("Default name before date and time") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
    val key = if (scanning) "defaultFilter" else "quality"
    val choices = if (scanning) com.doxiva.core.model.EnhancementMode.entries.map { it.name to it.label }
        else listOf("High" to "High quality", "Balanced" to "Balanced", "Small" to "Small file", "Custom" to "Custom compression")
    var chosen by remember(key) { mutableStateOf(prefs.getString(key, if (scanning) "AUTO_ENHANCE" else "High")) }
    Text(if (scanning) "Default camera filter" else "Default PDF quality", style = MaterialTheme.typography.titleMedium)
    choices.forEach { (id, label) ->
        Row(Modifier.fillMaxWidth().clickable { chosen = id; prefs.edit().putString(key, id).apply() },
            verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.RadioButton(chosen == id, onClick = {
                chosen = id
                prefs.edit().putString(key, id).apply()
            })
            Text(label)
        }
    }
    if (!scanning) Text("Change the watermark in Security & Privacy. You can also adjust it during export.")
}
