package com.doxiva.app.screens

import android.app.Activity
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
    var watermarkDraft by remember(watermarkText) { mutableStateOf(watermarkText) }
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
    var showSetPinDialog by remember { mutableStateOf(false) }
    var backupMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = context.contentResolver.openOutputStream(uri)?.use { out ->
                    backupRestoreService.exportBackup(out)
                }
                backupMessage = when (res) {
                    is AppResult.Success -> "Exported backup (${res.data} documents)"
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(DoxivaSpacing.md)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            onBack?.let { back ->
                IconButton(onClick = back) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                }
            }
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
        }
        Spacer(modifier = Modifier.height(DoxivaSpacing.lg))

        Text(
            text = "Appearance",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(DoxivaSpacing.xs))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(modifier = Modifier.padding(DoxivaSpacing.sm)) {
                ThemeMode.entries.forEach { mode ->
                    val label = when (mode) {
                        ThemeMode.SYSTEM -> "Follow system"
                        ThemeMode.LIGHT -> "Light"
                        ThemeMode.DARK -> "Dark"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch { preferencesRepository.setThemeMode(mode) }
                            }
                            .padding(horizontal = DoxivaSpacing.sm, vertical = DoxivaSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = themeMode == mode,
                            onClick = {
                                scope.launch { preferencesRepository.setThemeMode(mode) }
                            }
                        )
                        Spacer(modifier = Modifier.width(DoxivaSpacing.sm))
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(DoxivaSpacing.lg))

        Text(
            text = "Privacy & Sharing",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(DoxivaSpacing.xs))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(
                modifier = Modifier.padding(DoxivaSpacing.md),
                verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.sm)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Watermark on Share", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Stamp a light diagonal privacy watermark on shared/exported files.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(DoxivaSpacing.sm))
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            enabled = watermarkDraft.trim() != watermarkText.trim(),
                            onClick = {
                                scope.launch { preferencesRepository.setWatermarkText(watermarkDraft) }
                            }
                        ) {
                            Text("Save text")
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(DoxivaSpacing.lg))

        Text(
            text = "Cloud Storage (Optional)",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(DoxivaSpacing.xs))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(
                modifier = Modifier.padding(DoxivaSpacing.md),
                verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.sm)
            ) {
                Text(
                    text = when (val s = driveState) {
                        is GoogleDriveConnectionState.Connected -> "Google Drive: Connected"
                        is GoogleDriveConnectionState.Disconnected -> "Local storage only (Default)"
                        is GoogleDriveConnectionState.NeedsReauthorization -> "Google Drive: ${s.reason}"
                    },
                    style = MaterialTheme.typography.bodyLarge
                )
                localUsage?.let { usage ->
                    val mb = usage.usedBytes / (1024f * 1024f)
                    val availGb = usage.availableBytes / (1024f * 1024f * 1024f)
                    Text(
                        text = "Local storage: ${"%.1f".format(mb)} MB used (${"%.1f".format(availGb)} GB free)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                driveUsage?.let { dUsage ->
                    val usedMb = dUsage.usedBytes / (1024f * 1024f)
                    val availGb = dUsage.availableBytes / (1024f * 1024f * 1024f)
                    Text(
                        text = "Google Drive: ${"%.1f".format(usedMb)} MB used (${"%.1f".format(availGb)} GB free)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = "Last synced: ${lastSyncedAt?.let { dateFormat.format(Date(it)) } ?: "Never"} • Pending: $pendingCount • Failed: $failedCount" +
                        if (conflictCount > 0) " • Conflicts: $conflictCount" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                driveStatusMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.sm)) {
                    if (driveState !is GoogleDriveConnectionState.Connected) {
                        Button(onClick = {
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
                        }) {
                            Text("Connect Google Drive")
                        }
                    } else {
                        OutlinedButton(onClick = {
                            scope.launch {
                                googleAuthManager.disconnect()
                                driveStatusMessage = "Disconnected from Google Drive"
                            }
                        }) {
                            Text("Disconnect")
                        }
                    }
                }

                if (isSyncing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                Row(horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.sm)) {
                    Button(
                        enabled = !isSyncing && driveState is GoogleDriveConnectionState.Connected,
                        onClick = {
                            scope.launch {
                                isSyncing = true
                                val res = syncService.syncNow()
                                driveStatusMessage = when (res) {
                                    is AppResult.Success -> {
                                        val s = res.data
                                        "Synced: ${s.uploadedCount} up, ${s.downloadedCount} down, ${s.conflictCount} conflicts, ${s.failedCount} failed"
                                    }
                                    is AppResult.Error -> res.error.message
                                }
                                val cRes = syncService.getConflicts()
                                if (cRes is AppResult.Success) conflicts = cRes.data
                                isSyncing = false
                            }
                        }
                    ) {
                        Text("Sync Now")
                    }
                    OutlinedButton(onClick = { showLogsDialog = true }) {
                        Text("Sync Logs (${syncLogs.size})")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Automatic Background Sync", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Disabled by default; runs only when connected",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = autoSyncEnabled,
                        onCheckedChange = { enabled ->
                            scope.launch {
                                preferencesRepository.setAutoSyncEnabled(enabled)
                                DoxivaSyncScheduler.setAutoSyncEnabled(context, enabled)
                            }
                        }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(DoxivaSpacing.lg))

        Text(
            text = "Backup & Restore",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(DoxivaSpacing.xs))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(
                modifier = Modifier.padding(DoxivaSpacing.md),
                verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.sm)
            ) {
                backupMessage?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(DoxivaSpacing.sm)) {
                    OutlinedButton(
                        onClick = { exportBackupLauncher.launch("doxiva_backup.zip") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Export Backup")
                    }
                    OutlinedButton(
                        onClick = { restoreBackupLauncher.launch(arrayOf("application/zip")) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Restore Backup")
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(DoxivaSpacing.lg))

        Text(
            text = "Security & Privacy",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(DoxivaSpacing.xs))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(
                modifier = Modifier.padding(DoxivaSpacing.md),
                verticalArrangement = Arrangement.spacedBy(DoxivaSpacing.sm)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Application PIN Lock", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (securityState.appLockEnabled) "Enabled" else "Disabled",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = securityState.appLockEnabled,
                        onCheckedChange = { checked ->
                            if (checked) {
                                showSetPinDialog = true
                            } else {
                                pinLockManager.disableAppLock()
                            }
                        }
                    )
                }

                if (securityState.appLockEnabled) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Biometric Unlock", style = MaterialTheme.typography.bodyLarge)
                        Switch(
                            checked = securityState.biometricEnabled,
                            onCheckedChange = { pinLockManager.setBiometricEnabled(it) }
                        )
                    }

                    Text("Auto-lock after backgrounding", style = MaterialTheme.typography.labelLarge)
                    AutoLockTimeout.entries.forEach { timeout ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { pinLockManager.setAutoLockTimeout(timeout) },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = securityState.autoLockTimeout == timeout,
                                onClick = { pinLockManager.setAutoLockTimeout(timeout) }
                            )
                            Text(timeout.label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }

                Text(
                    text = "Privacy: Documents are stored locally by default. Camera permission is used only for scanning, and Internet access is used only when you connect Google Drive.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(DoxivaSpacing.lg))

        Text(
            text = "About",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(DoxivaSpacing.xs))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(modifier = Modifier.padding(DoxivaSpacing.md)) {
                Text(
                    text = "Doxiva v${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = "Storage: Local device (Default)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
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
            }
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
