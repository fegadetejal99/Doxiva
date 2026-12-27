package com.doxiva.app.navigation

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.doxiva.app.IncomingShareHelper
import com.doxiva.core.common.AppResult
import kotlinx.coroutines.launch
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.navArgument
import com.doxiva.app.AppContainer
import com.doxiva.app.screens.DocumentDetailScreen
import com.doxiva.app.screens.DocumentsScreen
import com.doxiva.app.screens.FoldersScreen
import com.doxiva.app.screens.OnboardingScreen
import com.doxiva.app.screens.PdfToolsScreen
import com.doxiva.app.screens.ScanScreen
import com.doxiva.app.screens.SettingsScreen
import com.doxiva.app.screens.SplashScreen

object DoxivaRoute {
    const val SPLASH = "splash"
    const val ONBOARDING = "onboarding"
    const val DOCUMENTS = "documents"
    const val FOLDERS = "folders"
    const val SETTINGS = "settings"
    const val SCAN = "scan?folderId={folderId}&appendDocId={appendDocId}"
    const val PDF_TOOLS = "pdf_tools?docId={docId}"
    const val DOCUMENT_DETAIL = "document_detail/{docId}"

    fun scan(folderId: String? = null, appendDocId: String? = null): String {
        val params = buildList {
            if (folderId != null) add("folderId=${Uri.encode(folderId)}")
            if (appendDocId != null) add("appendDocId=${Uri.encode(appendDocId)}")
        }
        return if (params.isEmpty()) "scan" else "scan?${params.joinToString("&")}"
    }

    fun pdfTools(documentId: String? = null): String =
        if (documentId != null) "pdf_tools?docId=$documentId" else "pdf_tools"

    fun documentDetail(documentId: String): String = "document_detail/${Uri.encode(documentId)}"

    fun groupDetail(groupId: String): String = "group_detail/${Uri.encode(groupId)}"
}

private data class TopLevelDestination(
    val route: String,
    val label: String,
    val icon: ImageVector
)

private val topLevelDestinations = listOf(
    TopLevelDestination(DoxivaRoute.DOCUMENTS, "Docs", Icons.Outlined.Description),
    TopLevelDestination(DoxivaRoute.SCAN, "Scan", Icons.Outlined.CameraAlt),
    TopLevelDestination(DoxivaRoute.PDF_TOOLS, "Tools", Icons.Outlined.PictureAsPdf)
)

@Composable
fun DoxivaAppShell(
    navController: androidx.navigation.NavHostController,
    container: AppContainer,
    incomingShareUris: List<Uri> = emptyList(),
    onIncomingShareHandled: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scanFolder by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var selectingDocuments by remember { mutableStateOf(false) }
    var isImporting by remember { mutableStateOf(false) }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val review = (context as? com.doxiva.app.MainActivity)?.reviewFolder == true
    LaunchedEffect(currentDestination?.route, review) {
        if (review && currentDestination?.route in listOf(DoxivaRoute.DOCUMENTS, DoxivaRoute.FOLDERS)) {
            navController.navigate(DoxivaRoute.SETTINGS) { launchSingleTop = true }
        }
    }
    val showTopLevelNav = topLevelDestinations.any { dest ->
        dest.route == DoxivaRoute.DOCUMENTS &&
            currentDestination?.hierarchy?.any { it.route == dest.route } == true
    }
    val useNavigationRail = LocalConfiguration.current.screenWidthDp >= 600

    val navigateTopLevel: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    val handleImportUris: (List<Uri>, String?, String) -> Unit = { uris, folderId, prefix ->
        if (uris.isNotEmpty() && !isImporting) {
            scope.launch {
                isImporting = true
                when (
                    val res = IncomingShareHelper.importUrisAsDocument(
                        context = context,
                        container = container,
                        uris = uris,
                        folderId = folderId,
                        defaultTitlePrefix = prefix
                    )
                ) {
                    is AppResult.Success -> {
                        navController.navigate(DoxivaRoute.documentDetail(res.data.id)) {
                            launchSingleTop = true
                        }
                    }
                    is AppResult.Error -> {
                        Toast.makeText(context, res.error.message, Toast.LENGTH_LONG).show()
                    }
                }
                isImporting = false
            }
        }
    }

    LaunchedEffect(incomingShareUris) {
        if (incomingShareUris.isNotEmpty()) {
            val uris = incomingShareUris.toList()
            onIncomingShareHandled()
            handleImportUris(uris, null, "Shared")
        }
    }

    if (isImporting) {
        Dialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
        ) {
            Surface(
                shape = MaterialTheme.shapes.large,
                tonalElevation = 6.dp
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(14.dp))
                    Text("Importing document…", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }

    Scaffold(
        bottomBar = {
            if (showTopLevelNav && !useNavigationRail && !selectingDocuments) {
                NavigationBar {
                    topLevelDestinations.forEach { destination ->
                        val selected = currentDestination?.hierarchy?.any {
                            it.route == destination.route
                        } == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                if (destination.route == DoxivaRoute.SCAN) {
                                    navController.navigate(DoxivaRoute.scan(scanFolder))
                                } else if (destination.route == DoxivaRoute.PDF_TOOLS) {
                                    navController.navigate(DoxivaRoute.pdfTools())
                                } else {
                                    navigateTopLevel(destination.route)
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = destination.icon,
                                    contentDescription = destination.label
                                )
                            },
                            label = {
                                Text(
                                    text = destination.label,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (showTopLevelNav && useNavigationRail) {
                NavigationRail {
                    topLevelDestinations.forEach { destination ->
                        val selected = currentDestination?.hierarchy?.any {
                            it.route == destination.route
                        } == true
                        NavigationRailItem(
                            selected = selected,
                            onClick = {
                                if (destination.route == DoxivaRoute.SCAN) {
                                    navController.navigate(DoxivaRoute.scan(scanFolder))
                                } else if (destination.route == DoxivaRoute.PDF_TOOLS) {
                                    navController.navigate(DoxivaRoute.pdfTools())
                                } else {
                                    navigateTopLevel(destination.route)
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = destination.icon,
                                    contentDescription = destination.label
                                )
                            },
                            label = {
                                Text(
                                    text = destination.label,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        )
                    }
                }
            }
            NavHost(
                navController = navController,
                startDestination = DoxivaRoute.SPLASH,
                modifier = Modifier.weight(1f)
            ) {
            composable(DoxivaRoute.SPLASH) {
                SplashScreen(
                    preferencesRepository = container.userPreferencesRepository,
                    onNavigateToOnboarding = {
                        navController.navigate(DoxivaRoute.ONBOARDING) {
                            popUpTo(DoxivaRoute.SPLASH) { inclusive = true }
                        }
                    },
                    onNavigateToHome = {
                        navController.navigate(DoxivaRoute.DOCUMENTS) {
                            popUpTo(DoxivaRoute.SPLASH) { inclusive = true }
                        }
                    }
                )
            }
            composable(DoxivaRoute.ONBOARDING) {
                OnboardingScreen(
                    preferencesRepository = container.userPreferencesRepository,
                    onContinue = {
                        navController.navigate(DoxivaRoute.DOCUMENTS) {
                            popUpTo(DoxivaRoute.ONBOARDING) { inclusive = true }
                        }
                    }
                )
            }
            composable(
                route = DoxivaRoute.SCAN,
                arguments = listOf(
                    navArgument("folderId") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                    navArgument("appendDocId") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                )
            ) { backStackEntry ->
                val rawFolderId = backStackEntry.arguments?.getString("folderId")
                val targetFolderId = rawFolderId
                    ?.takeIf { it.isNotBlank() && it != "{folderId}" }
                    ?.let { Uri.decode(it) }
                val rawAppendId = backStackEntry.arguments?.getString("appendDocId")
                val appendDocId = rawAppendId
                    ?.takeIf { it.isNotBlank() && it != "{appendDocId}" }
                    ?.let { Uri.decode(it) }
                val draft = viewModel<ScanDraft> { ScanDraft(container, context.cacheDir) }
                val sessionManager = draft.manager
                val folders by container.folderRepository.observeAll().collectAsState(initial = emptyList())
                ScanScreen(
                    folderName = folders.find { it.id == targetFolderId }?.name ?: "Docs",
                    sessionManager = sessionManager,
                    session = draft,
                    sessionCacheDir = draft.directory,
                    imageReader = container.imageSourceReader,
                    imageProcessor = container.documentImageProcessor,
                    pdfPageImporter = container.pdfPageImporter,
                    targetFolderId = targetFolderId,
                    appendMode = appendDocId != null,
                    onAppendPages = if (appendDocId != null) {
                        { drafts -> container.documentManagementCoordinator.appendScans(appendDocId, drafts,
                            container.imageSourceReader, container.documentImageProcessor) }
                    } else null,
                    onClose = { navController.popBackStack() },
                    onSaved = { id, share ->
                        navController.popBackStack()
                        if (id != null) {
                            navController.navigate(DoxivaRoute.documentDetail(id))
                            if (share) scope.launch {
                                val doc = container.documentRepository.getById(id)
                                val result = runCatching {
                                    if (doc is AppResult.Success) com.doxiva.app.screens.shareDocuments(
                                        context, listOf(doc.data), container.documentExportService, container.userPreferencesRepository
                                    ) else doc
                                }.getOrNull()
                                if (result !is AppResult.Success) Toast.makeText(context,
                                    "Document saved. Could not open the share menu.", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                )
            }
            composable(DoxivaRoute.DOCUMENTS) {
                DocumentsScreen(
                    onFolderChanged = { scanFolder = it },
                    onSelectionChange = { selectingDocuments = it },
                    documentRepository = container.documentRepository,
                    pageRepository = container.documentPageRepository,
                    storageAdapter = container.storageAdapter,
                    folderRepository = container.folderRepository,
                    preferencesRepository = container.userPreferencesRepository,
                    managementCoordinator = container.documentManagementCoordinator,
                    storageCoordinator = container.documentStorageCoordinator,
                    exportService = container.documentExportService,
                    searchRepository = container.searchRepository,
                    onOpenDocumentDetail = { docId -> navController.navigate(DoxivaRoute.documentDetail(docId)) },
                    onOpenPdfTools = { docId -> navController.navigate(DoxivaRoute.pdfTools(docId)) },
                    onOpenSettings = { navController.navigate(DoxivaRoute.SETTINGS) },
                    onImportFiles = { uris, folderId -> handleImportUris(uris, folderId, "Imported") },
                    onScanInFolder = { folderId -> navController.navigate(DoxivaRoute.scan(folderId)) }
                )
            }
            composable(
                route = DoxivaRoute.DOCUMENT_DETAIL,
                arguments = listOf(navArgument("docId") { type = NavType.StringType })
            ) { backStackEntry ->
                val rawDocId = backStackEntry.arguments?.getString("docId") ?: return@composable
                val docId = Uri.decode(rawDocId)
                DocumentDetailScreen(
                    documentId = docId,
                    documentRepository = container.documentRepository,
                    pageRepository = container.documentPageRepository,
                    folderRepository = container.folderRepository,
                    metadataRepository = container.documentMetadataRepository,
                    reminderService = container.reminderService,
                    exportService = container.documentExportService,
                    preferencesRepository = container.userPreferencesRepository,
                    storageAdapter = container.storageAdapter,
                    managementCoordinator = container.documentManagementCoordinator,
                    storageCoordinator = container.documentStorageCoordinator,
                    imageProcessor = container.documentImageProcessor,
                    onBack = { navController.popBackStack() },
                    onOpenPdfTools = { id -> navController.navigate(DoxivaRoute.pdfTools(id)) },
                    onAddPages = { id -> navController.navigate(DoxivaRoute.scan(appendDocId = id)) },
                    onOpenDocumentDetail = { docId2 -> navController.navigate(DoxivaRoute.documentDetail(docId2)) }
                )
            }
            composable(
                route = DoxivaRoute.PDF_TOOLS,
                arguments = listOf(
                    navArgument("docId") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                )
            ) { backStackEntry ->
                val docId = backStackEntry.arguments?.getString("docId")
                PdfToolsScreen(
                    documentId = docId,
                    documentRepository = container.documentRepository,
                    pageRepository = container.documentPageRepository,
                    storageAdapter = container.storageAdapter,
                    pdfService = container.pdfService,
                    saveToDocs = { bytes, name ->
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            val temp = java.io.File.createTempFile("studio_", ".pdf", context.cacheDir)
                            try {
                                temp.writeBytes(bytes)
                                val copy = IncomingShareHelper.importUrisAsDocument(
                                    context, container, listOf(Uri.fromFile(temp)), scanFolder,
                                    titleOverride = name.removeSuffix(".pdf") + " (Copy)"
                                )
                                when (copy) {
                                    is AppResult.Error -> copy
                                    is AppResult.Success -> AppResult.Success(copy.data.id)
                                }
                            } catch (e: java.io.IOException) {
                                AppResult.Error(com.doxiva.core.common.AppError.Storage("Could not create PDF copy", e))
                            } finally { temp.delete() }
                        }
                    },
                    onBack = { navController.popBackStack() }
                )
            }
            composable(DoxivaRoute.FOLDERS) {
                FoldersScreen(
                    folderRepository = container.folderRepository,
                    documentRepository = container.documentRepository,
                    managementCoordinator = container.documentManagementCoordinator,
                    onOpenDocumentDetail = { docId -> navController.navigate(DoxivaRoute.documentDetail(docId)) }
                )
            }
            composable(DoxivaRoute.SETTINGS) {
                SettingsScreen(
                    preferencesRepository = container.userPreferencesRepository,
                    googleAuthManager = container.googleAuthManager,
                    syncService = container.syncService,
                    backupRestoreService = container.backupRestoreService,
                    pinLockManager = container.pinLockManager,
                    localStorage = container.storageAdapter,
                    remoteStorage = container.googleDriveStorageAdapter,
                    syncStatusDao = container.database.syncStatusDao(),
                    onBack = { navController.popBackStack() }
                )
            }
        }
        }
    }
}

internal class ScanDraft(container: AppContainer, cache: java.io.File) : androidx.lifecycle.ViewModel() {
    val manager = container.createScanSessionManager()
    val idCardDraft = mutableStateOf<com.doxiva.core.data.scan.CapturedPageDraft?>(null)
    var saving by mutableStateOf(false)
        private set
    var completed by mutableStateOf<Pair<String?, Boolean>?>(null)
    var error by mutableStateOf<String?>(null)
    var duplicates by mutableStateOf<List<String>?>(null)
    var share by mutableStateOf(false)
    val detecting = androidx.compose.runtime.mutableStateListOf<String>()
    private val detectionSlots = kotlinx.coroutines.sync.Semaphore(2)
    val needsReview = androidx.compose.runtime.mutableStateListOf<String>()
    fun capture(uri: String, options: android.content.SharedPreferences, retake: String? = null) {
        val mode = com.doxiva.core.model.EnhancementMode.entries.firstOrNull {
            it.name == options.getString("defaultFilter", null)
        } ?: com.doxiva.core.model.EnhancementMode.AUTO_ENHANCE
        val settings = com.doxiva.core.model.ImageProcessingSettings(mode = mode)
        if (retake != null) {
            manager.replacePage(retake, uri)
            manager.updatePageProcessing(retake, settings)
            detect(retake, options)
        } else {
            val draft = com.doxiva.core.data.scan.CapturedPageDraft(sourceUri = uri, processingSettings = settings)
            manager.addPage(draft)
            detect(draft.id, options)
        }
    }

    fun detect(id: String, options: android.content.SharedPreferences) {
        needsReview.remove(id)
        if (!options.getBoolean("automaticCrop", true)) return
        val source = manager.state.value.pages.firstOrNull { it.id == id }?.sourceUri ?: return
        detecting.add(id)
        viewModelScope.launch {
            try {
                detectionSlots.acquire()
                try {
                    manager.autoDetectBoundaries(id)
                    val page = manager.state.value.pages.firstOrNull { it.id == id }
                    if (page != null && page.sourceUri == source && page.processingSettings.cropQuad.frameEdges().isNotEmpty()) needsReview.add(id)
                } finally { detectionSlots.release() }
            } finally { detecting.remove(id) }
        }
    }

    fun save(
        title: String, folderId: String?, checkDuplicates: Boolean,
        append: (suspend (List<com.doxiva.core.data.scan.CapturedPageDraft>) -> AppResult<Unit>)?
    ) {
        if (saving || detecting.isNotEmpty() || completed != null) return
        saving = true
        error = null
        viewModelScope.launch {
            try {
                if (append != null) {
                    when (val result = append(manager.state.value.pages)) {
                        is AppResult.Error -> error = result.error.message
                        is AppResult.Success -> completed = null to false
                    }
                } else {
                    val matches = if (checkDuplicates) manager.findPossibleDuplicates() else emptyList()
                    if (matches.isNotEmpty()) duplicates = matches.map { it.title }
                    else when (val result = manager.saveSession(title, folderId)) {
                        is AppResult.Error -> error = result.error.message
                        is AppResult.Success -> completed = result.data.id to share
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "Could not save the scan. Check storage and retry."
            } finally { saving = false }
        }
    }
    val directory = java.io.File(cache, "scan_session/${java.util.UUID.randomUUID()}").apply { mkdirs() }
    override fun onCleared() {
        directory.deleteRecursively()
    }
}
