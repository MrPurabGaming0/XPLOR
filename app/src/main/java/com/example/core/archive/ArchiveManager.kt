package com.example.core.archive

import android.content.Context
import com.example.core.common.PathUtils
import com.example.core.common.XplorError
import com.example.core.filesystem.UnifiedStorageProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale

enum class ArchiveFormat(val label: String, val supportsCreate: Boolean, val supportsPassword: Boolean) {
    ZIP("ZIP", supportsCreate = true, supportsPassword = true),
    SEVEN_Z("7Z", supportsCreate = true, supportsPassword = true),
    TAR("TAR", supportsCreate = false, supportsPassword = false),
    TAR_GZ("TAR.GZ", supportsCreate = false, supportsPassword = false),
    TAR_BZ2("TAR.BZ2", supportsCreate = false, supportsPassword = false),
    GZIP("GZIP", supportsCreate = false, supportsPassword = false),
    BZIP2("BZIP2", supportsCreate = false, supportsPassword = false),
    UNSUPPORTED_RAR("RAR (Unsupported)", supportsCreate = false, supportsPassword = false),
    UNKNOWN("Unknown", supportsCreate = false, supportsPassword = false)
}

enum class ArchiveCompressionLevel(val label: String, val zip4jLevel: CompressionLevel) {
    STORE("Store (No compression)", CompressionLevel.NO_COMPRESSION),
    FAST("Fast", CompressionLevel.FAST),
    NORMAL("Normal", CompressionLevel.NORMAL),
    MAXIMUM("Maximum", CompressionLevel.MAXIMUM)
}

data class ArchiveEntryItem(
    val entryPath: String,
    val name: String,
    val isDirectory: Boolean,
    val uncompressedSize: Long,
    val compressedSize: Long,
    val lastModifiedMillis: Long,
    val isEncrypted: Boolean
)

data class ArchiveVerificationResult(
    val valid: Boolean,
    val checkedEntries: Int,
    val message: String
)

class ArchiveManager(
    private val context: Context,
    private val storageProvider: UnifiedStorageProvider
) {
    fun detectFormat(fileName: String): ArchiveFormat {
        val lower = fileName.lowercase(Locale.US)
        return when {
            lower.endsWith(".zip") || lower.endsWith(".apk") || lower.endsWith(".apks") || lower.endsWith(".xapk") -> ArchiveFormat.ZIP
            lower.endsWith(".7z") -> ArchiveFormat.SEVEN_Z
            lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> ArchiveFormat.TAR_GZ
            lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2") -> ArchiveFormat.TAR_BZ2
            lower.endsWith(".tar") -> ArchiveFormat.TAR
            lower.endsWith(".gz") -> ArchiveFormat.GZIP
            lower.endsWith(".bz2") -> ArchiveFormat.BZIP2
            lower.endsWith(".rar") -> ArchiveFormat.UNSUPPORTED_RAR
            else -> ArchiveFormat.UNKNOWN
        }
    }

    suspend fun listContents(archivePath: String, password: String? = null): Result<List<ArchiveEntryItem>> =
        withContext(Dispatchers.IO) {
            val format = detectFormat(PathUtils.nameOf(archivePath))
            if (format == ArchiveFormat.UNSUPPORTED_RAR) {
                return@withContext Result.failure(UnsupportedOperationException(XplorError.unsupportedArchive("rar").message))
            }
            if (format == ArchiveFormat.UNKNOWN) {
                return@withContext Result.failure(UnsupportedOperationException("Unsupported archive format"))
            }

            val staged = storageProvider.materializeReadableTempFile(archivePath).getOrElse {
                return@withContext Result.failure(it)
            }
            val file = staged.first
            val cleanup = staged.second
            try {
                val items = when (format) {
                    ArchiveFormat.ZIP -> listZip(file, password)
                    ArchiveFormat.SEVEN_Z -> listSevenZ(file, password)
                    ArchiveFormat.TAR -> listTar(FileInputStream(file))
                    ArchiveFormat.TAR_GZ -> listTar(GzipCompressorInputStream(BufferedInputStream(FileInputStream(file))))
                    ArchiveFormat.TAR_BZ2 -> listTar(BZip2CompressorInputStream(BufferedInputStream(FileInputStream(file))))
                    ArchiveFormat.GZIP -> listSingleCompressed(file, PathUtils.nameOf(archivePath).removeSuffix(".gz"))
                    ArchiveFormat.BZIP2 -> listSingleCompressed(file, PathUtils.nameOf(archivePath).removeSuffix(".bz2"))
                    else -> emptyList()
                }
                Result.success(items)
            } catch (t: Throwable) {
                Result.failure(t)
            } finally {
                if (cleanup) file.delete()
            }
        }

    suspend fun verifyIntegrity(archivePath: String, password: String? = null): Result<ArchiveVerificationResult> =
        withContext(Dispatchers.IO) {
            val format = detectFormat(PathUtils.nameOf(archivePath))
            if (format == ArchiveFormat.UNSUPPORTED_RAR || format == ArchiveFormat.UNKNOWN) {
                return@withContext Result.failure(UnsupportedOperationException(XplorError.unsupportedArchive(format.label).message))
            }
            val staged = storageProvider.materializeReadableTempFile(archivePath).getOrElse {
                return@withContext Result.failure(it)
            }
            val file = staged.first
            val cleanup = staged.second
            try {
                var count = 0
                val nullOut = object : java.io.OutputStream() {
                    override fun write(b: Int) = Unit
                    override fun write(b: ByteArray, off: Int, len: Int) = Unit
                }
                when (format) {
                    ArchiveFormat.ZIP -> {
                        val zip = ZipFile(file)
                        if (zip.isEncrypted && !password.isNullOrEmpty()) zip.setPassword(password.toCharArray())
                        val headers = zip.fileHeaders
                        for (header in headers) {
                            if (!header.isDirectory) {
                                zip.getInputStream(header).use { it.copyTo(nullOut) }
                            }
                            count++
                        }
                    }
                    ArchiveFormat.SEVEN_Z -> {
                        val builder = SevenZFile.builder().setFile(file)
                        if (!password.isNullOrEmpty()) builder.setPassword(password.toCharArray())
                        builder.get().use { sz ->
                            var entry = sz.nextEntry
                            while (entry != null) {
                                if (!entry.isDirectory) sz.getInputStream(entry).use { it.copyTo(nullOut) }
                                count++
                                entry = sz.nextEntry
                            }
                        }
                    }
                    ArchiveFormat.TAR -> count = verifyTarStream(FileInputStream(file), nullOut)
                    ArchiveFormat.TAR_GZ -> count = verifyTarStream(GzipCompressorInputStream(BufferedInputStream(FileInputStream(file))), nullOut)
                    ArchiveFormat.TAR_BZ2 -> count = verifyTarStream(BZip2CompressorInputStream(BufferedInputStream(FileInputStream(file))), nullOut)
                    ArchiveFormat.GZIP -> {
                        GzipCompressorInputStream(BufferedInputStream(FileInputStream(file))).use { it.copyTo(nullOut) }
                        count = 1
                    }
                    ArchiveFormat.BZIP2 -> {
                        BZip2CompressorInputStream(BufferedInputStream(FileInputStream(file))).use { it.copyTo(nullOut) }
                        count = 1
                    }
                    else -> Unit
                }
                Result.success(ArchiveVerificationResult(true, count, "Verified $count archive entries with zero CRC/stream errors."))
            } catch (t: Throwable) {
                Result.success(ArchiveVerificationResult(false, 0, t.message ?: "Archive integrity check failed"))
            } finally {
                if (cleanup) file.delete()
            }
        }

    suspend fun extractArchive(
        archivePath: String,
        destinationDir: String,
        selectedEntries: Set<String>? = null,
        password: String? = null,
        onProgress: suspend (currentEntry: String, completedBytes: Long, totalBytes: Long) -> Unit,
        checkControl: suspend () -> Unit
    ): Result<Int> = withContext(Dispatchers.IO) {
        val format = detectFormat(PathUtils.nameOf(archivePath))
        if (format == ArchiveFormat.UNSUPPORTED_RAR || format == ArchiveFormat.UNKNOWN) {
            return@withContext Result.failure(UnsupportedOperationException(XplorError.unsupportedArchive(format.label).message))
        }
        val staged = storageProvider.materializeReadableTempFile(archivePath).getOrElse {
            return@withContext Result.failure(it)
        }
        val file = staged.first
        val cleanup = staged.second
        try {
            val entries = listContents(archivePath, password).getOrElse { return@withContext Result.failure(it) }
            val totalBytes = entries
                .filter { selectedEntries == null || it.entryPath in selectedEntries }
                .sumOf { it.uncompressedSize.coerceAtLeast(0L) }
            var copiedBytes = 0L
            var extractedCount = 0

            storageProvider.createDirectory(destinationDir)

            when (format) {
                ArchiveFormat.ZIP -> {
                    val zip = ZipFile(file)
                    if (zip.isEncrypted) {
                        if (password.isNullOrEmpty()) {
                            return@withContext Result.failure(IllegalArgumentException(XplorError(
                                code = com.example.core.common.XplorErrorCode.ARCHIVE_PASSWORD_REQUIRED,
                                title = "Password Required",
                                message = "This ZIP archive is encrypted.",
                                suggestedAction = "Enter the archive password and retry."
                            ).message))
                        }
                        zip.setPassword(password.toCharArray())
                    }
                    for (header in zip.fileHeaders) {
                        checkControl()
                        val safeRel = sanitizeArchiveEntryPath(header.fileName) ?: continue
                        if (selectedEntries != null && header.fileName !in selectedEntries && safeRel !in selectedEntries) {
                            continue
                        }
                        val targetPath = resolveSafeDestination(destinationDir, safeRel) ?: continue
                        if (header.isDirectory) {
                            storageProvider.createDirectory(targetPath)
                        } else {
                            val parent = PathUtils.parentOf(targetPath)
                            if (parent != null) storageProvider.createDirectory(parent)
                            zip.getInputStream(header).use { zin ->
                                val baseCopied = copiedBytes
                                storageProvider.writeFromStream(
                                    destination = targetPath,
                                    input = zin,
                                    totalBytesHint = header.uncompressedSize,
                                    onProgress = { cur -> onProgress(safeRel, baseCopied + cur, totalBytes) },
                                    checkControl = checkControl
                                ).getOrThrow()
                            }
                            copiedBytes += header.uncompressedSize.coerceAtLeast(0L)
                            extractedCount++
                            onProgress(safeRel, copiedBytes, totalBytes)
                        }
                    }
                }
                ArchiveFormat.SEVEN_Z -> {
                    val builder = SevenZFile.builder().setFile(file)
                    if (!password.isNullOrEmpty()) builder.setPassword(password.toCharArray())
                    builder.get().use { sz ->
                        var entry: SevenZArchiveEntry? = sz.nextEntry
                        while (entry != null) {
                            checkControl()
                            val safeRel = sanitizeArchiveEntryPath(entry.name)
                            if (safeRel != null && (selectedEntries == null || entry.name in selectedEntries || safeRel in selectedEntries)) {
                                val targetPath = resolveSafeDestination(destinationDir, safeRel)
                                if (targetPath != null) {
                                    if (entry.isDirectory) {
                                        storageProvider.createDirectory(targetPath)
                                    } else {
                                        val parent = PathUtils.parentOf(targetPath)
                                        if (parent != null) storageProvider.createDirectory(parent)
                                        val baseCopied = copiedBytes
                                        sz.getInputStream(entry).use { sin ->
                                            storageProvider.writeFromStream(
                                                destination = targetPath,
                                                input = sin,
                                                totalBytesHint = entry.size,
                                                onProgress = { cur -> onProgress(safeRel, baseCopied + cur, totalBytes) },
                                                checkControl = checkControl
                                            ).getOrThrow()
                                        }
                                        copiedBytes += entry.size.coerceAtLeast(0L)
                                        extractedCount++
                                        onProgress(safeRel, copiedBytes, totalBytes)
                                    }
                                }
                            }
                            entry = sz.nextEntry
                        }
                    }
                }
                ArchiveFormat.TAR -> {
                    extractedCount = extractTarStream(
                        FileInputStream(file), destinationDir, selectedEntries, totalBytes,
                        onProgress, checkControl
                    )
                }
                ArchiveFormat.TAR_GZ -> {
                    extractedCount = extractTarStream(
                        GzipCompressorInputStream(BufferedInputStream(FileInputStream(file))),
                        destinationDir, selectedEntries, totalBytes, onProgress, checkControl
                    )
                }
                ArchiveFormat.TAR_BZ2 -> {
                    extractedCount = extractTarStream(
                        BZip2CompressorInputStream(BufferedInputStream(FileInputStream(file))),
                        destinationDir, selectedEntries, totalBytes, onProgress, checkControl
                    )
                }
                ArchiveFormat.GZIP -> {
                    val outName = PathUtils.nameOf(archivePath).removeSuffix(".gz").ifBlank { "extracted.bin" }
                    val target = PathUtils.join(destinationDir, outName)
                    GzipCompressorInputStream(BufferedInputStream(FileInputStream(file))).use { gin ->
                        storageProvider.writeFromStream(target, gin, -1L, { cur -> onProgress(outName, cur, file.length()) }, checkControl).getOrThrow()
                    }
                    extractedCount = 1
                }
                ArchiveFormat.BZIP2 -> {
                    val outName = PathUtils.nameOf(archivePath).removeSuffix(".bz2").ifBlank { "extracted.bin" }
                    val target = PathUtils.join(destinationDir, outName)
                    BZip2CompressorInputStream(BufferedInputStream(FileInputStream(file))).use { bin ->
                        storageProvider.writeFromStream(target, bin, -1L, { cur -> onProgress(outName, cur, file.length()) }, checkControl).getOrThrow()
                    }
                    extractedCount = 1
                }
                else -> Unit
            }
            Result.success(extractedCount)
        } catch (t: ZipException) {
            if (t.type == ZipException.Type.WRONG_PASSWORD) {
                Result.failure(IllegalArgumentException("Incorrect archive password"))
            } else {
                Result.failure(t)
            }
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            if (cleanup) file.delete()
        }
    }

    suspend fun createArchive(
        sourcePaths: List<String>,
        destinationArchivePath: String,
        format: ArchiveFormat,
        compressionLevel: ArchiveCompressionLevel = ArchiveCompressionLevel.NORMAL,
        password: String? = null,
        onProgress: suspend (currentFile: String, completedBytes: Long, totalBytes: Long) -> Unit,
        checkControl: suspend () -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (format != ArchiveFormat.ZIP && format != ArchiveFormat.SEVEN_Z) {
            return@withContext Result.failure(UnsupportedOperationException("Only ZIP and 7Z archive creation is supported"))
        }
        val stageRoot = File(context.cacheDir, "xplor_archive_build/${System.currentTimeMillis()}").apply { mkdirs() }
        val localOutArchive = File(stageRoot, PathUtils.nameOf(destinationArchivePath))
        try {
            // Collect all source files into staging folder while reporting progress
            val filesToPack = mutableListOf<Pair<String, File>>()
            var totalBytes = 0L
            for (src in sourcePaths) {
                val entry = storageProvider.stat(src) ?: continue
                if (entry.isDirectory) {
                    collectForStaging(src, entry.name, stageRoot, filesToPack) { added -> totalBytes += added }
                } else {
                    val staged = File(stageRoot, "input/${entry.name}")
                    staged.parentFile?.mkdirs()
                    staged.outputStream().use { out ->
                        storageProvider.readToStream(src, out, {}, checkControl).getOrThrow()
                    }
                    filesToPack += entry.name to staged
                    totalBytes += entry.sizeBytes.coerceAtLeast(0L)
                }
            }

            if (format == ArchiveFormat.ZIP) {
                val zip = if (!password.isNullOrEmpty()) ZipFile(localOutArchive, password.toCharArray()) else ZipFile(localOutArchive)
                val params = ZipParameters().apply {
                    this.compressionLevel = compressionLevel.zip4jLevel
                    if (!password.isNullOrEmpty()) {
                        isEncryptFiles = true
                        encryptionMethod = EncryptionMethod.AES
                    }
                }
                var packed = 0L
                for ((relName, localFile) in filesToPack) {
                    checkControl()
                    val itemParams = ZipParameters(params).apply { fileNameInZip = relName }
                    zip.addFile(localFile, itemParams)
                    packed += localFile.length()
                    onProgress(relName, packed, totalBytes)
                }
            } else {
                SevenZOutputFile(localOutArchive).use { szOut ->
                    szOut.setContentCompression(
                        if (compressionLevel == ArchiveCompressionLevel.STORE) SevenZMethod.COPY else SevenZMethod.LZMA2
                    )
                    var packed = 0L
                    val buf = ByteArray(64 * 1024)
                    for ((relName, localFile) in filesToPack) {
                        checkControl()
                        val entry = szOut.createArchiveEntry(localFile, relName)
                        szOut.putArchiveEntry(entry)
                        localFile.inputStream().use { fin ->
                            while (true) {
                                val r = fin.read(buf)
                                if (r <= 0) break
                                szOut.write(buf, 0, r)
                            }
                        }
                        szOut.closeArchiveEntry()
                        packed += localFile.length()
                        onProgress(relName, packed, totalBytes)
                    }
                    szOut.finish()
                }
            }

            // Write completed archive back to destination via UnifiedStorageProvider (supports normal & ADB targets)
            localOutArchive.inputStream().use { fin ->
                storageProvider.writeFromStream(
                    destination = destinationArchivePath,
                    input = fin,
                    totalBytesHint = localOutArchive.length(),
                    onProgress = {},
                    checkControl = checkControl
                ).getOrThrow()
            }
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            stageRoot.deleteRecursively()
        }
    }

    private suspend fun collectForStaging(
        remoteDir: String,
        relPrefix: String,
        stageRoot: File,
        outList: MutableList<Pair<String, File>>,
        onBytesCounted: (Long) -> Unit
    ) {
        val listing = storageProvider.list(remoteDir)
        for (child in listing.entries) {
            val childRel = "$relPrefix/${child.name}"
            if (child.isDirectory) {
                collectForStaging(child.path, childRel, stageRoot, outList, onBytesCounted)
            } else {
                val staged = File(stageRoot, "input/$childRel")
                staged.parentFile?.mkdirs()
                staged.outputStream().use { out ->
                    storageProvider.readToStream(child.path, out).getOrThrow()
                }
                outList += childRel to staged
                onBytesCounted(child.sizeBytes.coerceAtLeast(0L))
            }
        }
    }

    private fun listZip(file: File, password: String?): List<ArchiveEntryItem> {
        val zip = ZipFile(file)
        if (zip.isEncrypted && !password.isNullOrEmpty()) {
            zip.setPassword(password.toCharArray())
        }
        return zip.fileHeaders.map { h ->
            ArchiveEntryItem(
                entryPath = h.fileName,
                name = h.fileName.trimEnd('/').substringAfterLast('/'),
                isDirectory = h.isDirectory,
                uncompressedSize = h.uncompressedSize,
                compressedSize = h.compressedSize,
                lastModifiedMillis = h.lastModifiedTimeEpoch,
                isEncrypted = h.isEncrypted
            )
        }
    }

    private fun listSevenZ(file: File, password: String?): List<ArchiveEntryItem> {
        val builder = SevenZFile.builder().setFile(file)
        if (!password.isNullOrEmpty()) builder.setPassword(password.toCharArray())
        val items = mutableListOf<ArchiveEntryItem>()
        builder.get().use { sz ->
            var entry = sz.nextEntry
            while (entry != null) {
                items += ArchiveEntryItem(
                    entryPath = entry.name,
                    name = entry.name.trimEnd('/').substringAfterLast('/'),
                    isDirectory = entry.isDirectory,
                    uncompressedSize = entry.size,
                    compressedSize = entry.size,
                    lastModifiedMillis = if (entry.hasLastModifiedDate) entry.lastModifiedDate.time else 0L,
                    isEncrypted = !password.isNullOrEmpty()
                )
                entry = sz.nextEntry
            }
        }
        return items
    }

    private fun listTar(stream: InputStream): List<ArchiveEntryItem> {
        val items = mutableListOf<ArchiveEntryItem>()
        TarArchiveInputStream(stream).use { tis ->
            var entry: TarArchiveEntry? = tis.nextEntry
            while (entry != null) {
                items += ArchiveEntryItem(
                    entryPath = entry.name,
                    name = entry.name.trimEnd('/').substringAfterLast('/'),
                    isDirectory = entry.isDirectory,
                    uncompressedSize = entry.size,
                    compressedSize = entry.size,
                    lastModifiedMillis = entry.modTime?.time ?: 0L,
                    isEncrypted = false
                )
                entry = tis.nextEntry
            }
        }
        return items
    }

    private fun listSingleCompressed(file: File, innerName: String): List<ArchiveEntryItem> {
        return listOf(
            ArchiveEntryItem(
                entryPath = innerName,
                name = innerName,
                isDirectory = false,
                uncompressedSize = file.length(),
                compressedSize = file.length(),
                lastModifiedMillis = file.lastModified(),
                isEncrypted = false
            )
        )
    }

    private fun verifyTarStream(stream: InputStream, sink: java.io.OutputStream): Int {
        var count = 0
        TarArchiveInputStream(stream).use { tis ->
            var entry = tis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) tis.copyTo(sink)
                count++
                entry = tis.nextEntry
            }
        }
        return count
    }

    private suspend fun extractTarStream(
        stream: InputStream,
        destinationDir: String,
        selectedEntries: Set<String>?,
        totalBytes: Long,
        onProgress: suspend (String, Long, Long) -> Unit,
        checkControl: suspend () -> Unit
    ): Int {
        var extracted = 0
        var copiedBytes = 0L
        TarArchiveInputStream(stream).use { tis ->
            var entry = tis.nextEntry
            while (entry != null) {
                checkControl()
                val safeRel = sanitizeArchiveEntryPath(entry.name)
                if (safeRel != null && (selectedEntries == null || entry.name in selectedEntries || safeRel in selectedEntries)) {
                    val targetPath = resolveSafeDestination(destinationDir, safeRel)
                    if (targetPath != null) {
                        if (entry.isDirectory) {
                            storageProvider.createDirectory(targetPath)
                        } else {
                            val parent = PathUtils.parentOf(targetPath)
                            if (parent != null) storageProvider.createDirectory(parent)
                            val base = copiedBytes
                            storageProvider.writeFromStream(
                                destination = targetPath,
                                input = tis,
                                totalBytesHint = entry.size,
                                onProgress = { cur -> onProgress(safeRel, base + cur, totalBytes) },
                                checkControl = checkControl
                            ).getOrThrow()
                            copiedBytes += entry.size.coerceAtLeast(0L)
                            extracted++
                            onProgress(safeRel, copiedBytes, totalBytes)
                        }
                    }
                }
                entry = tis.nextEntry
            }
        }
        return extracted
    }

    private fun sanitizeArchiveEntryPath(raw: String): String? {
        val cleaned = raw.replace('\\', '/').trimStart('/').trimEnd('/')
        if (cleaned.isEmpty() || cleaned.contains('\u0000')) return null
        val parts = cleaned.split('/')
        if (parts.any { it == ".." || it.isEmpty() }) return null
        return parts.joinToString("/")
    }

    private fun resolveSafeDestination(destinationDir: String, safeRel: String): String? {
        val normDest = PathUtils.normalize(destinationDir)
        val combined = PathUtils.normalize("$normDest/$safeRel")
        return if (PathUtils.isDescendantOrSelf(normDest, combined) && PathUtils.isWithinStorageBoundary(combined)) {
            combined
        } else {
            null
        }
    }
}
