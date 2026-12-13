package com.example.core.storage

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "bookmarks")
data class BookmarkEntity(
    @PrimaryKey val path: String,
    val title: String,
    val subtitle: String,
    val isPinned: Boolean = true,
    val createdAtMillis: Long = System.currentTimeMillis()
)

@Entity(tableName = "recent_files")
data class RecentFileEntity(
    @PrimaryKey val path: String,
    val name: String,
    val sizeBytes: Long,
    val isDirectory: Boolean,
    val mimeType: String,
    val accessedAtMillis: Long = System.currentTimeMillis()
)

@Entity(tableName = "saf_grants")
data class SafGrantEntity(
    @PrimaryKey val normalizedPath: String,
    val treeUri: String,
    val grantedAtMillis: Long = System.currentTimeMillis()
)

@Entity(tableName = "transfer_history")
data class TransferHistoryEntity(
    @PrimaryKey val id: String,
    val operationType: String,
    val sourcePath: String,
    val destinationPath: String,
    val totalBytes: Long,
    val completedBytes: Long,
    val completedItems: Int,
    val totalItems: Int,
    val status: String,
    val errorMessage: String? = null,
    val updatedAtMillis: Long = System.currentTimeMillis()
)
