package com.example.core.filesystem

import com.example.core.common.DirectoryListing
import com.example.core.common.DuplicateGroup
import com.example.core.common.FileComparisonResult
import com.example.core.common.FileEntry
import com.example.core.common.FolderStats
import com.example.core.common.StorageOverview
import java.io.InputStream
import java.io.OutputStream

interface FileSystemProvider {
    suspend fun list(path: String): DirectoryListing
    suspend fun stat(path: String): FileEntry?
    suspend fun exists(path: String): Boolean
    suspend fun createDirectory(path: String): Result<FileEntry>
    suspend fun createFile(path: String): Result<FileEntry>
    suspend fun delete(path: String): Result<Unit>
    suspend fun rename(source: String, destination: String): Result<FileEntry>
    suspend fun copy(
        source: String,
        destination: String,
        onProgress: suspend (copiedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
        checkControl: suspend () -> Unit = {}
    ): Result<Unit>

    suspend fun move(
        source: String,
        destination: String,
        onProgress: suspend (copiedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
        checkControl: suspend () -> Unit = {}
    ): Result<Unit>

    suspend fun readToStream(
        source: String,
        output: OutputStream,
        onProgress: suspend (Long) -> Unit = {},
        checkControl: suspend () -> Unit = {}
    ): Result<Unit>

    suspend fun writeFromStream(
        destination: String,
        input: InputStream,
        totalBytesHint: Long = -1L,
        onProgress: suspend (Long) -> Unit = {},
        checkControl: suspend () -> Unit = {}
    ): Result<Unit>

    suspend fun search(path: String, query: String): Result<List<FileEntry>>
    suspend fun calculateFolderSize(path: String): Result<FolderStats>
    suspend fun compareFiles(leftPath: String, rightPath: String): Result<FileComparisonResult>
    suspend fun findDuplicates(path: String): Result<List<DuplicateGroup>>
    suspend fun getStorageOverview(): StorageOverview
}
