package com.example.core.filesystem

import com.example.core.adb.AdbConnectionState
import com.example.core.adb.AdbEngine
import com.example.core.common.DirectoryListing
import com.example.core.common.FileEntry
import com.example.core.common.PathUtils
import com.example.core.common.PermissionLevel
import com.example.core.common.ProviderSource
import com.example.core.common.XplorError
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class AdbStorageProvider(
    private val adbEngine: AdbEngine
) {
    fun isReady(): Boolean = adbEngine.status.value.state == AdbConnectionState.SHELL_READY

    suspend fun list(path: String): DirectoryListing {
        val normalized = PathUtils.normalize(path)
        if (!PathUtils.isWithinStorageBoundary(normalized)) {
            return DirectoryListing(
                path = normalized,
                entries = emptyList(),
                permissionLevel = PermissionLevel.UNAVAILABLE,
                providerSource = ProviderSource.ADB_SYNC,
                error = XplorError.pathOutsideBoundary(normalized)
            )
        }
        val sync = adbEngine.getSyncClient()
        if (!isReady() || sync == null) {
            return DirectoryListing(
                path = normalized,
                entries = emptyList(),
                permissionLevel = PermissionLevel.UNAVAILABLE,
                providerSource = ProviderSource.ADB_SYNC,
                error = XplorError.permissionDenied(normalized, isRestricted = PathUtils.isRestrictedAndroidPath(normalized))
            )
        }

        // First try binary ADB sync LIS2/LIST
        val syncRes = sync.listDirectory(normalized)
        if (syncRes.isSuccess) {
            return DirectoryListing(
                path = normalized,
                entries = syncRes.getOrThrow(),
                permissionLevel = PermissionLevel.ADB,
                providerSource = ProviderSource.ADB_SYNC
            )
        }

        // Fallback via structured shell stat/ls for directories where adbd sync lacks direct stat
        val escaped = PathUtils.escapePosixArg(normalized)
        val cmd = "if [ ! -d $escaped ]; then echo __NO_DIR__; exit 2; fi; " +
            "for f in $escaped/* $escaped/.[!.]* $escaped/..?*; do " +
            "[ -e \"\$f\" ] || [ -L \"\$f\" ] || continue; " +
            "stat -c '%F|%s|%Y|%A|%n' \"\$f\" 2>/dev/null; " +
            "done"
        val shellRes = adbEngine.executeShellCommand(cmd, timeoutMs = 20_000L)
        if (shellRes.isFailure) {
            return DirectoryListing(
                path = normalized,
                entries = emptyList(),
                permissionLevel = PermissionLevel.UNAVAILABLE,
                providerSource = ProviderSource.ADB_SHELL,
                error = XplorError.shellTerminated(shellRes.exceptionOrNull()?.message)
            )
        }
        val result = shellRes.getOrThrow()
        if (result.stdout.contains("__NO_DIR__")) {
            return DirectoryListing(
                path = normalized,
                entries = emptyList(),
                permissionLevel = PermissionLevel.UNAVAILABLE,
                providerSource = ProviderSource.ADB_SHELL,
                error = XplorError.directoryNotFound(normalized)
            )
        }
        if (result.stderr.contains("Permission denied", ignoreCase = true) && result.stdout.isBlank()) {
            return DirectoryListing(
                path = normalized,
                entries = emptyList(),
                permissionLevel = PermissionLevel.UNAVAILABLE,
                providerSource = ProviderSource.ADB_SHELL,
                error = XplorError.permissionDenied(normalized, isRestricted = true, detail = result.stderr)
            )
        }
        val parsed = result.stdout.lineSequence()
            .filter { it.contains('|') }
            .mapNotNull { line -> parseStatLine(line, normalized) }
            .toList()
        return DirectoryListing(
            path = normalized,
            entries = parsed,
            permissionLevel = PermissionLevel.ADB,
            providerSource = ProviderSource.ADB_SHELL
        )
    }

    suspend fun stat(path: String): FileEntry? {
        val normalized = PathUtils.normalize(path)
        val sync = adbEngine.getSyncClient()
        if (isReady() && sync != null) {
            runCatching { sync.stat(normalized) }.getOrNull()?.let { return it }
        }
        val escaped = PathUtils.escapePosixArg(normalized)
        val res = adbEngine.executeShellCommand("stat -c '%F|%s|%Y|%A|%n' $escaped 2>/dev/null")
        val line = res.getOrNull()?.stdout?.lineSequence()?.firstOrNull { it.contains('|') } ?: return null
        return parseStatLine(line, PathUtils.parentOf(normalized) ?: "/")
    }

    suspend fun createDirectory(path: String): Result<FileEntry> {
        val normalized = PathUtils.normalize(path)
        val name = PathUtils.nameOf(normalized)
        if (!PathUtils.isValidFileName(name)) {
            return Result.failure(IllegalArgumentException(XplorError.invalidFilename(name).message))
        }
        val res = adbEngine.executeShellCommand("mkdir -p -- ${PathUtils.escapePosixArg(normalized)}")
        val cmdRes = res.getOrElse { return Result.failure(it) }
        if (cmdRes.exitCode != 0) {
            return Result.failure(IOException(cmdRes.stderr.ifBlank { "ADB mkdir failed (exit ${cmdRes.exitCode})" }))
        }
        return Result.success(
            stat(normalized) ?: FileEntry(
                name = name,
                path = normalized,
                isDirectory = true,
                sizeBytes = 0L,
                lastModifiedMillis = System.currentTimeMillis(),
                providerSource = ProviderSource.ADB_SHELL
            )
        )
    }

    suspend fun createFile(path: String): Result<FileEntry> {
        val normalized = PathUtils.normalize(path)
        val name = PathUtils.nameOf(normalized)
        if (!PathUtils.isValidFileName(name)) {
            return Result.failure(IllegalArgumentException(XplorError.invalidFilename(name).message))
        }
        val parent = PathUtils.parentOf(normalized)
        val cmd = buildString {
            if (parent != null) append("mkdir -p -- ${PathUtils.escapePosixArg(parent)} && ")
            append(": > ${PathUtils.escapePosixArg(normalized)}")
        }
        val res = adbEngine.executeShellCommand(cmd).getOrElse { return Result.failure(it) }
        if (res.exitCode != 0) {
            return Result.failure(IOException(res.stderr.ifBlank { "ADB touch failed" }))
        }
        return Result.success(
            stat(normalized) ?: FileEntry(
                name = name,
                path = normalized,
                isDirectory = false,
                sizeBytes = 0L,
                lastModifiedMillis = System.currentTimeMillis(),
                providerSource = ProviderSource.ADB_SHELL
            )
        )
    }

    suspend fun delete(path: String): Result<Unit> {
        val normalized = PathUtils.normalize(path)
        if (!PathUtils.isWithinStorageBoundary(normalized)) {
            return Result.failure(SecurityException(XplorError.pathOutsideBoundary(normalized).message))
        }
        if (normalized == PathUtils.PRIMARY_STORAGE ||
            normalized == PathUtils.ANDROID_DIR ||
            normalized == PathUtils.ANDROID_DATA_DIR ||
            normalized == PathUtils.ANDROID_OBB_DIR
        ) {
            return Result.failure(SecurityException("Protected Android directory cannot be deleted"))
        }
        val res = adbEngine.executeShellCommand("rm -rf -- ${PathUtils.escapePosixArg(normalized)}")
            .getOrElse { return Result.failure(it) }
        return if (res.exitCode == 0) {
            Result.success(Unit)
        } else {
            Result.failure(IOException(res.stderr.ifBlank { "ADB delete failed (exit ${res.exitCode})" }))
        }
    }

    suspend fun rename(source: String, destination: String): Result<FileEntry> {
        val normSrc = PathUtils.normalize(source)
        val normDst = PathUtils.normalize(destination)
        val newName = PathUtils.nameOf(normDst)
        if (!PathUtils.isValidFileName(newName)) {
            return Result.failure(IllegalArgumentException(XplorError.invalidFilename(newName).message))
        }
        val cmd = "mv -n -- ${PathUtils.escapePosixArg(normSrc)} ${PathUtils.escapePosixArg(normDst)}"
        val res = adbEngine.executeShellCommand(cmd).getOrElse { return Result.failure(it) }
        if (res.exitCode != 0) {
            return Result.failure(IOException(res.stderr.ifBlank { "ADB rename/move failed" }))
        }
        return Result.success(
            stat(normDst) ?: FileEntry(
                name = newName,
                path = normDst,
                isDirectory = false,
                sizeBytes = 0L,
                lastModifiedMillis = System.currentTimeMillis(),
                providerSource = ProviderSource.ADB_SHELL
            )
        )
    }

    suspend fun readToStream(
        source: String,
        output: OutputStream,
        onProgress: suspend (Long) -> Unit,
        checkControl: suspend () -> Unit
    ): Result<Unit> {
        val sync = adbEngine.getSyncClient()
            ?: return Result.failure(IllegalStateException("ADB sync channel unavailable"))
        return runCatching {
            sync.receiveFile(
                remotePath = PathUtils.normalize(source),
                output = output,
                onBytesCopied = onProgress,
                checkPausedOrCancelled = checkControl
            )
        }
    }

    suspend fun writeFromStream(
        destination: String,
        input: InputStream,
        onProgress: suspend (Long) -> Unit,
        checkControl: suspend () -> Unit
    ): Result<Unit> {
        val sync = adbEngine.getSyncClient()
            ?: return Result.failure(IllegalStateException("ADB sync channel unavailable"))
        val normDest = PathUtils.normalize(destination)
        val parent = PathUtils.parentOf(normDest)
        if (parent != null) {
            adbEngine.executeShellCommand("mkdir -p -- ${PathUtils.escapePosixArg(parent)}")
        }
        return runCatching {
            sync.sendFile(
                remotePath = normDest,
                input = input,
                onBytesCopied = onProgress,
                checkPausedOrCancelled = checkControl
            )
        }
    }

    suspend fun search(path: String, query: String): Result<List<FileEntry>> {
        val normPath = PathUtils.normalize(path)
        val cleanQuery = query.replace("\u0000", "").trim()
        if (cleanQuery.isEmpty()) return Result.success(emptyList())
        val pattern = "*${cleanQuery}*"
        val cmd = "find ${PathUtils.escapePosixArg(normPath)} -maxdepth 5 -iname ${PathUtils.escapePosixArg(pattern)} 2>/dev/null | head -n 200"
        val res = adbEngine.executeShellCommand(cmd, timeoutMs = 25_000L).getOrElse { return Result.failure(it) }
        val list = res.stdout.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != normPath }
            .toList()
            .mapNotNull { candidate -> stat(candidate) }
        return Result.success(list)
    }

    suspend fun sha256(path: String): String? {
        val res = adbEngine.executeShellCommand("sha256sum ${PathUtils.escapePosixArg(PathUtils.normalize(path))} 2>/dev/null")
            .getOrNull() ?: return null
        return res.stdout.trim().substringBefore(' ').takeIf { it.length == 64 }
    }

    private fun parseStatLine(line: String, parentDir: String): FileEntry? {
        val parts = line.split('|', limit = 5)
        if (parts.size < 5) return null
        val typeDesc = parts[0]
        val size = parts[1].toLongOrNull() ?: 0L
        val mtimeSec = parts[2].toLongOrNull() ?: 0L
        val perms = parts[3]
        val fullPath = parts[4].trim()
        val name = PathUtils.nameOf(fullPath)
        if (name == "." || name == "..") return null
        val isDir = typeDesc.contains("directory", ignoreCase = true)
        val isLink = typeDesc.contains("symbolic link", ignoreCase = true)
        return FileEntry(
            name = name,
            path = PathUtils.join(parentDir, name),
            isDirectory = isDir,
            sizeBytes = if (isDir) 0L else size,
            lastModifiedMillis = mtimeSec * 1000L,
            permissions = perms,
            isSymlink = isLink,
            providerSource = ProviderSource.ADB_SHELL
        )
    }
}
