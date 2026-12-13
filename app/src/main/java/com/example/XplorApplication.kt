package com.example

import android.app.Application
import android.content.Context
import com.example.core.adb.AdbEngine
import com.example.core.archive.ArchiveManager
import com.example.core.filesystem.AdbStorageProvider
import com.example.core.filesystem.NormalStorageProvider
import com.example.core.filesystem.UnifiedStorageProvider
import com.example.core.service.XplorForegroundService
import com.example.core.storage.BookmarkRepository
import com.example.core.storage.RecentFileRepository
import com.example.core.storage.SafGrantRepository
import com.example.core.storage.TransferHistoryRepository
import com.example.core.storage.XplorDatabase
import com.example.core.storage.XplorPreferences
import com.example.core.transfer.StageCleanupWorker
import com.example.core.transfer.TransferManager

class XplorContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: XplorDatabase = XplorDatabase.getInstance(appContext)
    val preferences: XplorPreferences = XplorPreferences(appContext)

    val bookmarkRepository = BookmarkRepository(database.bookmarkDao())
    val recentFileRepository = RecentFileRepository(database.recentFileDao())
    val safGrantRepository = SafGrantRepository(database.safGrantDao())
    val transferHistoryRepository = TransferHistoryRepository(database.transferHistoryDao())

    val adbEngine = AdbEngine(appContext, preferences)
    val normalStorageProvider = NormalStorageProvider(appContext, safGrantRepository)
    val adbStorageProvider = AdbStorageProvider(adbEngine)
    val unifiedStorageProvider = UnifiedStorageProvider(appContext, normalStorageProvider, adbStorageProvider)

    val archiveManager = ArchiveManager(appContext, unifiedStorageProvider)
    val transferManager = TransferManager(appContext, unifiedStorageProvider, archiveManager, transferHistoryRepository)
}

class XplorApplication : Application() {
    lateinit var container: XplorContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = XplorContainer(this)
        XplorForegroundService.createChannel(this)
        StageCleanupWorker.schedule(this)
    }
}
