package com.rykocollection.app.ui

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.rykocollection.app.data.LibraryMigration
import java.util.concurrent.TimeUnit

/**
 * Periodic safety-net sync. User-triggered sync remains available immediately;
 * this worker only runs when a network connection is available.
 */
class AniListSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        if (AniListAuthStore.token(applicationContext).isNullOrBlank()) return Result.success()
        return try {
            LibraryMigration.migrateIfNeeded(applicationContext)
            LibraryStore.initialize(applicationContext)
            AniListSyncRepository(applicationContext).syncMyList()
            Result.success()
        } catch (error: Throwable) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            Result.retry()
        }
    }
}

object AniListSyncScheduler {
    private const val UNIQUE_WORK = "ryko-anilist-library-sync"

    fun schedule(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<AniListSyncWorker>(12, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            UNIQUE_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }
}
