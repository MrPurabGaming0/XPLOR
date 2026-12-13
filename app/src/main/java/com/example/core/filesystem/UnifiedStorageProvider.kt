package com.example.core.filesystem

import android.content.Context
import com.example.core.common.DirectoryListing
import com.example.core.common.DuplicateGroup
import com.example.core.common.FileComparisonResult
import com.example.core.common.FileEntry
import com.example.core.common.FolderStats
import com.example.core.common.PathUtils
import com.example.core.common.PermissionLevel
import com.example.core.common.ProviderSource
import com.example.core.common.StorageOverview
import com.example.core.common.XplorError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

class UnifiedStorageProvider(
    private val context: Context,
    private val normalProvider: NormalStorageProvider,
    private val adbProvider: AdbStorageProvider
) : FileSystemProvider {

    suspend fun resolvePermissionFor(path: String): PermissionLevel {
        val normalized = PathUtils.normalize(path)
        val normalLevel = normalProvider.canAccessDirectlyOrSaf(normalized)
        if (normalLevel != PermissionLevel.UNAVAILABLE) return normalLevel
        if (adbProvider.isReady()) return PermissionLevel.ADB
        return PermissionLevel.UNAVAILABLE
    }

    private suspend fun shouldUseAdb(path: String): Boolean {
        val normalized = PathUtils.normalize(path)
        val normalLevel = normalProvider.canAccessDirectlyOrSaf(normalized)
        if (normalLevel != PermissionLevel.UNAVAILABLE) return false
        return adbProvider.isReady()
    }

    override suspend fun list(path: String): DirectoryListing {
        val normalized = PathUtils.normalize(path)
        val normalLevel = normalProvider.canAccessDirectlyOrSaf(normalized)
        if (normalLevel != PermissionLevel.UNAVAILABLE) {
            return normalProvider.list(normalized)
        }
        if (adbProvider.isReady()) {
            return adbProvider.list(normalized)
        }
        return normalProvider.list(normalized)
    }

    override suspend fun stat(path: String): FileEntry? {
        val normalized = PathUtils.normalize(path)
        val normalLevel = normalProvider.canAccessDirectlyOrSaf(normalized)
        if (normalLevel != PermissionLevel.UNAVAILABLE) {
            normalProvider.stat(normalized)?.let { return it }
        }
        if (adbProvider.isReady()) {
            return adbProvider.stat(normalized)
        }
        return null
    }

    override suspend fun exists(path: String): Boolean = stat(path) != null

    override suspend fun createDirectory(path: String): Result<FileEntry> {
        val normalized = PathUtils.normalize(path)
        return if (shouldUseAdb(normalized)) {
            adbProvider.createDirectory(normalized)
        } else {
            normalProvider.createDirectory(normalized)
        }
    }

    override suspend fun createFile(path: String): Result<FileEntry> {
        val normalized = PathUtils.normalize(path)
        return if (shouldUseAdb(normalized)) {
            adbProvider.createFile(normalized)
        } else {
            normalProvider.createFile(normalized)
        }
    }

    override suspend fun delete(path: String): Result<Unit> {
        val normalized = PathUtils.normalize(path)
        return if (shouldUseAdb(normalized)) {
            adbProvider.delete(normalized)
        } else {
            normalProvider.delete(normalized)
        }
    }

    override suspend fun rename(source: String, destination: String): Result<FileEntry> {
        val normSrc = PathUtils.normalize(source)
        val normDst = PathUtils.normalize(destination)
        return if (shouldUseAdb(normSrc) || shouldUseAdb(normDst)) {
            adbProvider.rename(normSrc, normDst)
        } else {
            normalProvider.rename(normSrc, normDst)
        }
    }

    override suspend fun copy(
        source: String,
        destination: String,
        onProgress: suspend (copiedBytes: Long, totalBytes: Long) -> Unit,
        checkControl: suspend () -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val normSrc = PathUtils.normalize(source)
        val normDst = PathUtils.normalize(destination)
        if (!PathUtils.isWithinStorageBoundary(normSrc) || !PathUtils.isWithinStorageBoundary(normDst)) {
            return@withContext Result.failure(SecurityException(XplorError.pathOutsideBoundary(normDst).message))
        }
        val entry = stat(normSrc)
            ?: return@withContext Result.failure(IOException(XplorError.directoryNotFound(normSrc).message))
        if (PathUtils.isDescendantOrSelf(normSrc, normDst)) {
            return@withContext Result.failure(IllegalArgumentException("Destination cannot be inside source folder"))
        }

        if (entry.isDirectory) {
            return@withContext copyDirectoryRecursive(normSrc, normDst, onProgress, checkControl)
        }

        val totalSize = entry.sizeBytes.coerceAtLeast(0L)
        runCatching {
            coroutineScope {
                val pipeOut = PipedOutputStream()
                val pipeIn = PipedInputStream(pipeOut, 128 * 1024)
                val readerJob = async {
                    try {
                        readToStream(normSrc, pipeOut, { copied ->
                            onProgress(copied, totalSize)
                        }, checkControl).getOrThrow()
                    } finally {
                        runCatching { pipeOut.close() }
                    }
                }
                val writerJob = async {
                    try {
                        writeFromStream(normDst, pipeIn, totalSize, {}, checkControl).getOrThrow()
                    } finally {
                        runCatching { pipeIn.close() }
                    }
                }
                readerJob.await()
                writerJob.await()
            }
        }
    }

    private suspend fun copyDirectoryRecursive(
        srcDir: String,
        dstDir: String,
        onProgress: suspend (Long, Long) -> Unit,
        checkControl: suspend () -> Unit
    ): Result<Unit> {
        createDirectory(dstDir).getOrElse {
            if (!exists(dstDir)) return Result.failure(it)
        }
        val listing = list(srcDir)
        if (listing.error != null) return Result.failure(IOException(listing.error.message))
        for (child in listing.entries) {
            checkControl()
            val targetChild = PathUtils.join(dstDir, child.name)
            val res = if (child.isDirectory) {
                copyDirectoryRecursive(child.path, targetChild, onProgress, checkControl)
            } else {
                copy(child.path, targetChild, onProgress, checkControl)
            }
            if (res.isFailure) return res
        }
        return Result.success(Unit)
    }

    override suspend fun move(
        source: String,
        destination: String,
        onProgress: suspend (copiedBytes: Long, totalBytes: Long) -> Unit,
        checkControl: suspend () -> Unit
    ): Result<Unit> {
        val normSrc = PathUtils.normalize(source)
        val normDst = PathUtils.normalize(destination)
        val srcAdb = shouldUseAdb(normSrc)
        val dstAdb = shouldUseAdb(normDst)
        // Fast atomic rename/move when both endpoints share the same backend
        if (srcAdb == dstAdb && !PathUtils.isRestrictedAndroidPath(normSrc) && !PathUtils.isRestrictedAndroidPath(normDst)) {
            val renamed = rename(normSrc, normDst)
            if (renamed.isSuccess) return Result.success(Unit)
        }
        if (srcAdb && dstAdb) {
            val renamed = adbProvider.rename(normSrc, normDst)
            if (renamed.isSuccess) return Result.success(Unit)
        }
        // Cross-provider move = copy + delete source only after copy succeeds
        val copyRes = copy(normSrc, normDst, onProgress, checkControl)
        if (copyRes.isFailure) return copyRes
        return delete(normSrc)
    }

    override suspend fun readToStream(
        source: String,
        output: OutputStream,
        onProgress: suspend (Long) -> Unit,
        checkControl: suspend () -> Unit
    ): Result<Unit> {
        val normSrc = PathUtils.normalize(source)
        return if (shouldUseAdb(normSrc)) {
            adbProvider.readToStream(normSrc, output, onProgress, checkControl)
        } else {
            normalProvider.readToStream(normSrc, output, onProgress, checkControl)
        }
    }

    override suspend fun writeFromStream(
        destination: String,
        input: InputStream,
        totalBytesHint: Long,
        onProgress: suspend (Long) -> Unit,
        checkControl: suspend () -> Unit
    ): Result<Unit> {
        val normDst = PathUtils.normalize(destination)
        return if (shouldUseAdb(normDst)) {
            adbProvider.writeFromStream(normDst, input, onProgress, checkControl)
        } else {
            normalProvider.writeFromStream(normDst, input, onProgress, checkControl)
        }
    }

    override suspend fun search(path: String, query: String): Result<List<FileEntry>> = withContext(Dispatchers.IO) {
        val normalized = PathUtils.normalize(path)
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) return@withContext Result.success(emptyList())
        if (shouldUseAdb(normalized)) {
            return@withContext adbProvider.search(normalized, cleanQuery)
        }
        val matches = mutableListOf<FileEntry>()
        val queue = ArrayDeque<String>()
        queue.add(normalized)
        var visited = 0
        while (queue.isNotEmpty() && matches.size < 200 && visited < 400) {
            val dir = queue.removeFirst()
            visited++
            val listing = list(dir)
            for (entry in listing.entries) {
                if (entry.name.contains(cleanQuery, ignoreCase = true)) {
                    matches += entry
                }
                if (entry.isDirectory && !entry.isSymlink) {
                    queue.addLast(entry.path)
                }
                if (matches.size >= 200) break
            }
        }
        Result.success(matches)
    }

    override suspend fun calculateFolderSize(path: String): Result<FolderStats> = withContext(Dispatchers.IO) {
        val normalized = PathUtils.normalize(path)
        var totalSize = 0L
        var files = 0
        var dirs = 0
        val queue = ArrayDeque<String>()
        queue.add(normalized)
        var visited = 0
        while (queue.isNotEmpty() && visited < 2000) {
            val current = queue.removeFirst()
            visited++
            val listing = list(current)
            if (listing.error != null && current == normalized) {
                return@withContext Result.failure(IOException(listing.error.message))
            }
            for (entry in listing.entries) {
                if (entry.isDirectory) {
                    dirs++
                    if (!entry.isSymlink) queue.addLast(entry.path)
                } else {
                    files++
                    totalSize += entry.sizeBytes
                }
            }
        }
        Result.success(FolderStats(normalized, totalSize, files, dirs))
    }

    override suspend fun compareFiles(leftPath: String, rightPath: String): Result<FileComparisonResult> =
        withContext(Dispatchers.IO) {
            val left = stat(leftPath) ?: return@withContext Result.failure(IOException("Left file not found"))
            val right = stat(rightPath) ?: return@withContext Result.failure(IOException("Right file not found"))
            val sameSize = left.sizeBytes == right.sizeBytes
            val leftHash = computeSha256(left.path)
            val rightHash = computeSha256(right.path)
            val sameHash = if (leftHash != null && rightHash != null) leftHash == rightHash else null
            Result.success(
                FileComparisonResult(
                    left = left,
                    right = right,
                    sameSize = sameSize,
                    sameChecksum = sameHash,
                    leftSha256 = leftHash,
                    rightSha256 = rightHash,
                    sizeDeltaBytes = left.sizeBytes - right.sizeBytes
                )
            )
        }

    override suspend fun findDuplicates(path: String): Result<List<DuplicateGroup>> = withContext(Dispatchers.IO) {
        val normalized = PathUtils.normalize(path)
        val allFiles = mutableListOf<FileEntry>()
        val queue = ArrayDeque<String>()
        queue.add(normalized)
        var visited = 0
        while (queue.isNotEmpty() && visited < 500 && allFiles.size < 3000) {
            val dir = queue.removeFirst()
            visited++
            for (entry in list(dir).entries) {
                if (entry.isDirectory && !entry.isSymlink) {
                    queue.addLast(entry.path)
                } else if (!entry.isDirectory && entry.sizeBytes > 0L) {
                    allFiles += entry
                }
            }
        }
        val sizeCandidates = allFiles.groupBy { it.sizeBytes }.filterValues { it.size > 1 }
        val groups = mutableListOf<DuplicateGroup>()
        for ((size, entries) in sizeCandidates) {
            val byHash = entries.mapNotNull { entry ->
                val hash = computeSha256(entry.path) ?: return@mapNotNull null
                hash to entry
            }.groupBy({ it.first }, { it.second })
            for ((hash, dupes) in byHash) {
                if (dupes.size > 1) {
                    groups += DuplicateGroup(sizeBytes = size, sha256OrFingerprint = hash, files = dupes)
                }
            }
        }
        Result.success(groups.sortedByDescending { it.sizeBytes * it.files.size })
    }

    override suspend fun getStorageOverview(): StorageOverview = normalProvider.getStorageOverview()

    /**
     * Stages a file from ADB/SAF to app cache if an external viewer or archive engine
     * requires a seekable local File, or returns the original local File directly when accessible.
     */
    suspend fun materializeReadableTempFile(path: String): Result<Pair<File, Boolean>> = withContext(Dispatchers.IO) {
        val normalized = PathUtils.normalize(path)
        if (!shouldUseAdb(normalized) && normalProvider.canAccessDirectlyOrSaf(normalized) == PermissionLevel.NORMAL) {
            val direct = File(normalized)
            if (direct.exists() && direct.canRead()) {
                return@withContext Result.success(direct to false)
            }
        }
        val tempDir = File(context.cacheDir, "xplor_stage").apply { mkdirs() }
        val safeName = PathUtils.nameOf(normalized).replace(Regex("[^A-Za-z0-9._-]"), "_")
        val staged = File(tempDir, "${System.currentTimeMillis()}_$safeName")
        val res = staged.outputStream().use { out ->
            readToStream(normalized, out)
        }
        if (res.isFailure) {
            staged.delete()
            return@withContext Result.failure(res.exceptionOrNull() ?: IOException("Failed to stage file"))
        }
        Result.success(staged to true)
    }

    private suspend fun computeSha256(path: String): String? {
        if (shouldUseAdb(path)) {
            adbProvider.sha256(path)?.let { return it }
        }
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            val digestStream = object : OutputStream() {
                override fun write(b: Int) = digest.update(b.toByte())
                override fun write(b: ByteArray, off: Int, len: Int) = digest.update(b, off, len)
            }
            readToStream(path, digestStream).getOrThrow()
            digest.digest().joinToString("") { "%02x".format(it) }
        }.getOrNull()
    }
}
