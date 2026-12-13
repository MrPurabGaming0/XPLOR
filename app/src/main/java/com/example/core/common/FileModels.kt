package com.example.core.common

enum class PermissionLevel {
    NORMAL,
    SAF,
    ADB,
    UNAVAILABLE
}

enum class ProviderSource {
    NORMAL_FS,
    SAF_TREE,
    ADB_SYNC,
    ADB_SHELL
}

enum class FileCategory {
    FOLDER,
    ARCHIVE,
    APK,
    IMAGE,
    VIDEO,
    AUDIO,
    DOCUMENT,
    CODE,
    BINARY,
    SYMLINK,
    OTHER
}

enum class SortOption {
    NAME,
    SIZE,
    DATE_MODIFIED,
    TYPE
}

enum class SortDirection {
    ASCENDING,
    DESCENDING
}

enum class ViewMode {
    LIST,
    GRID
}

enum class ConflictStrategy {
    ASK,
    SKIP,
    REPLACE,
    RENAME,
    CANCEL
}

data class FileEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val permissions: String = "",
    val isSymlink: Boolean = false,
    val symlinkTarget: String? = null,
    val isHidden: Boolean = name.startsWith("."),
    val mimeType: String = if (isDirectory) "inode/directory" else MimeTypes.fromFileName(name),
    val category: FileCategory = if (isSymlink) FileCategory.SYMLINK else if (isDirectory) FileCategory.FOLDER else MimeTypes.categoryFor(name),
    val providerSource: ProviderSource = ProviderSource.NORMAL_FS,
    val safUriString: String? = null,
    val childCount: Int? = null
)

data class DirectoryListing(
    val path: String,
    val entries: List<FileEntry>,
    val permissionLevel: PermissionLevel,
    val providerSource: ProviderSource,
    val error: XplorError? = null,
    val totalCount: Int = entries.size
)

data class FolderStats(
    val path: String,
    val totalSizeBytes: Long,
    val fileCount: Int,
    val directoryCount: Int
)

data class DuplicateGroup(
    val sizeBytes: Long,
    val sha256OrFingerprint: String,
    val files: List<FileEntry>
)

data class FileComparisonResult(
    val left: FileEntry,
    val right: FileEntry,
    val sameSize: Boolean,
    val sameChecksum: Boolean?,
    val leftSha256: String?,
    val rightSha256: String?,
    val sizeDeltaBytes: Long
)

data class StorageOverview(
    val totalBytes: Long,
    val freeBytes: Long,
    val usedBytes: Long,
    val primaryRootPath: String
)

enum class QuickAccessId {
    INTERNAL_STORAGE,
    ANDROID_ROOT,
    ANDROID_DATA,
    ANDROID_OBB,
    DOWNLOADS,
    DOCUMENTS,
    PICTURES,
    VIDEOS,
    MUSIC,
    ARCHIVES,
    RECENT_FILES,
    BOOKMARKS
}

data class QuickAccessLocation(
    val id: QuickAccessId,
    val title: String,
    val subtitle: String,
    val path: String,
    val isRestricted: Boolean = false
)
