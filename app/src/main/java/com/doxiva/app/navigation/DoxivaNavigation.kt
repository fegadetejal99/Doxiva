package com.doxiva.app.navigation

import android.net.Uri
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Search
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
import com.doxiva.app.screens.GroupDetailScreen
import com.doxiva.app.screens.GroupsScreen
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
    const val SCAN = "scan"
    const val PDF_TOOLS = "pdf_tools?docId={docId}"
    const val DOCUMENT_DETAIL = "document_detail/{docId}"
    const val GROUPS = "groups"
    const val GROUP_DETAIL = "group_detail/{groupId}"
    const val SEARCH = "search"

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
    TopLevelDestination(DoxivaRoute.GROUPS, "Groups", Icons.Outlined.CollectionsBookmark),
    TopLevelDestination(DoxivaRoute.SEARCH, "Search", Icons.Outlined.Search),
    TopLevelDestination(DoxivaRoute.SCAN, "Scan", Icons.Outlined.CameraAlt)
)

@Composable
fun DoxivaAppShell(container: AppContainer) {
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
                                    navController.navigate(DoxivaRoute.SCAN)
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
                                    navController.navigate(DoxivaRoute.SCAN)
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
                    onOpenGroups = { navController.navigate(DoxivaRoute.GROUPS) },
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
            composable(DoxivaRoute.SCAN) {
                val sessionManager = remember(container) { container.createScanSessionManager() }
                ScanScreen(
                    sessionManager = sessionManager,
                    imageReader = container.imageSourceReader,
                    imageProcessor = container.documentImageProcessor,
                    pdfPageImporter = container.pdfPageImporter,
                    onClose = { navController.popBackStack() },
                    onSaved = {
                        navController.popBackStack()
                        navigateTopLevel(DoxivaRoute.DOCUMENTS)
                    }
                )
            }
            composable(DoxivaRoute.DOCUMENTS) {
                DocumentsScreen(
                    documentRepository = container.documentRepository,
                    pageRepository = container.documentPageRepository,
                    storageAdapter = container.storageAdapter,
                    folderRepository = container.folderRepository,
                    groupRepository = container.documentGroupRepository,
                    preferencesRepository = container.userPreferencesRepository,
                    managementCoordinator = container.documentManagementCoordinator,
                    storageCoordinator = container.documentStorageCoordinator,
                    exportService = container.documentExportService,
                    onOpenDocumentDetail = { docId -> navController.navigate(DoxivaRoute.documentDetail(docId)) },
                    onOpenPdfTools = { docId -> navController.navigate(DoxivaRoute.pdfTools(docId)) },
                    onOpenSettings = { navController.navigate(DoxivaRoute.SETTINGS) }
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
                    groupRepository = container.documentGroupRepository,
                    metadataRepository = container.documentMetadataRepository,
                    reminderService = container.reminderService,
                    exportService = container.documentExportService,
                    storageAdapter = container.storageAdapter,
                    managementCoordinator = container.documentManagementCoordinator,
                    onBack = { navController.popBackStack() },
                    onOpenPdfTools = { id -> navController.navigate(DoxivaRoute.pdfTools(id)) }
                )
            }
            composable(DoxivaRoute.GROUPS) {
                GroupsScreen(
                    groupRepository = container.documentGroupRepository,
                    onOpenGroup = { groupId -> navController.navigate(DoxivaRoute.groupDetail(groupId)) }
                )
            }
            composable(
                route = DoxivaRoute.GROUP_DETAIL,
                arguments = listOf(navArgument("groupId") { type = NavType.StringType })
            ) { backStackEntry ->
                val rawGroupId = backStackEntry.arguments?.getString("groupId") ?: return@composable
                val groupId = Uri.decode(rawGroupId)
                GroupDetailScreen(
                    groupId = groupId,
                    groupRepository = container.documentGroupRepository,
                    documentRepository = container.documentRepository,
                    onBack = { navController.popBackStack() },
                    onOpenDocumentDetail = { docId -> navController.navigate(DoxivaRoute.documentDetail(docId)) }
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
