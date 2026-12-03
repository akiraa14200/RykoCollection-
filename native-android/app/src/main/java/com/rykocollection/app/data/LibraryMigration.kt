package com.rykocollection.app.data

import android.content.Context
import com.rykocollection.app.ui.LibraryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Idempotently copies the legacy SharedPreferences library into Room.
 *
 * Legacy preferences are deliberately retained until the Room-backed store
 * has been fully verified in a later migration step. If the app closes during
 * this operation, the next launch safely retries the upsert.
 */
object LibraryMigration {
    private const val PREFS = "ryko_library_migration"
    private const val KEY_V1_COMPLETE = "shared_preferences_to_room_v1_complete"

    suspend fun migrateIfNeeded(context: Context): Int = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_V1_COMPLETE, false)) return@withContext 0

        val legacyEntries = LibraryStore.legacyEntries(appContext)
        val entities = legacyEntries.map { entry ->
            LibraryEntryEntity(
                mediaType = entry.type,
                provider = entry.provider,
                providerId = entry.providerId,
                localId = entry.id,
                title = entry.title,
                cover = entry.cover,
                format = entry.format,
                status = entry.status,
                progress = entry.progress,
                total = entry.total,
                savedAt = entry.savedAt,
                genresJson = JSONArray(entry.genres).toString(),
                score = entry.score,
                notes = entry.notes,
                repeatCount = entry.repeatCount,
                updatedAt = entry.updatedAt,
                progressVolumes = entry.progressVolumes,
                advancedScoresJson = JSONObject(entry.advancedScores).toString(),
                startedAtYear = entry.startedAtYear,
                startedAtMonth = entry.startedAtMonth,
                startedAtDay = entry.startedAtDay,
                completedAtYear = entry.completedAtYear,
                completedAtMonth = entry.completedAtMonth,
                completedAtDay = entry.completedAtDay,
                priority = entry.priority,
                isPrivate = entry.isPrivate,
                hiddenFromStatusLists = entry.hiddenFromStatusLists,
                customListsJson = JSONObject(entry.customLists).toString(),
                anilistEntryId = entry.anilistEntryId,
                scoreFormat = entry.scoreFormat,
                remoteUpdatedAt = entry.remoteUpdatedAt,
                localRevision = entry.localRevision,
                lastSyncedAt = entry.lastSyncedAt
            )
        }

        val dao = LibraryDatabase.get(appContext).libraryEntryDao()
        if (entities.isNotEmpty()) dao.upsertAll(entities)

        // Mark completion only after Room has accepted every entry.
        check(dao.count() >= entities.size) { "Library migration verification failed." }
        check(prefs.edit().putBoolean(KEY_V1_COMPLETE, true).commit()) {
            "Could not save Library migration completion marker."
        }
        entities.size
    }
}
