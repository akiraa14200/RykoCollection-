package com.rykocollection.app.ui

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.OneTimeWorkRequestBuilder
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
            LibraryStore.awaitPendingWrites()
            LibraryMigration.migrateIfNeeded(applicationContext)
            LibraryStore.initialize(applicationContext)
            AniListSyncRepository(applicationContext).syncMyList()
            Result.success()
        } catch (error: Throwable) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            Log.e("RykoAniListSync", "Background AniList two-way sync failed; WorkManager will retry.", error)
            Result.retry()
        }
    }
}

object AniListSyncScheduler {
    private const val UNIQUE_WORK = "ryko-anilist-library-sync"
    private const val UNIQUE_IMMEDIATE_WORK = "ryko-anilist-library-sync-immediate"

    /** Queue a one-time sync after a user changes an AniList-owned library entry. */
    fun syncSoon(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<AniListSyncWorker>()
            // Progress taps are optimistic in Room; wait briefly so rapid edits
            // collapse into one sync of the latest entry state.
            .setInitialDelay(5, TimeUnit.SECONDS)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            UNIQUE_IMMEDIATE_WORK,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun schedule(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        // Android WorkManager's minimum supported periodic interval is 15 minutes.
        val request = PeriodicWorkRequestBuilder<AniListSyncWorker>(15, TimeUnit.MINUTES)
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
