package com.example.core.storage

import kotlinx.coroutines.flow.Flow

class BookmarkRepository(private val dao: BookmarkDao) {
    val bookmarks: Flow<List<BookmarkEntity>> = dao.observeAll()

    fun isBookmarked(path: String): Flow<Boolean> = dao.observeExists(path)

    suspend fun toggleBookmark(path: String, title: String, subtitle: String, currentlyBookmarked: Boolean) {
        if (currentlyBookmarked) {
            dao.deleteByPath(path)
        } else {
            dao.upsert(BookmarkEntity(path = path, title = title, subtitle = subtitle))
        }
    }

    suspend fun remove(path: String) = dao.deleteByPath(path)

    suspend fun add(path: String, title: String, subtitle: String) {
        dao.upsert(BookmarkEntity(path = path, title = title, subtitle = subtitle))
    }
}

class RecentFileRepository(private val dao: RecentFileDao) {
    val recentFiles: Flow<List<RecentFileEntity>> = dao.observeRecent()

    suspend fun recordAccess(path: String, name: String, sizeBytes: Long, isDirectory: Boolean, mimeType: String) {
        dao.upsert(
            RecentFileEntity(
                path = path,
                name = name,
                sizeBytes = sizeBytes,
                isDirectory = isDirectory,
                mimeType = mimeType,
                accessedAtMillis = System.currentTimeMillis()
            )
        )
    }

    suspend fun clear() = dao.clearAll()
}

class SafGrantRepository(private val dao: SafGrantDao) {
    val grants: Flow<List<SafGrantEntity>> = dao.observeAll()

    suspend fun getAll(): List<SafGrantEntity> = dao.getAll()

    suspend fun saveGrant(normalizedPath: String, treeUri: String) {
        dao.upsert(SafGrantEntity(normalizedPath = normalizedPath, treeUri = treeUri))
    }

    suspend fun removeGrant(normalizedPath: String) = dao.deleteByPath(normalizedPath)
}

class TransferHistoryRepository(private val dao: TransferHistoryDao) {
    val history: Flow<List<TransferHistoryEntity>> = dao.observeHistory()

    suspend fun record(item: TransferHistoryEntity) = dao.upsert(item)

    suspend fun clearFinished() = dao.clearFinished()
}
