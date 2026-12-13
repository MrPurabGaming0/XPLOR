package com.example.core.storage

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks ORDER BY createdAtMillis DESC")
    fun observeAll(): Flow<List<BookmarkEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM bookmarks WHERE path = :path)")
    fun observeExists(path: String): Flow<Boolean>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE path = :path")
    suspend fun deleteByPath(path: String)
}

@Dao
interface RecentFileDao {
    @Query("SELECT * FROM recent_files ORDER BY accessedAtMillis DESC LIMIT 50")
    fun observeRecent(): Flow<List<RecentFileEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: RecentFileEntity)

    @Query("DELETE FROM recent_files")
    suspend fun clearAll()
}

@Dao
interface SafGrantDao {
    @Query("SELECT * FROM saf_grants")
    fun observeAll(): Flow<List<SafGrantEntity>>

    @Query("SELECT * FROM saf_grants")
    suspend fun getAll(): List<SafGrantEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(grant: SafGrantEntity)

    @Query("DELETE FROM saf_grants WHERE normalizedPath = :path")
    suspend fun deleteByPath(path: String)
}

@Dao
interface TransferHistoryDao {
    @Query("SELECT * FROM transfer_history ORDER BY updatedAtMillis DESC LIMIT 100")
    fun observeHistory(): Flow<List<TransferHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: TransferHistoryEntity)

    @Query("DELETE FROM transfer_history WHERE status IN ('COMPLETED', 'CANCELLED', 'FAILED')")
    suspend fun clearFinished()
}
