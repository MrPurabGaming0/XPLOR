package com.example.core.transfer

import android.content.Context
import com.example.core.archive.ArchiveCompressionLevel
import com.example.core.archive.ArchiveFormat
import com.example.core.archive.ArchiveManager
import com.example.core.common.ConflictStrategy
import com.example.core.common.PathUtils
import com.example.core.common.XplorError
import com.example.core.filesystem.UnifiedStorageProvider
import com.example.core.service.XplorForegroundService
import com.example.core.storage.TransferHistoryEntity
import com.example.core.storage.TransferHistoryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

enum class TransferOperationType {
    COPY,
    MOVE,
    DELETE,
    EXTRACT,
    COMPRESS
}

enum class TransferStatus {
    QUEUED,
    RUNNING,
    PAUSED,
    AWAITING_CONFLICT,
    COMPLETED,
    PARTIAL_INTERRUPTED,
    CANCELLED,
    FAILED
}

data class ConflictPromptState(
    val taskId: String,
    val sourcePath: String,
    val destinationPath: String
)

data class TransferTaskState(
    val id: String = UUID.randomUUID().toString(),
    val operationType: TransferOperationType,
    val title: String,
    val sourcePaths: List<String>,
    val destinationPath: String,
    val currentFileName: String = "",
    val completedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val completedItems: Int = 0,
    val totalItems: Int = sourcePaths.size,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = 0L,
    val status: TransferStatus = TransferStatus.QUEUED,
    val errorMessage: String? = null,
    val partialReport: String? = null
) {
    val progressFraction: Float
        get() = when {
            status == TransferStatus.COMPLETED -> 1f
            totalBytes > 0L -> (completedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            totalItems > 0 -> (completedItems.toFloat() / totalItems.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

class TransferManager(
    private val context: Context,
    private val storageProvider: UnifiedStorageProvider,
    private val archiveManager: ArchiveManager,
    private val historyRepository: TransferHistoryRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _tasks = MutableStateFlow<List<TransferTaskState>>(emptyList())
    val tasks: StateFlow<List<TransferTaskState>> = _tasks.asStateFlow()

    private val _activeConflict = MutableStateFlow<ConflictPromptState?>(null)
    val activeConflict: StateFlow<ConflictPromptState?> = _activeConflict.asStateFlow()

    private val pausedTasks = mutableSetOf<String>()
    private val cancelledTasks = mutableSetOf<String>()
    private val runningJobs = mutableMapOf<String, Job>()
    private var pendingConflictDeferred: CompletableDeferred<ConflictStrategy>? = null
    private var applyToAllStrategy: ConflictStrategy? = null

    fun enqueueCopyOrMove(
        sources: List<String>,
        destinationDir: String,
        isMove: Boolean
    ): String {
        val op = if (isMove) TransferOperationType.MOVE else TransferOperationType.COPY
        val label = if (isMove) "Move ${sources.size} item(s)" else "Copy ${sources.size} item(s)"
        val task = TransferTaskState(
            operationType = op,
            title = label,
            sourcePaths = sources,
            destinationPath = PathUtils.normalize(destinationDir)
        )
        enqueueTask(task) { runCopyOrMove(task.id, sources, PathUtils.normalize(destinationDir), isMove) }
        return task.id
    }

    fun enqueueDelete(paths: List<String>): String {
        val task = TransferTaskState(
            operationType = TransferOperationType.DELETE,
            title = "Delete ${paths.size} item(s)",
            sourcePaths = paths,
            destinationPath = ""
        )
        enqueueTask(task) { runDelete(task.id, paths) }
        return task.id
    }

    fun enqueueExtract(
        archivePath: String,
        destinationDir: String,
        selectedEntries: Set<String>? = null,
        password: String? = null
    ): String {
        val task = TransferTaskState(
            operationType = TransferOperationType.EXTRACT,
            title = "Extract ${PathUtils.nameOf(archivePath)}",
            sourcePaths = listOf(archivePath),
            destinationPath = PathUtils.normalize(destinationDir),
            totalItems = selectedEntries?.size ?: 1
        )
        enqueueTask(task) { runExtract(task.id, archivePath, PathUtils.normalize(destinationDir), selectedEntries, password) }
        return task.id
    }

    fun enqueueCompress(
        sources: List<String>,
        destinationArchivePath: String,
        format: ArchiveFormat,
        level: ArchiveCompressionLevel,
        password: String?
    ): String {
        val task = TransferTaskState(
            operationType = TransferOperationType.COMPRESS,
            title = "Create ${PathUtils.nameOf(destinationArchivePath)}",
            sourcePaths = sources,
            destinationPath = PathUtils.normalize(destinationArchivePath)
        )
        enqueueTask(task) {
            runCompress(task.id, sources, PathUtils.normalize(destinationArchivePath), format, level, password)
        }
        return task.id
    }

    fun pauseTask(taskId: String) {
        pausedTasks.add(taskId)
        updateTask(taskId) { it.copy(status = TransferStatus.PAUSED, speedBytesPerSec = 0L) }
    }

    fun resumeTask(taskId: String) {
        pausedTasks.remove(taskId)
        updateTask(taskId) {
            if (it.status == TransferStatus.PAUSED) it.copy(status = TransferStatus.RUNNING) else it
        }
    }

    fun cancelTask(taskId: String) {
        cancelledTasks.add(taskId)
        pausedTasks.remove(taskId)
        runningJobs[taskId]?.cancel()
        if (_activeConflict.value?.taskId == taskId) {
            pendingConflictDeferred?.complete(ConflictStrategy.CANCEL)
            _activeConflict.value = null
        }
        updateTask(taskId) {
            val report = if (it.completedItems > 0) {
                "Cancelled after completing ${it.completedItems}/${it.totalItems} item(s)."
            } else {
                "Cancelled before completion."
            }
            it.copy(status = TransferStatus.CANCELLED, speedBytesPerSec = 0L, partialReport = report)
        }
    }

    fun resolveConflict(strategy: ConflictStrategy, applyToAll: Boolean) {
        if (applyToAll && strategy != ConflictStrategy.ASK) {
            applyToAllStrategy = strategy
        }
        pendingConflictDeferred?.complete(strategy)
        _activeConflict.value = null
    }

    fun clearCompleted() {
        _tasks.update { list ->
            list.filterNot {
                it.status == TransferStatus.COMPLETED ||
                    it.status == TransferStatus.CANCELLED ||
                    it.status == TransferStatus.FAILED ||
                    it.status == TransferStatus.PARTIAL_INTERRUPTED
            }
        }
    }

    private fun enqueueTask(task: TransferTaskState, block: suspend () -> Unit) {
        _tasks.update { listOf(task) + it }
        val job = scope.launch {
            XplorForegroundService.updateOrStart(context, task.title, "Starting...", 0)
            try {
                block()
            } finally {
                runningJobs.remove(task.id)
                persistHistory(task.id)
                val anyActive = _tasks.value.any {
                    it.status == TransferStatus.RUNNING ||
                        it.status == TransferStatus.PAUSED ||
                        it.status == TransferStatus.AWAITING_CONFLICT
                }
                if (!anyActive) {
                    XplorForegroundService.stop(context)
                }
            }
        }
        runningJobs[task.id] = job
    }

    private suspend fun runCopyOrMove(taskId: String, sources: List<String>, destDir: String, isMove: Boolean) {
        applyToAllStrategy = null
        updateTask(taskId) { it.copy(status = TransferStatus.RUNNING) }

        var totalBytes = 0L
        for (src in sources) {
            val st = storageProvider.stat(src)
            if (st != null) {
                totalBytes += if (st.isDirectory) {
                    storageProvider.calculateFolderSize(src).getOrNull()?.totalSizeBytes ?: 0L
                } else {
                    st.sizeBytes
                }
            }
        }

        // Pre-flight storage space check (for copy or cross-volume move)
        val overview = storageProvider.getStorageOverview()
        if (totalBytes > 0 && overview.freeBytes > 0 && totalBytes > overview.freeBytes) {
            val err = XplorError.insufficientStorage(totalBytes, overview.freeBytes)
            updateTask(taskId) { it.copy(status = TransferStatus.FAILED, errorMessage = err.message) }
            return
        }

        updateTask(taskId) { it.copy(totalBytes = totalBytes) }
        storageProvider.createDirectory(destDir)

        var baseCopied = 0L
        var completedItems = 0
        val completedNames = mutableListOf<String>()
        val failedNames = mutableListOf<String>()
        val startMillis = System.currentTimeMillis()

        try {
            for (src in sources) {
                checkControl(taskId)
                val name = PathUtils.nameOf(src)
                var targetPath = PathUtils.join(destDir, name)

                if (storageProvider.exists(targetPath)) {
                    val strategy = resolveConflictFor(taskId, src, targetPath)
                    when (strategy) {
                        ConflictStrategy.SKIP -> {
                            completedItems++
                            updateTask(taskId) { it.copy(completedItems = completedItems) }
                            continue
                        }
                        ConflictStrategy.CANCEL -> throw CancellationException("Cancelled on conflict")
                        ConflictStrategy.RENAME -> {
                            val existing = storageProvider.list(destDir).entries.map { it.name }.toSet()
                            val unique = PathUtils.uniqueConflictName(existing, name)
                            targetPath = PathUtils.join(destDir, unique)
                        }
                        ConflictStrategy.REPLACE, ConflictStrategy.ASK -> {
                            if (PathUtils.normalize(src) == PathUtils.normalize(targetPath)) {
                                completedItems++
                                continue
                            }
                            storageProvider.delete(targetPath)
                        }
                    }
                }

                updateTask(taskId) { it.copy(currentFileName = name) }
                val entrySize = storageProvider.stat(src)?.let {
                    if (it.isDirectory) storageProvider.calculateFolderSize(src).getOrNull()?.totalSizeBytes ?: 0L else it.sizeBytes
                } ?: 0L

                val opRes = if (isMove) {
                    storageProvider.move(
                        source = src,
                        destination = targetPath,
                        onProgress = { cur, _ -> reportProgress(taskId, name, baseCopied + cur, totalBytes, startMillis) },
                        checkControl = { checkControl(taskId) }
                    )
                } else {
                    storageProvider.copy(
                        source = src,
                        destination = targetPath,
                        onProgress = { cur, _ -> reportProgress(taskId, name, baseCopied + cur, totalBytes, startMillis) },
                        checkControl = { checkControl(taskId) }
                    )
                }

                if (opRes.isSuccess) {
                    baseCopied += entrySize
                    completedItems++
                    completedNames += name
                    updateTask(taskId) {
                        it.copy(completedBytes = baseCopied.coerceAtMost(totalBytes.coerceAtLeast(baseCopied)), completedItems = completedItems)
                    }
                } else {
                    failedNames += "$name (${opRes.exceptionOrNull()?.message ?: "failed"})"
                }
            }

            if (failedNames.isEmpty()) {
                updateTask(taskId) {
                    it.copy(
                        status = TransferStatus.COMPLETED,
                        completedBytes = totalBytes,
                        completedItems = sources.size,
                        speedBytesPerSec = 0L,
                        etaSeconds = 0L
                    )
                }
            } else {
                updateTask(taskId) {
                    it.copy(
                        status = TransferStatus.PARTIAL_INTERRUPTED,
                        errorMessage = "Some items could not be processed.",
                        partialReport = "Completed: ${completedNames.size}, Failed: ${failedNames.joinToString(", ")}",
                        speedBytesPerSec = 0L
                    )
                }
            }
        } catch (_: CancellationException) {
            updateTask(taskId) {
                it.copy(
                    status = TransferStatus.CANCELLED,
                    partialReport = "Completed ${completedNames.size} of ${sources.size} items before cancellation.",
                    speedBytesPerSec = 0L
                )
            }
        } catch (t: Throwable) {
            updateTask(taskId) {
                it.copy(
                    status = if (completedNames.isNotEmpty()) TransferStatus.PARTIAL_INTERRUPTED else TransferStatus.FAILED,
                    errorMessage = t.message ?: "Transfer failed",
                    partialReport = if (completedNames.isNotEmpty()) {
                        "Completed ${completedNames.size}/${sources.size}: ${completedNames.joinToString(", ")}"
                    } else null,
                    speedBytesPerSec = 0L
                )
            }
        }
    }

    private suspend fun runDelete(taskId: String, paths: List<String>) {
        updateTask(taskId) { it.copy(status = TransferStatus.RUNNING) }
        var done = 0
        val errors = mutableListOf<String>()
        try {
            for (path in paths) {
                checkControl(taskId)
                val name = PathUtils.nameOf(path)
                updateTask(taskId) { it.copy(currentFileName = name) }
                val res = storageProvider.delete(path)
                if (res.isSuccess) {
                    done++
                    updateTask(taskId) { it.copy(completedItems = done) }
                } else {
                    errors += "$name: ${res.exceptionOrNull()?.message}"
                }
            }
            updateTask(taskId) {
                if (errors.isEmpty()) {
                    it.copy(status = TransferStatus.COMPLETED, completedItems = paths.size)
                } else {
                    it.copy(
                        status = if (done > 0) TransferStatus.PARTIAL_INTERRUPTED else TransferStatus.FAILED,
                        errorMessage = errors.joinToString("; "),
                        partialReport = "Deleted $done of ${paths.size} items."
                    )
                }
            }
        } catch (_: CancellationException) {
            updateTask(taskId) {
                it.copy(status = TransferStatus.CANCELLED, partialReport = "Deleted $done of ${paths.size} items.")
            }
        }
    }

    private suspend fun runExtract(
        taskId: String,
        archivePath: String,
        destinationDir: String,
        selectedEntries: Set<String>?,
        password: String?
    ) {
        updateTask(taskId) { it.copy(status = TransferStatus.RUNNING) }
        val started = System.currentTimeMillis()
        val res = archiveManager.extractArchive(
            archivePath = archivePath,
            destinationDir = destinationDir,
            selectedEntries = selectedEntries,
            password = password,
            onProgress = { name, doneBytes, totalBytes ->
                reportProgress(taskId, name, doneBytes, totalBytes, started)
            },
            checkControl = { checkControl(taskId) }
        )
        res.onSuccess { count ->
            updateTask(taskId) {
                it.copy(
                    status = TransferStatus.COMPLETED,
                    completedItems = count,
                    totalItems = count.coerceAtLeast(1),
                    speedBytesPerSec = 0L,
                    etaSeconds = 0L
                )
            }
        }.onFailure { err ->
            updateTask(taskId) {
                it.copy(
                    status = if (err is CancellationException) TransferStatus.CANCELLED else TransferStatus.FAILED,
                    errorMessage = err.message ?: "Extraction failed",
                    speedBytesPerSec = 0L
                )
            }
        }
    }

    private suspend fun runCompress(
        taskId: String,
        sources: List<String>,
        destinationArchivePath: String,
        format: ArchiveFormat,
        level: ArchiveCompressionLevel,
        password: String?
    ) {
        updateTask(taskId) { it.copy(status = TransferStatus.RUNNING) }
        val started = System.currentTimeMillis()
        val res = archiveManager.createArchive(
            sourcePaths = sources,
            destinationArchivePath = destinationArchivePath,
            format = format,
            compressionLevel = level,
            password = password,
            onProgress = { name, doneBytes, totalBytes ->
                reportProgress(taskId, name, doneBytes, totalBytes, started)
            },
            checkControl = { checkControl(taskId) }
        )
        res.onSuccess {
            updateTask(taskId) {
                it.copy(status = TransferStatus.COMPLETED, completedItems = sources.size, speedBytesPerSec = 0L, etaSeconds = 0L)
            }
        }.onFailure { err ->
            updateTask(taskId) {
                it.copy(
                    status = if (err is CancellationException) TransferStatus.CANCELLED else TransferStatus.FAILED,
                    errorMessage = err.message ?: "Archive creation failed",
                    speedBytesPerSec = 0L
                )
            }
        }
    }

    private suspend fun resolveConflictFor(taskId: String, src: String, dst: String): ConflictStrategy {
        applyToAllStrategy?.let { return it }
        val deferred = CompletableDeferred<ConflictStrategy>()
        pendingConflictDeferred = deferred
        updateTask(taskId) { it.copy(status = TransferStatus.AWAITING_CONFLICT) }
        _activeConflict.value = ConflictPromptState(taskId, src, dst)
        val choice = deferred.await()
        updateTask(taskId) { it.copy(status = TransferStatus.RUNNING) }
        return choice
    }

    private suspend fun checkControl(taskId: String) {
        if (taskId in cancelledTasks) throw CancellationException("Task cancelled")
        while (taskId in pausedTasks) {
            if (taskId in cancelledTasks) throw CancellationException("Task cancelled while paused")
            delay(200)
        }
    }

    private fun reportProgress(taskId: String, fileName: String, done: Long, total: Long, startMillis: Long) {
        val elapsedSec = ((System.currentTimeMillis() - startMillis) / 1000.0).coerceAtLeast(0.25)
        val speed = (done / elapsedSec).toLong()
        val remaining = (total - done).coerceAtLeast(0L)
        val eta = if (speed > 0) remaining / speed else 0L
        updateTask(taskId) {
            it.copy(
                currentFileName = fileName,
                completedBytes = done,
                totalBytes = maxOf(total, done),
                speedBytesPerSec = speed,
                etaSeconds = eta
            )
        }
        val pct = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else -1
        XplorForegroundService.updateOrStart(context, "XPLOR Transfer", fileName, pct)
    }

    private fun updateTask(taskId: String, transform: (TransferTaskState) -> TransferTaskState) {
        _tasks.update { list -> list.map { if (it.id == taskId) transform(it) else it } }
    }

    private suspend fun persistHistory(taskId: String) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        historyRepository.record(
            TransferHistoryEntity(
                id = task.id,
                operationType = task.operationType.name,
                sourcePath = task.sourcePaths.firstOrNull() ?: "",
                destinationPath = task.destinationPath,
                totalBytes = task.totalBytes,
                completedBytes = task.completedBytes,
                completedItems = task.completedItems,
                totalItems = task.totalItems,
                status = task.status.name,
                errorMessage = task.errorMessage ?: task.partialReport
            )
        )
    }
}
