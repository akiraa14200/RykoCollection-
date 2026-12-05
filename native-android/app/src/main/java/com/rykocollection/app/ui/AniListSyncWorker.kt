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
import androidx.work.workDataOf
import com.rykocollection.app.data.LibraryMigration
import java.util.concurrent.TimeUnit

private const val INPUT_FULL_RECONCILIATION = "full_reconciliation"

/**
 * Local edits use the durable outbox fast path. Full reconciliation is reserved
 * for explicit refreshes, first connection, and a low-frequency safety net.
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
            val repository = AniListSyncRepository(applicationContext)
            if (inputData.getBoolean(INPUT_FULL_RECONCILIATION, false)) {
                repository.syncMyList()
            } else {
                repository.syncPendingChanges()
            }
            Result.success()
        } catch (error: Throwable) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            Log.e("RykoAniListSync", "Background AniList sync failed; WorkManager will retry.", error)
            Result.retry()
        }
    }
}

object AniListSyncScheduler {
    private const val UNIQUE_WORK = "ryko-anilist-library-sync"
    private const val UNIQUE_IMMEDIATE_WORK = "ryko-anilist-library-sync-immediate"

    /** Queue local outbox/deletion work unless a full reconciliation is requested. */
    fun syncSoon(context: Context, fullSync: Boolean = false) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<AniListSyncWorker>()
            .setInputData(workDataOf(INPUT_FULL_RECONCILIATION to fullSync))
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
        // Full reconciliation is a safety net, not an app-open polling loop.
        val request = PeriodicWorkRequestBuilder<AniListSyncWorker>(12, TimeUnit.HOURS)
            .setInputData(workDataOf(INPUT_FULL_RECONCILIATION to true))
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
