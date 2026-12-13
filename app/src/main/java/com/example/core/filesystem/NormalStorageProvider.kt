package com.example.core.filesystem

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import com.example.core.common.DirectoryListing
import com.example.core.common.FileEntry
import com.example.core.common.PathUtils
import com.example.core.common.PermissionLevel
import com.example.core.common.ProviderSource
import com.example.core.common.StorageOverview
import com.example.core.common.XplorError
import com.example.core.storage.SafGrantEntity
import com.example.core.storage.SafGrantRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class NormalStorageProvider(
    private val context: Context,
    private val safGrantRepository: SafGrantRepository
) {
    companion object {
        private const val BUFFER_SIZE = 64 * 1024
    }

    fun hasDirectStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    suspend fun hasSafGrantFor(path: String): Boolean = resolveSafGrant(path) != null

    suspend fun canAccessDirectlyOrSaf(path: String): PermissionLevel {
        val normalized = PathUtils.normalize(path)
        if (!PathUtils.isRestrictedAndroidPath(normalized) && hasDirectStoragePermission()) {
            val file = File(normalized)
            if (file.canRead() || !file.exists()) return PermissionLevel.NORMAL
        }
        // On Android 8-10, normal storage permission covers Android/data & Android/obb too
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && hasDirectStoragePermission()) {
            return PermissionLevel.NORMAL
        }
        if (resolveSafDocument(normalized) != null) {
            return PermissionLevel.SAF
        }
        return PermissionLevel.UNAVAILABLE
    }

    suspend fun list(path: String): DirectoryListing = withContext(Dispatchers.IO) {
        val normalized = PathUtils.normalize(path)
        if (!PathUtils.isWithinStorageBoundary(normalized)) {
            return@withContext DirectoryListing(
                path = normalized,
                entries = emptyList(),
                permissionLevel = PermissionLevel.UNAVAILABLE,
                providerSource = ProviderSource.NORMAL_FS,
                error = XplorError.pathOutsideBoundary(normalized)
            )
        }

        // 1. Check SAF tree first for restricted paths on Android 11+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && PathUtils.isRestrictedAndroidPath(normalized)) {
            val safDoc = resolveSafDocument(normalized)
            if (safDoc != null && safDoc.isDirectory) {
                val entries = safDoc.listFiles().mapNotNull { doc ->
                    val name = doc.name ?: return@mapNotNull null
                    FileEntry(
                        name = name,
                        path = PathUtils.join(normalized, name),
                        isDirectory = doc.isDirectory,
                        sizeBytes = if (doc.isDirectory) 0L else doc.length(),
                        lastModifiedMillis = doc.lastModified(),
                        providerSource = ProviderSource.SAF_TREE,
                        safUriString = doc.uri.toString()
                    )
                }
                return@withContext DirectoryListing(
                    path = normalized,
                    entries = entries,
                    permissionLevel = PermissionLevel.SAF,
                    providerSource = ProviderSource.SAF_TREE
                )
            }
            return@withContext DirectoryListing(
                path = normalized,
                entries = emptyList(),
                permissionLevel = PermissionLevel.UNAVAILABLE,
                providerSource = ProviderSource.NORMAL_FS,
                error = XplorError.permissionDenied(normalized, isRestricted = true)
            )
        }

        // 2. Normal java.io.File listing
        if (!hasDirectStoragePermission()) {
            val safDoc = resolveSafDocument(normalized)
            if (safDoc != null && safDoc.isDirectory) {
                val entries = safDoc.listFiles().mapNotNull { doc ->
                    val name = doc.name ?: return@mapNotNull null
                    FileEntry(
                        name = name,
                        path = PathUtils.join(normalized, name),
                        isDirectory = doc.isDirectory,
                        sizeBytes = if (doc.isDirectory) 0L else doc.length(),
                        lastModifiedMillis = doc.lastModified(),
                        providerSource = ProviderSource.SAF_TREE,
                        safUriString = doc.uri.toString()
                    )
                }
                return@withContext DirectoryListing(
                    path = normalized,
                    entries = entries,
                    permissionLevel = PermissionLevel.SAF,
                    providerSource = ProviderSource.SAF_TREE
                )
            }
            return@withContext DirectoryListing(
                path = normalized,
                entries = emptyList(),
                permissionLevel = PermissionLevel.UNAVAILABLE,
                providerSource = ProviderSource.NORMAL_FS,
                error = XplorError.permissionDenied(normalized, isRestricted = false)
            )
        }

        val dir = File(normalized)
        if (!dir.exists()) {
            return@withContext DirectoryListing(
                path = normalized,
                entries = emptyList(),
                permissionLevel = PermissionLevel.NORMAL,
                providerSource = ProviderSource.NORMAL_FS,
                error = XplorError.directoryNotFound(normalized)
            )
        }
        val children = dir.listFiles()
        if (children == null) {
            return@withContext DirectoryListing(
                path = normalized,
                entries = emptyList(),
                permissionLevel = PermissionLevel.UNAVAILABLE,
                providerSource = ProviderSource.NORMAL_FS,
                error = XplorError.permissionDenied(normalized, isRestricted = PathUtils.isRestrictedAndroidPath(normalized))
            )
        }
        val entries = children.map { file ->
            FileEntry(
                name = file.name,
                path = file.absolutePath,
                isDirectory = file.isDirectory,
                sizeBytes = if (file.isDirectory) 0L else file.length(),
                lastModifiedMillis = file.lastModified(),
                permissions = buildString {
                    append(if (file.isDirectory) 'd' else '-')
                    append(if (file.canRead()) 'r' else '-')
                    append(if (file.canWrite()) 'w' else '-')
                    append(if (file.canExecute()) 'x' else '-')
                },
                providerSource = ProviderSource.NORMAL_FS
            )
        }
        DirectoryListing(
            path = normalized,
            entries = entries,
            permissionLevel = PermissionLevel.NORMAL,
            providerSource = ProviderSource.NORMAL_FS
        )
    }

    suspend fun stat(path: String): FileEntry? = withContext(Dispatchers.IO) {
        val normalized = PathUtils.normalize(path)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && PathUtils.isRestrictedAndroidPath(normalized)) {
            val doc = resolveSafDocument(normalized) ?: return@withContext null
            return@withContext FileEntry(
                name = doc.name ?: PathUtils.nameOf(normalized),
                path = normalized,
                isDirectory = doc.isDirectory,
                sizeBytes = if (doc.isDirectory) 0L else doc.length(),
                lastModifiedMillis = doc.lastModified(),
                providerSource = ProviderSource.SAF_TREE,
                safUriString = doc.uri.toString()
            )
        }
        val file = File(normalized)
        if (!file.exists()) return@withContext null
        FileEntry(
            name = file.name,
            path = file.absolutePath,
            isDirectory = file.isDirectory,
            sizeBytes = if (file.isDirectory) 0L else file.length(),
            lastModifiedMillis = file.lastModified(),
            providerSource = ProviderSource.NORMAL_FS
        )
    }

    suspend fun createDirectory(path: String): Result<FileEntry> = withContext(Dispatchers.IO) {
        val normalized = PathUtils.normalize(path)
        val name = PathUtils.nameOf(normalized)
        if (!PathUtils.isValidFileName(name)) {
            return@withContext Result.failure(IllegalArgumentException(XplorError.invalidFilename(name).message))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && PathUtils.isRestrictedAndroidPath(normalized)) {
            val parentPath = PathUtils.parentOf(normalized) ?: return@withContext Result.failure(IOException("No parent"))
            val parentDoc = resolveSafDocument(parentPath) ?: return@withContext Result.failure(IOException("SAF access required"))
            val created = parentDoc.createDirectory(name) ?: return@withContext Result.failure(IOException("Failed to create folder via SAF"))
            return@withContext Result.success(
                FileEntry(
                    name = name,
                    path = normalized,
                    isDirectory = true,
                    sizeBytes = 0L,
                    lastModifiedMillis = created.lastModified(),
                    providerSource = ProviderSource.SAF_TREE,
                    safUriString = created.uri.toString()
                )
            )
        }
        val dir = File(normalized)
        if (dir.exists()) return@withContext Result.failure(IOException(XplorError.fileAlreadyExists(normalized).message))
        if (!dir.mkdirs()) return@withContext Result.failure(IOException("Could not create folder $normalized"))
        Result.success(
            FileEntry(
                name = dir.name,
                path = dir.absolutePath,
                isDirectory = true,
                sizeBytes = 0L,
                lastModifiedMillis = dir.lastModified(),
                providerSource = ProviderSource.NORMAL_FS
            )
        )
    }

    suspend fun createFile(path: String): Result<FileEntry> = withContext(Dispatchers.IO) {
        val normalized = PathUtils.normalize(path)
        val name = PathUtils.nameOf(normalized)
        if (!PathUtils.isValidFileName(name)) {
            return@withContext Result.failure(IllegalArgumentException(XplorError.invalidFilename(name).message))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && PathUtils.isRestrictedAndroidPath(normalized)) {
            val parentPath = PathUtils.parentOf(normalized) ?: return@withContext Result.failure(IOException("No parent"))
            val parentDoc = resolveSafDocument(parentPath) ?: return@withContext Result.failure(IOException("SAF access required"))
            val created = parentDoc.createFile("application/octet-stream", name)
                ?: return@withContext Result.failure(IOException("Failed to create file via SAF"))
            return@withContext Result.success(
                FileEntry(
                    name = name,
                    path = normalized,
                    isDirectory = false,
                    sizeBytes = 0L,
                    lastModifiedMillis = created.lastModified(),
                    providerSource = ProviderSource.SAF_TREE,
                    safUriString = created.uri.toString()
                )
            )
        }
        val file = File(normalized)
        if (file.exists()) return@withContext Result.failure(IOException(XplorError.fileAlreadyExists(normalized).message))
        file.parentFile?.mkdirs()
        if (!file.createNewFile()) return@withContext Result.failure(IOException("Could not create file $normalized"))
        Result.success(
            FileEntry(
                name = file.name,
                path = file.absolutePath,
                isDirectory = false,
                sizeBytes = 0L,
                lastModifiedMillis = file.lastModified(),
                providerSource = ProviderSource.NORMAL_FS
            )
        )
    }

    suspend fun delete(path: String): Result<Unit> = withContext(Dispatchers.IO) {
        val normalized = PathUtils.normalize(path)
        if (normalized == PathUtils.PRIMARY_STORAGE ||
            normalized == PathUtils.ANDROID_DIR ||
            normalized == PathUtils.ANDROID_DATA_DIR ||
            normalized == PathUtils.ANDROID_OBB_DIR
        ) {
            return@withContext Result.failure(SecurityException("Protected root folder cannot be deleted"))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && PathUtils.isRestrictedAndroidPath(normalized)) {
            val doc = resolveSafDocument(normalized) ?: return@withContext Result.failure(IOException("SAF document not found"))
            return@withContext if (doc.delete()) Result.success(Unit) else Result.failure(IOException("SAF delete failed"))
        }
        val file = File(normalized)
        if (!file.exists()) return@withContext Result.failure(IOException("Not found: $normalized"))
        val ok = if (file.isDirectory) file.deleteRecursively() else file.delete()
        if (ok) Result.success(Unit) else Result.failure(IOException("Failed to delete $normalized"))
    }

    suspend fun rename(source: String, destination: String): Result<FileEntry> = withContext(Dispatchers.IO) {
        val normSrc = PathUtils.normalize(source)
        val normDst = PathUtils.normalize(destination)
        val newName = PathUtils.nameOf(normDst)
        if (!PathUtils.isValidFileName(newName)) {
            return@withContext Result.failure(IllegalArgumentException(XplorError.invalidFilename(newName).message))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && PathUtils.isRestrictedAndroidPath(normSrc)) {
            val doc = resolveSafDocument(normSrc) ?: return@withContext Result.failure(IOException("SAF document not found"))
            if (!doc.renameTo(newName)) return@withContext Result.failure(IOException("SAF rename failed"))
            return@withContext Result.success(
                FileEntry(
                    name = newName,
                    path = normDst,
                    isDirectory = doc.isDirectory,
                    sizeBytes = doc.length(),
                    lastModifiedMillis = doc.lastModified(),
                    providerSource = ProviderSource.SAF_TREE,
                    safUriString = doc.uri.toString()
                )
            )
        }
        val srcFile = File(normSrc)
        val dstFile = File(normDst)
        if (dstFile.exists()) return@withContext Result.failure(IOException(XplorError.fileAlreadyExists(normDst).message))
        if (!srcFile.renameTo(dstFile)) return@withContext Result.failure(IOException("Rename failed"))
        Result.success(
            FileEntry(
                name = dstFile.name,
                path = dstFile.absolutePath,
                isDirectory = dstFile.isDirectory,
                sizeBytes = if (dstFile.isDirectory) 0L else dstFile.length(),
                lastModifiedMillis = dstFile.lastModified(),
                providerSource = ProviderSource.NORMAL_FS
            )
        )
    }

    suspend fun readToStream(
        source: String,
        output: OutputStream,
        onProgress: suspend (Long) -> Unit,
        checkControl: suspend () -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = PathUtils.normalize(source)
            val input: InputStream = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && PathUtils.isRestrictedAndroidPath(normalized)) {
                val doc = resolveSafDocument(normalized) ?: throw IOException("SAF document unavailable")
                context.contentResolver.openInputStream(doc.uri) ?: throw IOException("Unable to open SAF input stream")
            } else {
                FileInputStream(File(normalized))
            }
            input.use { stream ->
                val buf = ByteArray(BUFFER_SIZE)
                var total = 0L
                while (true) {
                    checkControl()
                    val read = stream.read(buf)
                    if (read <= 0) break
                    output.write(buf, 0, read)
                    total += read
                    onProgress(total)
                }
                output.flush()
            }
        }
    }

    suspend fun writeFromStream(
        destination: String,
        input: InputStream,
        onProgress: suspend (Long) -> Unit,
        checkControl: suspend () -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = PathUtils.normalize(destination)
            val output: OutputStream = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && PathUtils.isRestrictedAndroidPath(normalized)) {
                val existing = resolveSafDocument(normalized)
                val target = existing ?: run {
                    val parent = PathUtils.parentOf(normalized) ?: throw IOException("No parent directory")
                    val parentDoc = ensureSafDirectory(parent) ?: throw IOException("SAF access missing for $parent")
                    parentDoc.createFile("application/octet-stream", PathUtils.nameOf(normalized))
                        ?: throw IOException("Failed to create SAF file")
                }
                context.contentResolver.openOutputStream(target.uri, "wt")
                    ?: throw IOException("Unable to open SAF output stream")
            } else {
                val file = File(normalized)
                file.parentFile?.mkdirs()
                FileOutputStream(file)
            }
            output.use { out ->
                val buf = ByteArray(BUFFER_SIZE)
                var total = 0L
                while (true) {
                    checkControl()
                    val read = input.read(buf)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                    total += read
                    onProgress(total)
                }
                out.flush()
            }
        }
    }

    fun getStorageOverview(): StorageOverview {
        val root = Environment.getExternalStorageDirectory() ?: File(PathUtils.PRIMARY_STORAGE)
        return runCatching {
            val stat = StatFs(root.absolutePath)
            val total = stat.totalBytes
            val free = stat.availableBytes
            StorageOverview(
                totalBytes = total,
                freeBytes = free,
                usedBytes = (total - free).coerceAtLeast(0L),
                primaryRootPath = PathUtils.PRIMARY_STORAGE
            )
        }.getOrElse {
            StorageOverview(0L, 0L, 0L, PathUtils.PRIMARY_STORAGE)
        }
    }

    private suspend fun resolveSafGrant(path: String): SafGrantEntity? {
        val normalized = PathUtils.normalize(path)
        return safGrantRepository.getAll()
            .filter { PathUtils.isDescendantOrSelf(it.normalizedPath, normalized) }
            .maxByOrNull { it.normalizedPath.length }
    }

    private suspend fun resolveSafDocument(path: String): DocumentFile? {
        val normalized = PathUtils.normalize(path)
        val grant = resolveSafGrant(normalized) ?: return null
        val rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(grant.treeUri)) ?: return null
        if (!rootDoc.exists()) return null
        val rel = normalized.removePrefix(grant.normalizedPath).trimStart('/')
        if (rel.isEmpty()) return rootDoc
        var current: DocumentFile = rootDoc
        for (segment in rel.split('/')) {
            if (segment.isEmpty()) continue
            current = current.findFile(segment) ?: return null
        }
        return current
    }

    private suspend fun ensureSafDirectory(path: String): DocumentFile? {
        val normalized = PathUtils.normalize(path)
        val grant = resolveSafGrant(normalized) ?: return null
        val rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(grant.treeUri)) ?: return null
        val rel = normalized.removePrefix(grant.normalizedPath).trimStart('/')
        if (rel.isEmpty()) return rootDoc
        var current = rootDoc
        for (segment in rel.split('/')) {
            if (segment.isEmpty()) continue
            current = current.findFile(segment) ?: current.createDirectory(segment) ?: return null
        }
        return current
    }
}
