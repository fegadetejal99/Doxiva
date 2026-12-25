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
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.doxiva.app.AppContainer
import com.doxiva.app.screens.DocumentDetailScreen
import com.doxiva.app.screens.DocumentsScreen
import com.doxiva.app.screens.FoldersScreen
import com.doxiva.app.screens.HomeScreen
import com.doxiva.app.screens.OnboardingScreen
import com.doxiva.app.screens.PdfToolsScreen
import com.doxiva.app.screens.ScanScreen
import com.doxiva.app.screens.SearchScreen
import com.doxiva.app.screens.SettingsScreen
import com.doxiva.app.screens.SplashScreen

object DoxivaRoute {
    const val SPLASH = "splash"
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val DOCUMENTS = "documents"
    const val FOLDERS = "folders"
    const val SETTINGS = "settings"
    const val SCAN = "scan?folderId={folderId}&appendDocId={appendDocId}"
    const val PDF_TOOLS = "pdf_tools?docId={docId}"
    const val DOCUMENT_DETAIL = "document_detail/{docId}"
    const val GROUPS = "groups"
    const val GROUP_DETAIL = "group_detail/{groupId}"
    const val SEARCH = "search"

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
    TopLevelDestination(DoxivaRoute.SCAN, "Scan", Icons.Outlined.CameraAlt)
)

@Composable
fun DoxivaAppShell(
    container: AppContainer,
    incomingShareUris: List<Uri> = emptyList(),
    onIncomingShareHandled: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isImporting by remember { mutableStateOf(false) }

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val showTopLevelNav = topLevelDestinations.any { dest ->
        dest.route != DoxivaRoute.SCAN &&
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
            if (showTopLevelNav && !useNavigationRail) {
                NavigationBar {
                    topLevelDestinations.forEach { destination ->
                        val selected = currentDestination?.hierarchy?.any {
                            it.route == destination.route
                        } == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                if (destination.route == DoxivaRoute.SCAN) {
                                    navController.navigate(DoxivaRoute.scan(null))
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
                                    navController.navigate(DoxivaRoute.scan(null))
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
            composable(DoxivaRoute.HOME) {
                HomeScreen(
                    documentRepository = container.documentRepository,
                    folderRepository = container.folderRepository,
                    groupRepository = container.documentGroupRepository,
                    onStartScan = { navController.navigate(DoxivaRoute.SCAN) },
                    onOpenDocuments = { navigateTopLevel(DoxivaRoute.DOCUMENTS) },
                    onOpenFolders = { navigateTopLevel(DoxivaRoute.FOLDERS) },
                    onOpenGroups = { navigateTopLevel(DoxivaRoute.DOCUMENTS) },
                    onOpenSearch = { navController.navigate(DoxivaRoute.SEARCH) },
                    onOpenPdfTools = { navController.navigate(DoxivaRoute.pdfTools(null)) },
                    onOpenDocumentDetail = { docId -> navController.navigate(DoxivaRoute.documentDetail(docId)) }
                )
            }
            composable(DoxivaRoute.SEARCH) {
                SearchScreen(
                    searchRepository = container.searchRepository,
                    onOpenDocument = { docId -> navController.navigate(DoxivaRoute.documentDetail(docId)) }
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
                val sessionManager = remember(container) { container.createScanSessionManager() }
                ScanScreen(
                    sessionManager = sessionManager,
                    imageReader = container.imageSourceReader,
                    imageProcessor = container.documentImageProcessor,
                    pdfPageImporter = container.pdfPageImporter,
                    targetFolderId = targetFolderId,
                    appendMode = appendDocId != null,
                    onAppendPages = if (appendDocId != null) {
                        { drafts ->
                            val docRes = container.documentRepository.getById(appendDocId)
                            val existingPagesRes = container.documentPageRepository.getByDocument(appendDocId)
                            if (docRes is AppResult.Success && docRes.data != null && existingPagesRes is AppResult.Success) {
                                val doc = docRes.data!!
                                var nextOrder = (existingPagesRes.data.maxOfOrNull { it.pageOrder } ?: 0) + 1
                                var added = 0
                                for (draft in drafts) {
                                    val payloadRes = container.imageSourceReader.readOriginalBytes(draft.sourceUri)
                                    if (payloadRes is AppResult.Success) {
                                        val payload = payloadRes.data
                                        val procResult = if (!draft.processingSettings.isIdentity) {
                                            container.documentImageProcessor.processImage(
                                                payload.bytes,
                                                draft.processingSettings
                                            ) as? AppResult.Success
                                        } else null
                                        val savedPage = container.documentStorageCoordinator.savePageOriginal(
                                            documentId = appendDocId,
                                            pageId = draft.id,
                                            pageOrder = nextOrder++,
                                            imageBytes = payload.bytes,
                                            extension = payload.extension,
                                            widthPx = procResult?.data?.widthPx ?: payload.widthPx,
                                            heightPx = procResult?.data?.heightPx ?: payload.heightPx,
                                            processedBytes = procResult?.data?.bytes,
                                            processingSettings = draft.processingSettings
                                        )
                                        if (savedPage is AppResult.Success) added++
                                    }
                                }
                                if (added == 0) {
                                    AppResult.Error(com.doxiva.core.common.AppError.Storage("Failed to add pages"))
                                } else {
                                    container.documentRepository.save(
                                        doc.copy(
                                            pageCount = existingPagesRes.data.size + added,
                                            updatedAt = System.currentTimeMillis()
                                        )
                                    )
                                    AppResult.Success(Unit)
                                }
                            } else {
                                AppResult.Error(com.doxiva.core.common.AppError.NotFound("Document not found"))
                            }
                        }
                    } else null,
                    onClose = { navController.popBackStack() },
                    onSaved = {
                        navController.popBackStack()
                        if (appendDocId == null) {
                            navigateTopLevel(DoxivaRoute.DOCUMENTS)
                        }
                    }
                )
            }
            composable(DoxivaRoute.DOCUMENTS) {
                DocumentsScreen(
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
                    storageAdapter = container.storageAdapter,
                    managementCoordinator = container.documentManagementCoordinator,
                    storageCoordinator = container.documentStorageCoordinator,
                    imageProcessor = container.documentImageProcessor,
                    onBack = { navController.popBackStack() },
                    onOpenPdfTools = { id -> navController.navigate(DoxivaRoute.pdfTools(id)) },
                    onAddPages = { id -> navController.navigate(DoxivaRoute.scan(appendDocId = id)) }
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
