package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.core.common.PathUtils
import com.example.core.transfer.TransferStatus
import com.example.feature.adb.AdbSettingsScreen
import com.example.feature.adb.AdbViewModel
import com.example.feature.adb.AdbWizardSheet
import com.example.feature.bookmarks.BookmarksScreen
import com.example.feature.bookmarks.BookmarksViewModel
import com.example.feature.browser.BrowserScreen
import com.example.feature.browser.BrowserViewModel
import com.example.feature.browser.HomeScreen
import com.example.feature.transfers.TransfersScreen
import com.example.feature.transfers.TransfersViewModel
import com.example.navigation.AdbSettingsRoute
import com.example.navigation.BookmarksRoute
import com.example.navigation.BrowserRoute
import com.example.navigation.HomeRoute
import com.example.navigation.TransfersRoute
import com.example.ui.theme.XplorTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as XplorApplication
        setContent {
            XplorTheme {
                XplorAppShell(container = app.container)
            }
        }
    }
}

@Composable
private fun XplorAppShell(container: XplorContainer) {
    val context = LocalContext.current
    val application = context.applicationContext as XplorApplication

    val factory = remember(container) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return when (modelClass) {
                    BrowserViewModel::class.java -> BrowserViewModel(application, container) as T
                    AdbViewModel::class.java -> AdbViewModel(application, container) as T
                    TransfersViewModel::class.java -> TransfersViewModel(application, container) as T
                    BookmarksViewModel::class.java -> BookmarksViewModel(application, container) as T
                    else -> throw IllegalArgumentException("Unknown ViewModel: $modelClass")
                }
            }
        }
    }

    val browserViewModel: BrowserViewModel = viewModel(factory = factory)
    val adbViewModel: AdbViewModel = viewModel(factory = factory)
    val transfersViewModel: TransfersViewModel = viewModel(factory = factory)
    val bookmarksViewModel: BookmarksViewModel = viewModel(factory = factory)

    val browserState by browserViewModel.state.collectAsStateWithLifecycle()
    val browserPrefs by browserViewModel.uiPreferences.collectAsStateWithLifecycle()
    val recentFiles by browserViewModel.recentFiles.collectAsStateWithLifecycle()

    val adbStatus by adbViewModel.status.collectAsStateWithLifecycle()
    val adbUiState by adbViewModel.uiState.collectAsStateWithLifecycle()
    val adbMeta by adbViewModel.metadata.collectAsStateWithLifecycle()
    val adbLogs by adbViewModel.logs.collectAsStateWithLifecycle()

    val transferTasks by transfersViewModel.activeTasks.collectAsStateWithLifecycle()
    val activeConflict by transfersViewModel.activeConflict.collectAsStateWithLifecycle()
    val transferHistory by transfersViewModel.history.collectAsStateWithLifecycle()

    val bookmarks by bookmarksViewModel.bookmarks.collectAsStateWithLifecycle()
    val bookmarksRecent by bookmarksViewModel.recentFiles.collectAsStateWithLifecycle()

    var showAdbWizard by remember { mutableStateOf(false) }
    var pendingSafTargetPath by remember { mutableStateOf(PathUtils.ANDROID_DATA_DIR) }

    // Notification permission request on Android 13+
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* handled gracefully */ }

    // Legacy storage permission request on Android 8-10
    val legacyStorageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        browserViewModel.refreshOverview()
    }

    // All Files Access settings launcher on Android 11+
    val allFilesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        browserViewModel.refreshOverview()
    }

    // SAF directory tree launcher
    val safTreeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            browserViewModel.saveSafTreeGrant(pendingSafTargetPath, uri)
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val requestStoragePermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            runCatching { allFilesLauncher.launch(intent) }.onFailure {
                allFilesLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            legacyStorageLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                )
            )
        }
    }

    val launchSafTree: (String) -> Unit = { targetPath ->
        pendingSafTargetPath = PathUtils.normalize(targetPath)
        val initialUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val encodedRel = (PathUtils.relativePathForSaf(pendingSafTargetPath) ?: "Android/data")
                .replace("/", "%2F")
            DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "primary:$encodedRel"
            )
        } else null
        runCatching {
            safTreeLauncher.launch(initialUri)
        }.onFailure {
            safTreeLauncher.launch(null)
        }
    }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination

    val activeTransferCount = transferTasks.count {
        it.status == TransferStatus.RUNNING ||
            it.status == TransferStatus.QUEUED ||
            it.status == TransferStatus.AWAITING_CONFLICT
    }

    val navigateToPath: (String, Boolean) -> Unit = { path, archivesOnly ->
        browserViewModel.loadDirectory(path, archivesOnly)
        navController.navigate(BrowserRoute(path)) {
            launchSingleTop = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        NavigationBarItem(
                            selected = currentDest?.hasRoute<HomeRoute>() == true,
                            onClick = { navController.navigate(HomeRoute) { launchSingleTop = true } },
                            icon = { Icon(Icons.Filled.Home, contentDescription = "Home") },
                            label = { Text("Home") },
                            modifier = Modifier.testTag("nav_home")
                        )
                        NavigationBarItem(
                            selected = currentDest?.hasRoute<BrowserRoute>() == true,
                            onClick = { navigateToPath(browserState.currentPath, false) },
                            icon = { Icon(Icons.Filled.Folder, contentDescription = "Files") },
                            label = { Text("Files") },
                            modifier = Modifier.testTag("nav_files")
                        )
                        NavigationBarItem(
                            selected = currentDest?.hasRoute<TransfersRoute>() == true,
                            onClick = { navController.navigate(TransfersRoute) { launchSingleTop = true } },
                            icon = {
                                BadgedBox(badge = { if (activeTransferCount > 0) Badge { Text("$activeTransferCount") } }) {
                                    Icon(Icons.Filled.SwapVert, contentDescription = "Transfers")
                                }
                            },
                            label = { Text("Queue") },
                            modifier = Modifier.testTag("nav_transfers")
                        )
                        NavigationBarItem(
                            selected = currentDest?.hasRoute<BookmarksRoute>() == true,
                            onClick = { navController.navigate(BookmarksRoute) { launchSingleTop = true } },
                            icon = { Icon(Icons.Filled.Bookmarks, contentDescription = "Bookmarks") },
                            label = { Text("Pins") },
                            modifier = Modifier.testTag("nav_bookmarks")
                        )
                        NavigationBarItem(
                            selected = currentDest?.hasRoute<AdbSettingsRoute>() == true,
                            onClick = { navController.navigate(AdbSettingsRoute) { launchSingleTop = true } },
                            icon = { Icon(Icons.Filled.Terminal, contentDescription = "ADB Bridge") },
                            label = { Text("ADB") },
                            modifier = Modifier.testTag("nav_adb")
                        )
                    }
                }
            }
        ) { innerPadding ->
            Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                if (useRail) {
                    NavigationRail {
                        NavigationRailItem(
                            selected = currentDest?.hasRoute<HomeRoute>() == true,
                            onClick = { navController.navigate(HomeRoute) { launchSingleTop = true } },
                            icon = { Icon(Icons.Filled.Home, contentDescription = "Home") },
                            label = { Text("Home") }
                        )
                        NavigationRailItem(
                            selected = currentDest?.hasRoute<BrowserRoute>() == true,
                            onClick = { navigateToPath(browserState.currentPath, false) },
                            icon = { Icon(Icons.Filled.Folder, contentDescription = "Files") },
                            label = { Text("Files") }
                        )
                        NavigationRailItem(
                            selected = currentDest?.hasRoute<TransfersRoute>() == true,
                            onClick = { navController.navigate(TransfersRoute) { launchSingleTop = true } },
                            icon = {
                                BadgedBox(badge = { if (activeTransferCount > 0) Badge { Text("$activeTransferCount") } }) {
                                    Icon(Icons.Filled.SwapVert, contentDescription = "Transfers")
                                }
                            },
                            label = { Text("Queue") }
                        )
                        NavigationRailItem(
                            selected = currentDest?.hasRoute<BookmarksRoute>() == true,
                            onClick = { navController.navigate(BookmarksRoute) { launchSingleTop = true } },
                            icon = { Icon(Icons.Filled.Bookmarks, contentDescription = "Bookmarks") },
                            label = { Text("Pins") }
                        )
                        NavigationRailItem(
                            selected = currentDest?.hasRoute<AdbSettingsRoute>() == true,
                            onClick = { navController.navigate(AdbSettingsRoute) { launchSingleTop = true } },
                            icon = { Icon(Icons.Filled.Terminal, contentDescription = "ADB Bridge") },
                            label = { Text("ADB") }
                        )
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = HomeRoute,
                    modifier = Modifier.weight(1f).fillMaxSize()
                ) {
                    composable<HomeRoute> {
                        HomeScreen(
                            storageOverview = browserState.storageOverview,
                            hasNormalPermission = browserState.hasNormalStoragePermission,
                            adbStatus = adbStatus,
                            quickAccess = browserViewModel.quickAccessLocations,
                            recentFiles = recentFiles,
                            onRequestStoragePermission = requestStoragePermission,
                            onOpenPath = navigateToPath,
                            onOpenBookmarksTab = {
                                navController.navigate(BookmarksRoute) { launchSingleTop = true }
                            },
                            onOpenAdbWizard = { showAdbWizard = true },
                            onOpenAdbSettings = {
                                navController.navigate(AdbSettingsRoute) { launchSingleTop = true }
                            }
                        )
                    }
                    composable<BrowserRoute> { entry ->
                        val route = entry.toRoute<BrowserRoute>()
                        LaunchedEffect(route.path) {
                            if (browserState.currentPath != PathUtils.normalize(route.path)) {
                                browserViewModel.loadDirectory(route.path)
                            }
                        }
                        BrowserScreen(
                            uiState = browserState,
                            prefs = browserPrefs,
                            viewModel = browserViewModel,
                            onNavigateBack = { navController.popBackStack() },
                            onOpenAdbWizard = { showAdbWizard = true },
                            onRequestSafTree = launchSafTree
                        )
                    }
                    composable<TransfersRoute> {
                        TransfersScreen(
                            activeTasks = transferTasks,
                            history = transferHistory,
                            activeConflict = activeConflict,
                            viewModel = transfersViewModel
                        )
                    }
                    composable<BookmarksRoute> {
                        BookmarksScreen(
                            bookmarks = bookmarks,
                            recentFiles = bookmarksRecent,
                            viewModel = bookmarksViewModel,
                            onOpenPath = { path -> navigateToPath(path, false) }
                        )
                    }
                    composable<AdbSettingsRoute> {
                        AdbSettingsScreen(
                            status = adbStatus,
                            uiState = adbUiState,
                            metadata = adbMeta,
                            logs = adbLogs,
                            viewModel = adbViewModel,
                            onOpenWizard = { showAdbWizard = true }
                        )
                    }
                }
            }
        }
    }

    if (showAdbWizard) {
        AdbWizardSheet(
            status = adbStatus,
            uiState = adbUiState,
            viewModel = adbViewModel,
            onDismiss = { showAdbWizard = false }
        )
    }
}
