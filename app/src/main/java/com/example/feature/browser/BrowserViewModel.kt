package com.example.feature.browser

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.XplorContainer
import com.example.core.adb.AdbStatusSnapshot
import com.example.core.archive.ArchiveCompressionLevel
import com.example.core.archive.ArchiveEntryItem
import com.example.core.archive.ArchiveFormat
import com.example.core.archive.ArchiveVerificationResult
import com.example.core.common.DuplicateGroup
import com.example.core.common.FileCategory
import com.example.core.common.FileComparisonResult
import com.example.core.common.FileEntry
import com.example.core.common.FolderStats
import com.example.core.common.PathUtils
import com.example.core.common.PermissionLevel
import com.example.core.common.QuickAccessId
import com.example.core.common.QuickAccessLocation
import com.example.core.common.SortDirection
import com.example.core.common.SortOption
import com.example.core.common.StorageOverview
import com.example.core.common.ViewMode
import com.example.core.common.XplorError
import com.example.core.storage.BookmarkEntity
import com.example.core.storage.BrowserUiPreferences
import com.example.core.storage.RecentFileEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ClipboardState(
    val paths: List<String>,
    val isCut: Boolean
)

data class ArchiveInspectorState(
    val archivePath: String,
    val format: ArchiveFormat,
    val entries: List<ArchiveEntryItem> = emptyList(),
    val selectedEntries: Set<String> = emptySet(),
    val isLoading: Boolean = false,
    val error: String? = null,
    val needsPassword: Boolean = false,
    val verification: ArchiveVerificationResult? = null
)

data class BrowserUiState(
    val currentPath: String = PathUtils.PRIMARY_STORAGE,
    val rawEntries: List<FileEntry> = emptyList(),
    val displayedEntries: List<FileEntry> = emptyList(),
    val visibleLimit: Int = 150,
    val hasMoreItems: Boolean = false,
    val totalItemCount: Int = 0,
    val permissionLevel: PermissionLevel = PermissionLevel.UNAVAILABLE,
    val isLoading: Boolean = false,
    val error: XplorError? = null,
    val searchQuery: String = "",
    val isSearchingDeep: Boolean = false,
    val searchResults: List<FileEntry>? = null,
    val selectedPaths: Set<String> = emptySet(),
    val clipboard: ClipboardState? = null,
    val storageOverview: StorageOverview = StorageOverview(0L, 0L, 0L, PathUtils.PRIMARY_STORAGE),
    val hasNormalStoragePermission: Boolean = false,
    val isCurrentBookmarked: Boolean = false,
    val snackbarMessage: String? = null,
    val folderStats: FolderStats? = null,
    val isCalculatingStats: Boolean = false,
    val comparisonResult: FileComparisonResult? = null,
    val duplicateGroups: List<DuplicateGroup>? = null,
    val isScanningDuplicates: Boolean = false,
    val archiveInspector: ArchiveInspectorState? = null,
    val showArchivesFilterOnly: Boolean = false
)

class BrowserViewModel(
    application: Application,
    private val container: XplorContainer
) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(BrowserUiState())
    val state: StateFlow<BrowserUiState> = _state.asStateFlow()

    val uiPreferences: StateFlow<BrowserUiPreferences> = container.preferences.browserPreferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BrowserUiPreferences())

    val adbStatus: StateFlow<AdbStatusSnapshot> = container.adbEngine.status
    val bookmarks: StateFlow<List<BookmarkEntity>> = container.bookmarkRepository.bookmarks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val recentFiles: StateFlow<List<RecentFileEntity>> = container.recentFileRepository.recentFiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val quickAccessLocations: List<QuickAccessLocation> = listOf(
        QuickAccessLocation(
            QuickAccessId.INTERNAL_STORAGE,
            "Internal Storage",
            "/storage/emulated/0",
            PathUtils.PRIMARY_STORAGE
        ),
        QuickAccessLocation(
            QuickAccessId.ANDROID_ROOT,
            "Android",
            "App data, OBB & media",
            PathUtils.ANDROID_DIR
        ),
        QuickAccessLocation(
            QuickAccessId.ANDROID_DATA,
            "Android/data",
            "Restricted app data",
            PathUtils.ANDROID_DATA_DIR,
            isRestricted = true
        ),
        QuickAccessLocation(
            QuickAccessId.ANDROID_OBB,
            "Android/obb",
            "Restricted game OBBs",
            PathUtils.ANDROID_OBB_DIR,
            isRestricted = true
        ),
        QuickAccessLocation(
            QuickAccessId.DOWNLOADS,
            "Downloads",
            "Downloaded files & APKs",
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
        ),
        QuickAccessLocation(
            QuickAccessId.DOCUMENTS,
            "Documents",
            "PDFs, notes & configs",
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS).absolutePath
        ),
        QuickAccessLocation(
            QuickAccessId.PICTURES,
            "Pictures",
            "Screenshots & photos",
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES).absolutePath
        ),
        QuickAccessLocation(
            QuickAccessId.VIDEOS,
            "Videos",
            "Movies & captures",
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES).absolutePath
        ),
        QuickAccessLocation(
            QuickAccessId.MUSIC,
            "Music",
            "Audio & recordings",
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC).absolutePath
        ),
        QuickAccessLocation(
            QuickAccessId.ARCHIVES,
            "Archives",
            "ZIP, 7Z, TAR & GZ",
            PathUtils.PRIMARY_STORAGE
        ),
        QuickAccessLocation(
            QuickAccessId.RECENT_FILES,
            "Recent Files",
            "Recently opened items",
            PathUtils.PRIMARY_STORAGE
        ),
        QuickAccessLocation(
            QuickAccessId.BOOKMARKS,
            "Bookmarks",
            "Pinned directories",
            PathUtils.PRIMARY_STORAGE
        )
    )

    init {
        refreshOverview()
        viewModelScope.launch {
            combine(
                uiPreferences,
                _state,
                bookmarks
            ) { prefs, st, bms ->
                Triple(prefs, st.rawEntries, bms.any { it.path == st.currentPath })
            }.collect { (prefs, raw, bookmarked) ->
                val filtered = applyFilterAndSort(
                    entries = raw,
                    prefs = prefs,
                    query = _state.value.searchQuery,
                    archivesOnly = _state.value.showArchivesFilterOnly
                )
                val limit = _state.value.visibleLimit
                _state.update {
                    it.copy(
                        displayedEntries = filtered.take(limit),
                        totalItemCount = filtered.size,
                        hasMoreItems = filtered.size > limit,
                        isCurrentBookmarked = bookmarked
                    )
                }
            }
        }

        // Automatically refresh restricted directory if ADB becomes SHELL_READY while viewing it
        viewModelScope.launch {
            container.adbEngine.status.collect { adb ->
                val cur = _state.value.currentPath
                if (adb.isReadyForRestrictedFiles &&
                    PathUtils.isRestrictedAndroidPath(cur) &&
                    _state.value.permissionLevel == PermissionLevel.UNAVAILABLE
                ) {
                    loadDirectory(cur)
                }
            }
        }
    }

    fun refreshOverview() {
        viewModelScope.launch {
            val overview = container.unifiedStorageProvider.getStorageOverview()
            val hasPerm = container.normalStorageProvider.hasDirectStoragePermission()
            _state.update { it.copy(storageOverview = overview, hasNormalStoragePermission = hasPerm) }
        }
    }

    fun loadDirectory(path: String, archivesOnly: Boolean = false) {
        val normalized = PathUtils.normalize(path)
        _state.update {
            it.copy(
                currentPath = normalized,
                isLoading = true,
                error = null,
                selectedPaths = emptySet(),
                searchResults = null,
                searchQuery = "",
                visibleLimit = 150,
                showArchivesFilterOnly = archivesOnly
            )
        }
        viewModelScope.launch {
            val listing = container.unifiedStorageProvider.list(normalized)
            val prefs = uiPreferences.value
            val processed = applyFilterAndSort(listing.entries, prefs, "", archivesOnly)
            val limit = 150
            _state.update {
                it.copy(
                    currentPath = normalized,
                    rawEntries = listing.entries,
                    displayedEntries = processed.take(limit),
                    totalItemCount = processed.size,
                    hasMoreItems = processed.size > limit,
                    permissionLevel = listing.permissionLevel,
                    isLoading = false,
                    error = listing.error,
                    hasNormalStoragePermission = container.normalStorageProvider.hasDirectStoragePermission()
                )
            }
        }
    }

    fun loadMoreEntries() {
        _state.update { st ->
            val newLimit = st.visibleLimit + 150
            val filtered = applyFilterAndSort(st.rawEntries, uiPreferences.value, st.searchQuery, st.showArchivesFilterOnly)
            st.copy(
                visibleLimit = newLimit,
                displayedEntries = filtered.take(newLimit),
                hasMoreItems = filtered.size > newLimit
            )
        }
    }

    fun saveSafTreeGrant(path: String, uri: Uri) {
        viewModelScope.launch {
            val normalized = PathUtils.normalize(path)
            container.safGrantRepository.saveGrant(normalized, uri.toString())
            _state.update { it.copy(snackbarMessage = "Saved SAF folder permission for ${PathUtils.nameOf(normalized)}") }
            loadDirectory(normalized)
        }
    }

    fun updateSearchQuery(query: String) {
        _state.update { st ->
            val filtered = applyFilterAndSort(st.rawEntries, uiPreferences.value, query, st.showArchivesFilterOnly)
            st.copy(
                searchQuery = query,
                displayedEntries = filtered.take(st.visibleLimit),
                totalItemCount = filtered.size,
                hasMoreItems = filtered.size > st.visibleLimit,
                searchResults = if (query.isBlank()) null else st.searchResults
            )
        }
    }

    fun runDeepSearch() {
        val query = _state.value.searchQuery.trim()
        if (query.isEmpty()) return
        val dir = _state.value.currentPath
        _state.update { it.copy(isSearchingDeep = true) }
        viewModelScope.launch {
            val res = container.unifiedStorageProvider.search(dir, query)
            _state.update {
                it.copy(
                    isSearchingDeep = false,
                    searchResults = res.getOrNull(),
                    snackbarMessage = res.exceptionOrNull()?.message
                )
            }
        }
    }

    fun toggleSelection(path: String) {
        _state.update { st ->
            val next = if (path in st.selectedPaths) st.selectedPaths - path else st.selectedPaths + path
            st.copy(selectedPaths = next)
        }
    }

    fun selectAll() {
        _state.update { st ->
            val all = st.displayedEntries.map { it.path }.toSet()
            st.copy(selectedPaths = all)
        }
    }

    fun clearSelection() {
        _state.update { it.copy(selectedPaths = emptySet()) }
    }

    fun copySelected(isCut: Boolean) {
        val selected = _state.value.selectedPaths.toList()
        if (selected.isEmpty()) return
        _state.update {
            it.copy(
                clipboard = ClipboardState(selected, isCut),
                selectedPaths = emptySet(),
                snackbarMessage = "${if (isCut) "Cut" else "Copied"} ${selected.size} item(s). Navigate to destination and tap Paste."
            )
        }
    }

    fun pasteClipboard() {
        val clip = _state.value.clipboard ?: return
        val dest = _state.value.currentPath
        container.transferManager.enqueueCopyOrMove(clip.paths, dest, clip.isCut)
        _state.update {
            it.copy(
                clipboard = if (clip.isCut) null else it.clipboard,
                snackbarMessage = "Queued ${if (clip.isCut) "move" else "copy"} to ${PathUtils.nameOf(dest)}"
            )
        }
    }

    fun createDirectory(name: String) {
        val trimmed = name.trim()
        if (!PathUtils.isValidFileName(trimmed)) {
            _state.update { it.copy(snackbarMessage = XplorError.invalidFilename(name).message) }
            return
        }
        val target = PathUtils.join(_state.value.currentPath, trimmed)
        viewModelScope.launch {
            val res = container.unifiedStorageProvider.createDirectory(target)
            res.onSuccess {
                _state.update { it.copy(snackbarMessage = "Created folder \"$trimmed\"") }
                loadDirectory(_state.value.currentPath)
            }.onFailure { err ->
                _state.update { it.copy(snackbarMessage = err.message ?: "Failed to create folder") }
            }
        }
    }

    fun createEmptyFile(name: String) {
        val trimmed = name.trim()
        if (!PathUtils.isValidFileName(trimmed)) {
            _state.update { it.copy(snackbarMessage = XplorError.invalidFilename(name).message) }
            return
        }
        val target = PathUtils.join(_state.value.currentPath, trimmed)
        viewModelScope.launch {
            val res = container.unifiedStorageProvider.createFile(target)
            res.onSuccess {
                _state.update { it.copy(snackbarMessage = "Created file \"$trimmed\"") }
                loadDirectory(_state.value.currentPath)
            }.onFailure { err ->
                _state.update { it.copy(snackbarMessage = err.message ?: "Failed to create file") }
            }
        }
    }

    fun renameItem(sourcePath: String, newName: String) {
        val trimmed = newName.trim()
        if (!PathUtils.isValidFileName(trimmed)) {
            _state.update { it.copy(snackbarMessage = XplorError.invalidFilename(newName).message) }
            return
        }
        val parent = PathUtils.parentOf(sourcePath) ?: return
        val destination = PathUtils.join(parent, trimmed)
        viewModelScope.launch {
            val res = container.unifiedStorageProvider.rename(sourcePath, destination)
            res.onSuccess {
                _state.update { it.copy(snackbarMessage = "Renamed to \"$trimmed\"", selectedPaths = emptySet()) }
                loadDirectory(_state.value.currentPath)
            }.onFailure { err ->
                _state.update { it.copy(snackbarMessage = err.message ?: "Rename failed") }
            }
        }
    }

    fun batchRenameSelected(prefix: String, suffix: String) {
        val selected = _state.value.selectedPaths.toList()
        if (selected.isEmpty()) return
        viewModelScope.launch {
            var count = 0
            for (path in selected) {
                val oldName = PathUtils.nameOf(path)
                val dot = oldName.lastIndexOf('.')
                val stem = if (dot > 0) oldName.substring(0, dot) else oldName
                val ext = if (dot > 0) oldName.substring(dot) else ""
                val newName = "${prefix}${stem}${suffix}${ext}"
                if (PathUtils.isValidFileName(newName)) {
                    val parent = PathUtils.parentOf(path) ?: continue
                    val res = container.unifiedStorageProvider.rename(path, PathUtils.join(parent, newName))
                    if (res.isSuccess) count++
                }
            }
            _state.update {
                it.copy(
                    selectedPaths = emptySet(),
                    snackbarMessage = "Batch renamed $count of ${selected.size} item(s)"
                )
            }
            loadDirectory(_state.value.currentPath)
        }
    }

    fun deleteSelected() {
        val paths = _state.value.selectedPaths.toList()
        if (paths.isEmpty()) return
        container.transferManager.enqueueDelete(paths)
        _state.update {
            it.copy(
                selectedPaths = emptySet(),
                snackbarMessage = "Queued deletion of ${paths.size} item(s)"
            )
        }
        viewModelScope.launch {
            kotlinx.coroutines.delay(500)
            loadDirectory(_state.value.currentPath)
        }
    }

    fun openOrInspectFile(entry: FileEntry, onLaunchIntent: (Intent) -> Unit) {
        viewModelScope.launch {
            container.recentFileRepository.recordAccess(
                path = entry.path,
                name = entry.name,
                sizeBytes = entry.sizeBytes,
                isDirectory = entry.isDirectory,
                mimeType = entry.mimeType
            )
            if (entry.category == FileCategory.ARCHIVE) {
                inspectArchive(entry.path)
                return@launch
            }
            val staged = container.unifiedStorageProvider.materializeReadableTempFile(entry.path)
            staged.onSuccess { (file, _) ->
                val uri = FileProvider.getUriForFile(
                    getApplication(),
                    "${BuildConfig.APPLICATION_ID}.fileprovider",
                    file
                )
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, entry.mimeType)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                onLaunchIntent(Intent.createChooser(intent, "Open ${entry.name}"))
            }.onFailure { err ->
                _state.update { it.copy(snackbarMessage = err.message ?: "Unable to open file") }
            }
        }
    }

    fun shareSelected(onLaunchIntent: (Intent) -> Unit) {
        val first = _state.value.selectedPaths.firstOrNull() ?: return
        val entry = _state.value.rawEntries.firstOrNull { it.path == first } ?: return
        if (entry.isDirectory) {
            _state.update { it.copy(snackbarMessage = "Compress folder to ZIP/7Z before sharing") }
            return
        }
        viewModelScope.launch {
            val staged = container.unifiedStorageProvider.materializeReadableTempFile(entry.path)
            staged.onSuccess { (file, _) ->
                val uri = FileProvider.getUriForFile(
                    getApplication(),
                    "${BuildConfig.APPLICATION_ID}.fileprovider",
                    file
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = entry.mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                onLaunchIntent(Intent.createChooser(intent, "Share ${entry.name}"))
            }.onFailure { err ->
                _state.update { it.copy(snackbarMessage = err.message ?: "Unable to share file") }
            }
        }
    }

    fun calculateFolderSize(path: String) {
        _state.update { it.copy(isCalculatingStats = true, folderStats = null) }
        viewModelScope.launch {
            val res = container.unifiedStorageProvider.calculateFolderSize(path)
            _state.update {
                it.copy(
                    isCalculatingStats = false,
                    folderStats = res.getOrNull(),
                    snackbarMessage = res.exceptionOrNull()?.message
                )
            }
        }
    }

    fun clearFolderStats() {
        _state.update { it.copy(folderStats = null) }
    }

    fun compareSelectedTwoFiles() {
        val selected = _state.value.selectedPaths.toList()
        if (selected.size != 2) return
        viewModelScope.launch {
            val res = container.unifiedStorageProvider.compareFiles(selected[0], selected[1])
            _state.update {
                it.copy(
                    comparisonResult = res.getOrNull(),
                    snackbarMessage = res.exceptionOrNull()?.message
                )
            }
        }
    }

    fun clearComparison() {
        _state.update { it.copy(comparisonResult = null) }
    }

    fun scanDuplicatesInCurrentFolder() {
        val dir = _state.value.currentPath
        _state.update { it.copy(isScanningDuplicates = true, duplicateGroups = null) }
        viewModelScope.launch {
            val res = container.unifiedStorageProvider.findDuplicates(dir)
            _state.update {
                it.copy(
                    isScanningDuplicates = false,
                    duplicateGroups = res.getOrNull() ?: emptyList(),
                    snackbarMessage = res.exceptionOrNull()?.message
                )
            }
        }
    }

    fun clearDuplicates() {
        _state.update { it.copy(duplicateGroups = null) }
    }

    fun inspectArchive(archivePath: String, password: String? = null) {
        val format = container.archiveManager.detectFormat(PathUtils.nameOf(archivePath))
        _state.update {
            it.copy(
                archiveInspector = ArchiveInspectorState(
                    archivePath = archivePath,
                    format = format,
                    isLoading = true
                )
            )
        }
        viewModelScope.launch {
            val res = container.archiveManager.listContents(archivePath, password)
            res.onSuccess { entries ->
                _state.update {
                    it.copy(
                        archiveInspector = ArchiveInspectorState(
                            archivePath = archivePath,
                            format = format,
                            entries = entries,
                            isLoading = false,
                            needsPassword = entries.any { e -> e.isEncrypted } && password.isNullOrEmpty()
                        )
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        archiveInspector = ArchiveInspectorState(
                            archivePath = archivePath,
                            format = format,
                            isLoading = false,
                            error = err.message ?: "Unable to read archive",
                            needsPassword = err.message?.contains("password", ignoreCase = true) == true
                        )
                    )
                }
            }
        }
    }

    fun toggleArchiveEntrySelection(entryPath: String) {
        _state.update { st ->
            val insp = st.archiveInspector ?: return@update st
            val next = if (entryPath in insp.selectedEntries) insp.selectedEntries - entryPath else insp.selectedEntries + entryPath
            st.copy(archiveInspector = insp.copy(selectedEntries = next))
        }
    }

    fun verifyInspectedArchive(password: String? = null) {
        val insp = _state.value.archiveInspector ?: return
        _state.update { it.copy(archiveInspector = insp.copy(isLoading = true)) }
        viewModelScope.launch {
            val res = container.archiveManager.verifyIntegrity(insp.archivePath, password)
            _state.update { st ->
                val cur = st.archiveInspector ?: return@update st
                st.copy(
                    archiveInspector = cur.copy(
                        isLoading = false,
                        verification = res.getOrNull(),
                        error = res.exceptionOrNull()?.message
                    )
                )
            }
        }
    }

    fun extractInspectedArchive(destinationDir: String, selectedOnly: Boolean, password: String? = null) {
        val insp = _state.value.archiveInspector ?: return
        val selected = if (selectedOnly && insp.selectedEntries.isNotEmpty()) insp.selectedEntries else null
        container.transferManager.enqueueExtract(insp.archivePath, destinationDir, selected, password)
        _state.update {
            it.copy(
                archiveInspector = null,
                snackbarMessage = "Queued extraction to ${PathUtils.nameOf(destinationDir)}"
            )
        }
    }

    fun closeArchiveInspector() {
        _state.update { it.copy(archiveInspector = null) }
    }

    fun createArchiveFromSelection(
        archiveName: String,
        format: ArchiveFormat,
        level: ArchiveCompressionLevel,
        password: String?
    ) {
        val sources = _state.value.selectedPaths.toList()
        if (sources.isEmpty()) return
        val ext = if (format == ArchiveFormat.SEVEN_Z) ".7z" else ".zip"
        val cleanName = if (archiveName.endsWith(ext, ignoreCase = true)) archiveName else "$archiveName$ext"
        if (!PathUtils.isValidFileName(cleanName)) {
            _state.update { it.copy(snackbarMessage = XplorError.invalidFilename(cleanName).message) }
            return
        }
        val destPath = PathUtils.join(_state.value.currentPath, cleanName)
        container.transferManager.enqueueCompress(
            sources = sources,
            destinationArchivePath = destPath,
            format = format,
            level = level,
            password = password?.takeIf { it.isNotEmpty() }
        )
        _state.update {
            it.copy(
                selectedPaths = emptySet(),
                snackbarMessage = "Queued creation of $cleanName"
            )
        }
    }

    fun toggleCurrentBookmark() {
        val path = _state.value.currentPath
        val currently = _state.value.isCurrentBookmarked
        viewModelScope.launch {
            container.bookmarkRepository.toggleBookmark(
                path = path,
                title = PathUtils.nameOf(path).ifEmpty { "Internal Storage" },
                subtitle = path,
                currentlyBookmarked = currently
            )
            _state.update {
                it.copy(snackbarMessage = if (currently) "Bookmark removed" else "Bookmarked ${PathUtils.nameOf(path)}")
            }
        }
    }

    fun setViewMode(mode: ViewMode) {
        viewModelScope.launch { container.preferences.setViewMode(mode) }
    }

    fun setSort(option: SortOption, direction: SortDirection) {
        viewModelScope.launch { container.preferences.setSort(option, direction) }
    }

    fun setShowHidden(show: Boolean) {
        viewModelScope.launch { container.preferences.setShowHiddenFiles(show) }
    }

    fun consumeSnackbar() {
        _state.update { it.copy(snackbarMessage = null) }
    }

    private fun applyFilterAndSort(
        entries: List<FileEntry>,
        prefs: BrowserUiPreferences,
        query: String,
        archivesOnly: Boolean
    ): List<FileEntry> {
        val filtered = entries.filter { entry ->
            val hiddenOk = prefs.showHiddenFiles || !entry.isHidden
            val queryOk = query.isBlank() || entry.name.contains(query, ignoreCase = true)
            val archiveOk = !archivesOnly || entry.category == FileCategory.ARCHIVE || entry.isDirectory
            hiddenOk && queryOk && archiveOk
        }
        val comparator = Comparator<FileEntry> { a, b ->
            // Folders always precede files
            if (a.isDirectory != b.isDirectory) {
                return@Comparator if (a.isDirectory) -1 else 1
            }
            val raw = when (prefs.sortOption) {
                SortOption.NAME -> a.name.lowercase().compareTo(b.name.lowercase())
                SortOption.SIZE -> a.sizeBytes.compareTo(b.sizeBytes)
                SortOption.DATE_MODIFIED -> a.lastModifiedMillis.compareTo(b.lastModifiedMillis)
                SortOption.TYPE -> a.category.name.compareTo(b.category.name)
            }
            if (prefs.sortDirection == SortDirection.ASCENDING) raw else -raw
        }
        return filtered.sortedWith(comparator)
    }
}
