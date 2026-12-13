package com.example.core.storage

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        BookmarkEntity::class,
        RecentFileEntity::class,
        SafGrantEntity::class,
        TransferHistoryEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class XplorDatabase : RoomDatabase() {
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun recentFileDao(): RecentFileDao
    abstract fun safGrantDao(): SafGrantDao
    abstract fun transferHistoryDao(): TransferHistoryDao

    companion object {
        @Volatile
        private var INSTANCE: XplorDatabase? = null

        fun getInstance(context: Context): XplorDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    XplorDatabase::class.java,
                    "xplor_metadata.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
