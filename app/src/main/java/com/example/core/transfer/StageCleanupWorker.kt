package com.example.core.transfer

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.File

/**
 * WorkManager worker for background cleanup of staged temporary archive/transfer files.
 */
class StageCleanupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val cutoff = System.currentTimeMillis() - 6 * 3600_000L
        listOf("xplor_stage", "xplor_archive_build").forEach { dirName ->
            val dir = File(applicationContext.cacheDir, dirName)
            dir.listFiles()?.forEach { child ->
                if (child.lastModified() < cutoff) {
                    child.deleteRecursively()
                }
            }
        }
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            runCatching {
                val req = OneTimeWorkRequestBuilder<StageCleanupWorker>().build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    "xplor_stage_cleanup",
                    ExistingWorkPolicy.KEEP,
                    req
                )
            }
        }
    }
}
