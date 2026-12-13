package com.example.feature.browser

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.FileEntry
import com.example.core.common.Formatters
import com.example.core.common.PathUtils
import com.example.core.common.PermissionLevel
import com.example.core.common.SortDirection
import com.example.core.common.SortOption
import com.example.core.common.ViewMode
import com.example.core.storage.BrowserUiPreferences
import com.example.feature.components.FileCategoryIcon
import com.example.feature.components.PermissionBadgePill
import com.example.ui.theme.CharcoalCard
import com.example.ui.theme.CharcoalElevated
import com.example.ui.theme.CharcoalOutline
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.StatusError
import com.example.ui.theme.VioletBright
import com.example.ui.theme.VioletPrimary

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BrowserScreen(
    uiState: BrowserUiState,
    prefs: BrowserUiPreferences,
    viewModel: BrowserViewModel,
    onNavigateBack: () -> Unit,
    onOpenAdbWizard: () -> Unit,
    onRequestSafTree: (String) -> Unit
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showSearch by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showFabMenu by remember { mutableStateOf(false) }

    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showNewFileDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<FileEntry?>(null) }
    var showBatchRenameDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var propertiesTarget by remember { mutableStateOf<FileEntry?>(null) }
    var showCreateArchiveDialog by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    val parentPath = PathUtils.parentOf(uiState.currentPath)
    BackHandler(enabled = uiState.selectedPaths.isNotEmpty() || parentPath != null) {
        when {
            uiState.selectedPaths.isNotEmpty() -> viewModel.clearSelection()
            parentPath != null -> viewModel.loadDirectory(parentPath)
        }
    }

    val displayedList = uiState.searchResults ?: uiState.displayedEntries

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            if (uiState.permissionLevel != PermissionLevel.UNAVAILABLE) {
                Box {
                    FloatingActionButton(
                        onClick = { showFabMenu = true },
                        containerColor = VioletPrimary,
                        modifier = Modifier.testTag("browser_fab")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "Create or paste")
                    }
                    DropdownMenu(expanded = showFabMenu, onDismissRequest = { showFabMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("New Folder") },
                            leadingIcon = { Icon(Icons.Filled.CreateNewFolder, null) },
                            onClick = {
                                showFabMenu = false
                                showNewFolderDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("New Empty File") },
                            leadingIcon = { Icon(Icons.Filled.NoteAdd, null) },
                            onClick = {
                                showFabMenu = false
                                showNewFileDialog = true
                            }
                        )
                        if (uiState.clipboard != null) {
                            DropdownMenuItem(
                                text = { Text("Paste ${uiState.clipboard.paths.size} item(s) here") },
                                leadingIcon = { Icon(Icons.Filled.ContentPaste, null) },
                                onClick = {
                                    showFabMenu = false
                                    viewModel.pasteClipboard()
                                }
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Top bar
            Surface(color = CharcoalElevated, tonalElevation = 2.dp) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                if (uiState.selectedPaths.isNotEmpty()) {
                                    viewModel.clearSelection()
                                } else if (parentPath != null) {
                                    viewModel.loadDirectory(parentPath)
                                } else {
                                    onNavigateBack()
                                }
                            },
                            modifier = Modifier.testTag("browser_back_button")
                        ) {
                            Icon(
                                imageVector = if (uiState.selectedPaths.isNotEmpty()) Icons.Filled.Close else Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back"
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (uiState.selectedPaths.isNotEmpty()) {
                                    "${uiState.selectedPaths.size} selected"
                                } else {
                                    PathUtils.nameOf(uiState.currentPath).ifEmpty { "Internal Storage" }
                                },
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            PermissionBadgePill(
                                level = uiState.permissionLevel,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }

                        IconButton(
                            onClick = { showSearch = !showSearch },
                            modifier = Modifier.testTag("browser_search_toggle")
                        ) {
                            Icon(Icons.Filled.Search, contentDescription = "Search")
                        }
                        IconButton(
                            onClick = { viewModel.toggleCurrentBookmark() },
                            modifier = Modifier.testTag("browser_bookmark_button")
                        ) {
                            Icon(
                                imageVector = if (uiState.isCurrentBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                contentDescription = "Toggle bookmark",
                                tint = if (uiState.isCurrentBookmarked) VioletBright else MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Box {
                            IconButton(
                                onClick = { showSortMenu = true },
                                modifier = Modifier.testTag("browser_sort_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "Sort")
                            }
                            DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                                SortOption.entries.forEach { opt ->
                                    DropdownMenuItem(
                                        text = {
                                            val active = prefs.sortOption == opt
                                            val arrow = if (active) {
                                                if (prefs.sortDirection == SortDirection.ASCENDING) " ↑" else " ↓"
                                            } else ""
                                            Text("${opt.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }}$arrow")
                                        },
                                        onClick = {
                                            showSortMenu = false
                                            val nextDir = if (prefs.sortOption == opt && prefs.sortDirection == SortDirection.ASCENDING) {
                                                SortDirection.DESCENDING
                                            } else {
                                                SortDirection.ASCENDING
                                            }
                                            viewModel.setSort(opt, nextDir)
                                        }
                                    )
                                }
                            }
                        }
                        Box {
                            IconButton(
                                onClick = { showMoreMenu = true },
                                modifier = Modifier.testTag("browser_more_button")
                            ) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "More options")
                            }
                            DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text(if (prefs.viewMode == ViewMode.LIST) "Switch to Grid view" else "Switch to List view") },
                                    leadingIcon = {
                                        Icon(
                                            if (prefs.viewMode == ViewMode.LIST) Icons.Filled.GridView else Icons.AutoMirrored.Filled.ViewList,
                                            null
                                        )
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        viewModel.setViewMode(if (prefs.viewMode == ViewMode.LIST) ViewMode.GRID else ViewMode.LIST)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(if (prefs.showHiddenFiles) "Hide dot files" else "Show hidden files") },
                                    onClick = {
                                        showMoreMenu = false
                                        viewModel.setShowHidden(!prefs.showHiddenFiles)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Select All") },
                                    leadingIcon = { Icon(Icons.Filled.SelectAll, null) },
                                    onClick = {
                                        showMoreMenu = false
                                        viewModel.selectAll()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Find Duplicates Here") },
                                    leadingIcon = { Icon(Icons.Filled.FileCopy, null) },
                                    onClick = {
                                        showMoreMenu = false
                                        viewModel.scanDuplicatesInCurrentFolder()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Refresh") },
                                    leadingIcon = { Icon(Icons.Filled.Refresh, null) },
                                    onClick = {
                                        showMoreMenu = false
                                        viewModel.loadDirectory(uiState.currentPath)
                                    }
                                )
                            }
                        }
                    }

                    // Breadcrumb navigation
                    val crumbs = PathUtils.breadcrumbs(uiState.currentPath)
                    LazyRow(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        items(crumbs.size) { index ->
                            val (label, path) = crumbs[index]
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { viewModel.loadDirectory(path) },
                                    color = if (index == crumbs.lastIndex) VioletPrimary.copy(alpha = 0.2f) else CharcoalCard
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (index == crumbs.lastIndex) VioletBright else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                                if (index < crumbs.lastIndex) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    AnimatedVisibility(visible = showSearch) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = uiState.searchQuery,
                                onValueChange = viewModel::updateSearchQuery,
                                placeholder = { Text("Filter or deep search...") },
                                singleLine = true,
                                modifier = Modifier.weight(1f).testTag("browser_search_input")
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = viewModel::runDeepSearch,
                                enabled = uiState.searchQuery.isNotBlank() && !uiState.isSearchingDeep
                            ) {
                                Text(if (uiState.isSearchingDeep) "..." else "Deep")
                            }
                        }
                    }
                }
            }

            // Clipboard banner
            AnimatedVisibility(visible = uiState.clipboard != null) {
                val clip = uiState.clipboard
                if (clip != null) {
                    Surface(color = VioletPrimary.copy(alpha = 0.16f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${if (clip.isCut) "Cut" else "Copied"} ${clip.paths.size} item(s) ready",
                                style = MaterialTheme.typography.bodySmall,
                                color = VioletBright
                            )
                            Row {
                                TextButton(onClick = { viewModel.pasteClipboard() }) {
                                    Text("Paste Here")
                                }
                            }
                        }
                    }
                }
            }

            // Selection action bar
            AnimatedVisibility(visible = uiState.selectedPaths.isNotEmpty()) {
                val selectedEntries = uiState.rawEntries.filter { it.path in uiState.selectedPaths }
                Surface(color = CharcoalCard, border = BorderStroke(1.dp, CharcoalOutline)) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        item {
                            IconButton(onClick = { viewModel.copySelected(isCut = false) }, modifier = Modifier.testTag("action_copy")) {
                                Icon(Icons.Filled.ContentCopy, "Copy")
                            }
                        }
                        item {
                            IconButton(onClick = { viewModel.copySelected(isCut = true) }, modifier = Modifier.testTag("action_cut")) {
                                Icon(Icons.Filled.ContentCut, "Cut")
                            }
                        }
                        item {
                            IconButton(onClick = { showCreateArchiveDialog = true }, modifier = Modifier.testTag("action_compress")) {
                                Icon(Icons.Filled.Archive, "Compress")
                            }
                        }
                        item {
                            IconButton(
                                onClick = {
                                    if (selectedEntries.size == 1) {
                                        renameTarget = selectedEntries.first()
                                    } else {
                                        showBatchRenameDialog = true
                                    }
                                },
                                modifier = Modifier.testTag("action_rename")
                            ) {
                                Icon(Icons.Filled.DriveFileRenameOutline, "Rename")
                            }
                        }
                        if (selectedEntries.size == 2 && selectedEntries.all { !it.isDirectory }) {
                            item {
                                IconButton(onClick = { viewModel.compareSelectedTwoFiles() }, modifier = Modifier.testTag("action_compare")) {
                                    Icon(Icons.AutoMirrored.Filled.CompareArrows, "Compare files")
                                }
                            }
                        }
                        if (selectedEntries.size == 1) {
                            item {
                                IconButton(onClick = { propertiesTarget = selectedEntries.first() }, modifier = Modifier.testTag("action_properties")) {
                                    Icon(Icons.Filled.Info, "Properties")
                                }
                            }
                            if (!selectedEntries.first().isDirectory) {
                                item {
                                    IconButton(
                                        onClick = {
                                            viewModel.shareSelected { intent -> context.startActivity(intent) }
                                        },
                                        modifier = Modifier.testTag("action_share")
                                    ) {
                                        Icon(Icons.Filled.Share, "Share")
                                    }
                                }
                            }
                        }
                        item {
                            IconButton(onClick = { showDeleteConfirm = true }, modifier = Modifier.testTag("action_delete")) {
                                Icon(Icons.Filled.Delete, "Delete", tint = StatusError)
                            }
                        }
                    }
                }
            }

            // Main body
            when {
                uiState.isLoading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = VioletPrimary)
                    }
                }
                uiState.error != null && uiState.permissionLevel == PermissionLevel.UNAVAILABLE -> {
                    RestrictedAccessView(
                        path = uiState.currentPath,
                        errorTitle = uiState.error.title,
                        errorMessage = uiState.error.message,
                        suggestedAction = uiState.error.suggestedAction,
                        isRestricted = PathUtils.isRestrictedAndroidPath(uiState.currentPath),
                        onOpenAdbWizard = onOpenAdbWizard,
                        onRequestSafTree = { onRequestSafTree(uiState.currentPath) },
                        onRetry = { viewModel.loadDirectory(uiState.currentPath) }
                    )
                }
                displayedList.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Image(
                                painter = painterResource(id = R.drawable.img_empty_vault),
                                contentDescription = "Empty directory",
                                modifier = Modifier.size(160.dp).clip(MaterialTheme.shapes.large),
                                contentScale = ContentScale.Crop
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text("This folder is empty", style = MaterialTheme.typography.titleLarge)
                            Text(
                                text = "Use + to create a folder, file, or paste items.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                prefs.viewMode == ViewMode.GRID -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 148.dp),
                        contentPadding = PaddingValues(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(displayedList, key = { it.path }) { entry ->
                            val isSelected = entry.path in uiState.selectedPaths
                            FileGridItem(
                                entry = entry,
                                isSelected = isSelected,
                                onClick = {
                                    if (uiState.selectedPaths.isNotEmpty()) {
                                        viewModel.toggleSelection(entry.path)
                                    } else if (entry.isDirectory) {
                                        viewModel.loadDirectory(entry.path)
                                    } else {
                                        viewModel.openOrInspectFile(entry) { intent: Intent ->
                                            context.startActivity(intent)
                                        }
                                    }
                                },
                                onLongClick = { viewModel.toggleSelection(entry.path) }
                            )
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(displayedList, key = { it.path }) { entry ->
                            val isSelected = entry.path in uiState.selectedPaths
                            FileListItem(
                                entry = entry,
                                isSelected = isSelected,
                                onClick = {
                                    if (uiState.selectedPaths.isNotEmpty()) {
                                        viewModel.toggleSelection(entry.path)
                                    } else if (entry.isDirectory) {
                                        viewModel.loadDirectory(entry.path)
                                    } else {
                                        viewModel.openOrInspectFile(entry) { intent: Intent ->
                                            context.startActivity(intent)
                                        }
                                    }
                                },
                                onLongClick = { viewModel.toggleSelection(entry.path) },
                                onPropertiesClick = { propertiesTarget = entry }
                            )
                        }
                        if (uiState.hasMoreItems && uiState.searchResults == null) {
                            item {
                                Box(modifier = Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                                    OutlinedButton(onClick = { viewModel.loadMoreEntries() }) {
                                        Text("Load more (${uiState.displayedEntries.size} / ${uiState.totalItemCount})")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Dialogs & Sheets
    if (showNewFolderDialog) {
        SingleNameDialog(
            title = "Create Folder",
            label = "Folder name",
            initialValue = "",
            confirmLabel = "Create",
            onDismiss = { showNewFolderDialog = false },
            onConfirm = {
                showNewFolderDialog = false
                viewModel.createDirectory(it)
            }
        )
    }
    if (showNewFileDialog) {
        SingleNameDialog(
            title = "Create Empty File",
            label = "File name",
            initialValue = "untitled.txt",
            confirmLabel = "Create",
            onDismiss = { showNewFileDialog = false },
            onConfirm = {
                showNewFileDialog = false
                viewModel.createEmptyFile(it)
            }
        )
    }
    renameTarget?.let { target ->
        SingleNameDialog(
            title = "Rename Item",
            label = "New name",
            initialValue = target.name,
            confirmLabel = "Rename",
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                renameTarget = null
                viewModel.renameItem(target.path, newName)
            }
        )
    }
    if (showBatchRenameDialog) {
        BatchRenameDialog(
            count = uiState.selectedPaths.size,
            onDismiss = { showBatchRenameDialog = false },
            onConfirm = { prefix, suffix ->
                showBatchRenameDialog = false
                viewModel.batchRenameSelected(prefix, suffix)
            }
        )
    }
    if (showDeleteConfirm) {
        DeleteConfirmDialog(
            paths = uiState.selectedPaths.toList(),
            onDismiss = { showDeleteConfirm = false },
            onConfirm = {
                showDeleteConfirm = false
                viewModel.deleteSelected()
            }
        )
    }
    propertiesTarget?.let { target ->
        PropertiesDialog(
            entry = target,
            folderStats = uiState.folderStats,
            isCalculatingStats = uiState.isCalculatingStats,
            onCalculateFolderSize = { viewModel.calculateFolderSize(target.path) },
            onDismiss = {
                propertiesTarget = null
                viewModel.clearFolderStats()
            }
        )
    }
    uiState.comparisonResult?.let { cmp ->
        FileComparisonDialog(
            result = cmp,
            onDismiss = { viewModel.clearComparison() }
        )
    }
    if (uiState.isScanningDuplicates || uiState.duplicateGroups != null) {
        DuplicateFinderDialog(
            isScanning = uiState.isScanningDuplicates,
            groups = uiState.duplicateGroups ?: emptyList(),
            onDismiss = { viewModel.clearDuplicates() }
        )
    }
    if (showCreateArchiveDialog) {
        CreateArchiveDialog(
            itemCount = uiState.selectedPaths.size,
            onDismiss = { showCreateArchiveDialog = false },
            onConfirm = { name, format, level, password ->
                showCreateArchiveDialog = false
                viewModel.createArchiveFromSelection(name, format, level, password)
            }
        )
    }
    uiState.archiveInspector?.let { insp ->
        ArchiveInspectorDialog(
            state = insp,
            currentDir = uiState.currentPath,
            onToggleEntry = viewModel::toggleArchiveEntrySelection,
            onReloadWithPassword = { pwd -> viewModel.inspectArchive(insp.archivePath, pwd) },
            onVerifyIntegrity = { pwd -> viewModel.verifyInspectedArchive(pwd) },
            onExtract = { dest, selectedOnly, pwd -> viewModel.extractInspectedArchive(dest, selectedOnly, pwd) },
            onDismiss = viewModel::closeArchiveInspector
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileListItem(
    entry: FileEntry,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onPropertiesClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(MaterialTheme.shapes.medium)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        color = if (isSelected) VioletPrimary.copy(alpha = 0.2f) else CharcoalCard,
        border = BorderStroke(1.dp, if (isSelected) VioletPrimary else CharcoalOutline)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FileCategoryIcon(category = entry.category, isDirectory = entry.isDirectory)
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = buildString {
                    append(if (entry.isDirectory) "Folder" else Formatters.bytes(entry.sizeBytes))
                    if (entry.lastModifiedMillis > 0) {
                        append(" · ")
                        append(Formatters.dateTime(entry.lastModifiedMillis))
                    }
                    if (entry.permissions.isNotEmpty()) {
                        append(" · ")
                        append(entry.permissions)
                    }
                }
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isSelected) {
                Icon(Icons.Filled.CheckCircle, contentDescription = "Selected", tint = VioletBright)
            } else {
                IconButton(onClick = onPropertiesClick) {
                    Icon(Icons.Filled.Info, contentDescription = "Properties", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileGridItem(
    entry: FileEntry,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(MaterialTheme.shapes.medium)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        color = if (isSelected) VioletPrimary.copy(alpha = 0.2f) else CharcoalCard,
        border = BorderStroke(1.dp, if (isSelected) VioletPrimary else CharcoalOutline)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            FileCategoryIcon(category = entry.category, isDirectory = entry.isDirectory)
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = entry.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (entry.isDirectory) "Folder" else Formatters.bytes(entry.sizeBytes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun RestrictedAccessView(
    path: String,
    errorTitle: String,
    errorMessage: String,
    suggestedAction: String,
    isRestricted: Boolean,
    onOpenAdbWizard: () -> Unit,
    onRequestSafTree: () -> Unit,
    onRetry: () -> Unit
) {
    Box(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = CharcoalCard),
            border = BorderStroke(1.dp, VioletPrimary.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_adb_bridge_hero),
                    contentDescription = "Restricted directory authorization",
                    modifier = Modifier.fillMaxWidth().height(120.dp).clip(MaterialTheme.shapes.medium),
                    contentScale = ContentScale.Crop
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(errorTitle, style = MaterialTheme.typography.headlineSmall)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = path,
                    style = MaterialTheme.typography.labelMedium,
                    color = CyanSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = suggestedAction,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(16.dp))
                if (isRestricted) {
                    Button(
                        onClick = onOpenAdbWizard,
                        modifier = Modifier.fillMaxWidth().testTag("restricted_launch_adb_wizard")
                    ) {
                        Icon(Icons.Filled.LockOpen, null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Connect Built-in ADB Bridge")
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onRequestSafTree,
                        modifier = Modifier.fillMaxWidth().testTag("restricted_grant_saf_button")
                    ) {
                        Icon(Icons.Filled.FolderOpen, null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Try Android SAF Folder Picker")
                    }
                } else {
                    Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                        Text("Retry")
                    }
                }
            }
        }
    }
}
