package com.rykocollection.app.ui

import android.content.Context
import android.util.Log
import androidx.compose.runtime.mutableIntStateOf
import com.rykocollection.app.data.LibraryDatabase
import com.rykocollection.app.data.LibraryEntryEntity
import com.rykocollection.app.data.AniListDeletionEntity
import com.rykocollection.app.data.SyncOperationEntity
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.Executors

@Serializable
data class LibraryActivity(
    val title: String,
    val action: String,
    val fromProgress: Int,
    val toProgress: Int,
    val status: String,
    val timestamp: Long
)

@Serializable
data class LibraryEntry(
    val id: Int,
    val type: String,
    val title: String,
    val cover: String,
    val format: String,
    val status: String,
    val progress: Int,
    val total: Int,
    val savedAt: Long,
    val genres: List<String> = emptyList(),
    val provider: String = "AniList",
    val providerId: String = id.toString(),
    val score: Double? = null,
    val notes: String? = null,
    val repeatCount: Int = 0,
    val updatedAt: Long = savedAt,
    val progressVolumes: Int = 0,
    val advancedScores: Map<String, Double> = emptyMap(),
    val startedAtYear: Int? = null,
    val startedAtMonth: Int? = null,
    val startedAtDay: Int? = null,
    val completedAtYear: Int? = null,
    val completedAtMonth: Int? = null,
    val completedAtDay: Int? = null,
    val priority: Int = 0,
    val isPrivate: Boolean = false,
    val hiddenFromStatusLists: Boolean = false,
    val customLists: Map<String, Boolean> = emptyMap(),
    val anilistEntryId: Int? = null,
    val scoreFormat: String = "POINT_100",
    val remoteUpdatedAt: Long = 0L,
    val localRevision: Long = 0L,
    val lastSyncedAt: Long = 0L,
    val dirty: Boolean = false,
    val deletedLocally: Boolean = false,
    val lastReadAt: Long? = null,
    val dirtyFields: Set<String> = emptySet()
)

/**
 * Room is the source of truth for library entries.
 *
 * The old SharedPreferences JSON is read only by the one-time migration (and
 * as a last-resort startup fallback if Room cannot be opened). It is never
 * overwritten or cleared, so a failed migration cannot destroy user data.
 * A small in-memory snapshot keeps the existing synchronous UI API intact;
 * every mutation is written through to Room on a single ordered IO dispatcher.
 */
object LibraryStore {
    val revision = mutableIntStateOf(0)

    private const val PREFS = "ryko_library_v1"
    private const val KEY_ENTRIES = "entries"
    private const val KEY_ANIME_ORDER = "anime_order"
    private const val KEY_MANGA_ORDER = "manga_order"
    private const val TAG = "RykoLibrary"

    @Volatile private var initialized = false
    private var cachedEntries: List<LibraryEntry> = emptyList()

    private val persistenceDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ryko-library-room").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val persistenceScope = CoroutineScope(SupervisorJob() + persistenceDispatcher)

    /**
     * Load the Room snapshot before rendering the app. If Room is temporarily
     * unavailable, show the untouched legacy data rather than an empty list.
     */
    suspend fun initialize(context: Context): Boolean {
        val appContext = context.applicationContext
        return withContext(Dispatchers.IO) {
            runCatching {
                val rows = LibraryDatabase.get(appContext).libraryEntryDao().getAll()
                rows.mapNotNull { it.toLibraryEntryOrNull() }
            }.fold(
                onSuccess = { roomEntries ->
                    synchronized(this@LibraryStore) {
                        cachedEntries = roomEntries
                        initialized = true
                        revision.intValue++
                    }
                    true
                },
                onFailure = { error ->
                    Log.e(TAG, "Room could not be opened; showing the preserved legacy Library for this session.", error)
                    val legacy = readLegacyEntries(appContext)
                    synchronized(this@LibraryStore) {
                        cachedEntries = legacy
                        initialized = true
                        revision.intValue++
                    }
                    false
                }
            )
        }
    }

    /** Wait until previously queued Room writes have completed before a sync reads the database. */
    suspend fun awaitPendingWrites() {
        withContext(persistenceDispatcher) { }
    }

    /** Used by the one-time migration; does not read the Room cache. */
    fun legacyEntries(context: Context): List<LibraryEntry> = readLegacyEntries(context)

    @Synchronized
    fun entries(context: Context, type: String? = null): List<LibraryEntry> {
        check(initialized) { "LibraryStore.initialize must complete before the Library is accessed." }
        val result = cachedEntries.filter { type == null || it.type == type }
        val orderKey = when (type) {
            "Anime" -> KEY_ANIME_ORDER
            "Manga" -> KEY_MANGA_ORDER
            else -> null
        }
        if (orderKey != null) {
            val rawOrder = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(orderKey, null)
            if (!rawOrder.isNullOrBlank()) {
                val orderedIds = runCatching { JSONArray(rawOrder) }.getOrElse { JSONArray() }
                val positions = (0 until orderedIds.length()).associate { index ->
                    orderedIds.optString(index) to index
                }
                return result.sortedWith(compareBy<LibraryEntry> {
                    positions["${it.provider}:${it.providerId}"] ?: positions[it.id.toString()] ?: Int.MAX_VALUE
                }.thenByDescending { it.savedAt })
            }
        }
        return result.sortedByDescending { it.savedAt }
    }

    @Synchronized
    fun saveOrder(context: Context, type: String, orderedIds: List<String>) {
        val key = when (type) {
            "Anime" -> KEY_ANIME_ORDER
            "Manga" -> KEY_MANGA_ORDER
            else -> return
        }
        val array = JSONArray()
        orderedIds.distinct().forEach { array.put(it) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(key, array.toString()).apply()
    }

    fun hasCustomOrder(context: Context, type: String): Boolean {
        val key = when (type) {
            "Anime" -> KEY_ANIME_ORDER
            "Manga" -> KEY_MANGA_ORDER
            else -> return false
        }
        return !context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(key, null).isNullOrBlank()
    }

    @Synchronized
    fun contains(context: Context, type: String, id: Int, provider: String = "AniList"): Boolean {
        check(initialized) { "LibraryStore.initialize must complete before the Library is accessed." }
        return cachedEntries.any {
            it.type == type && it.provider.equals(provider, true) && it.providerId == id.toString()
        }
    }

    @Synchronized
    fun save(context: Context, entry: LibraryEntry) {
        check(initialized) { "LibraryStore.initialize must complete before the Library is modified." }
        val previous = cachedEntries.firstOrNull { it.type == entry.type && it.provider.equals(entry.provider, true) && it.providerId == entry.providerId }
        cachedEntries = cachedEntries
            .filterNot { it.type == entry.type && it.provider.equals(entry.provider, true) && it.providerId == entry.providerId } +
            entry
        revision.intValue++
        if (previous == null) recordActivity(context, LibraryActivity(entry.title, "Added to library", 0, entry.progress, entry.status, System.currentTimeMillis()))
        enqueueUpsert(context, entry)
    }

    @Synchronized
    fun remove(context: Context, type: String, id: Int, provider: String = "AniList") {
        check(initialized) { "LibraryStore.initialize must complete before the Library is modified." }
        val providerId = id.toString()
        val removed = cachedEntries.firstOrNull {
            it.type == type && it.provider.equals(provider, true) && it.providerId == providerId
        }
        cachedEntries = cachedEntries.filterNot {
            it.type == type && it.provider.equals(provider, true) && it.providerId == providerId
        }
        revision.intValue++
        val appContext = context.applicationContext
        persistenceScope.launch {
            runCatching {
                val database = LibraryDatabase.get(appContext)
                database.withTransaction {
                    database.syncOutboxDao().completeForEntry("$type:${provider.lowercase()}:$providerId")
                    if (removed != null && removed.provider.equals("AniList", true)) {
                        database.aniListDeletionDao().enqueue(
                            AniListDeletionEntity(
                                mediaType = type,
                                provider = removed.provider,
                                providerId = removed.providerId,
                                anilistEntryId = removed.anilistEntryId,
                                queuedAt = System.currentTimeMillis()
                            )
                        )
                    }
                    database.libraryEntryDao().delete(type, provider, providerId)
                }
            }.onFailure { Log.e(TAG, "Could not persist a library deletion.", it) }
        }
    }

    /**
     * User edits are committed to Room and the durable outbox in one transaction.
     * The in-memory snapshot is updated first so Compose responds immediately.
     */
    @Synchronized
    fun update(context: Context, entry: LibraryEntry) {
        check(initialized) { "LibraryStore.initialize must complete before the Library is modified." }
        val now = System.currentTimeMillis()
        val previous = cachedEntries.firstOrNull {
            it.type == entry.type && it.provider.equals(entry.provider, true) && it.providerId == entry.providerId
        }
        val updated = entry.copy(
            updatedAt = now,
            localRevision = maxOf(entry.localRevision, previous?.localRevision ?: 0L) + 1L,
            dirty = true,
            lastReadAt = if (previous == null || previous.progress != entry.progress) now else entry.lastReadAt ?: previous.lastReadAt,
            dirtyFields = (previous?.dirtyFields.orEmpty() + buildSet {
                if (previous == null || previous.progress != entry.progress) add("progress")
                if (previous == null || previous.status != entry.status) add("status")
                if (previous == null || previous.score != entry.score) add("score")
                if (previous == null || previous.advancedScores != entry.advancedScores) add("advancedScores")
                if (previous == null || previous.notes != entry.notes) add("notes")
                if (previous == null || previous.customLists != entry.customLists) add("customLists")
                if (previous == null || previous.progressVolumes != entry.progressVolumes) add("progressVolumes")
                if (previous == null || previous.repeatCount != entry.repeatCount) add("repeatCount")
                if (previous == null || previous.isPrivate != entry.isPrivate) add("isPrivate")
                if (previous == null || previous.hiddenFromStatusLists != entry.hiddenFromStatusLists) add("hiddenFromStatusLists")
                if (previous == null || previous.priority != entry.priority) add("priority")
                if (previous == null || previous.startedAtYear != entry.startedAtYear || previous.startedAtMonth != entry.startedAtMonth || previous.startedAtDay != entry.startedAtDay) add("startedAt")
                if (previous == null || previous.completedAtYear != entry.completedAtYear || previous.completedAtMonth != entry.completedAtMonth || previous.completedAtDay != entry.completedAtDay) add("completedAt")
            })
        )
        cachedEntries = cachedEntries.filterNot {
            it.type == updated.type && it.provider.equals(updated.provider, true) && it.providerId == updated.providerId
        } + updated
        if (previous != null && (previous.progress != updated.progress || previous.status != updated.status)) {
            recordActivity(context, LibraryActivity(
                updated.title,
                if (previous.status != updated.status) "Status changed" else "Progress updated",
                previous.progress, updated.progress, updated.status, now
            ))
        }
        revision.intValue++

        val appContext = context.applicationContext
        val entity = updated.toEntity()
        val entryKey = "${updated.type}:${updated.provider.lowercase()}:${updated.providerId}"
        val operation = if (updated.provider.equals("AniList", true)) SyncOperationEntity(
            operationId = java.util.UUID.randomUUID().toString(),
            entryKey = entryKey,
            mediaType = updated.type,
            provider = updated.provider,
            providerId = updated.providerId,
            operationType = "UPDATE",
            payloadJson = Json.encodeToString(updated),
            createdAt = now
        ) else null
        persistenceScope.launch {
            runCatching {
                val database = LibraryDatabase.get(appContext)
                database.withTransaction {
                    database.libraryEntryDao().upsert(entity)
                    operation?.let {
                        database.syncOutboxDao().completeForEntry(entryKey)
                        database.syncOutboxDao().enqueue(it)
                    }
                }
            }.onFailure { Log.e(TAG, "Could not atomically persist the library edit and sync operation.", it) }
        }
    }

    suspend fun pendingOutboxCount(context: Context): Int =
        LibraryDatabase.get(context.applicationContext).syncOutboxDao().count()

    private fun enqueueUpsert(context: Context, entry: LibraryEntry) {
        val appContext = context.applicationContext
        val entity = entry.toEntity()
        persistenceScope.launch {
            runCatching {
                val database = LibraryDatabase.get(appContext)
                database.withTransaction {
                    if (entry.provider.equals("AniList", true)) {
                        database.aniListDeletionDao().cancelForEntry(entry.type, entry.provider, entry.providerId)
                    }
                    database.libraryEntryDao().upsert(entity)
                }
            }.onFailure { Log.e(TAG, "Could not save a library entry to Room.", it) }
        }
    }

    private fun recordActivity(appContext: Context, activity: LibraryActivity) {
        runCatching {
            val prefs = appContext.applicationContext.getSharedPreferences("ryko_library_activity", Context.MODE_PRIVATE)
            val array = runCatching { JSONArray(prefs.getString("events", "[]")) }.getOrElse { JSONArray() }
            val item = JSONObject().put("title", activity.title).put("action", activity.action)
                .put("fromProgress", activity.fromProgress).put("toProgress", activity.toProgress)
                .put("status", activity.status).put("timestamp", activity.timestamp)
            val next = JSONArray().put(item)
            for (index in 0 until minOf(array.length(), 199)) next.put(array.optJSONObject(index))
            prefs.edit().putString("events", next.toString()).apply()
        }.onFailure { Log.w(TAG, "Could not save library activity.", it) }
    }

    fun activityHistory(context: Context): List<LibraryActivity> {
        val array = runCatching {
            JSONArray(context.applicationContext.getSharedPreferences("ryko_library_activity", Context.MODE_PRIVATE)
                .getString("events", "[]"))
        }.getOrElse { JSONArray() }
        return (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.let { item ->
                LibraryActivity(item.optString("title"), item.optString("action"),
                    item.optInt("fromProgress"), item.optInt("toProgress"),
                    item.optString("status"), item.optLong("timestamp"))
            }
        }.sortedByDescending { it.timestamp }
    }

    suspend fun exportBackup(context: Context): String {
        awaitPendingWrites()
        val payload = JSONObject()
            .put("format", "RykoCollectionLibrary")
            .put("version", 1)
            .put("exportedAt", System.currentTimeMillis())
            .put("entries", JSONArray(Json.encodeToString(entries(context))))
            .put("activity", JSONArray(activityHistory(context).map { activity ->
                JSONObject().put("title", activity.title).put("action", activity.action)
                    .put("fromProgress", activity.fromProgress).put("toProgress", activity.toProgress)
                    .put("status", activity.status).put("timestamp", activity.timestamp)
            }))
        return payload.toString(2)
    }

    suspend fun restoreBackup(context: Context, raw: String): Int {
        val payload = JSONObject(raw)
        require(payload.optString("format") == "RykoCollectionLibrary") { "This is not a RykoCollection library backup." }
        require(payload.optInt("version") == 1) { "Unsupported backup version." }
        val entriesJson = payload.optJSONArray("entries") ?: error("Backup has no library entries.")
        val restored = Json.decodeFromString<List<LibraryEntry>>(entriesJson.toString())
        restored.forEach { save(context, it.copy(dirty = false, dirtyFields = emptySet())) }
        payload.optJSONArray("activity")?.let { activity ->
            context.applicationContext.getSharedPreferences("ryko_library_activity", Context.MODE_PRIVATE)
                .edit().putString("events", activity.toString()).apply()
        }
        awaitPendingWrites()
        return restored.size
    }

    private fun readLegacyEntries(context: Context): List<LibraryEntry> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ENTRIES, "[]") ?: "[]"
        val array = runCatching { JSONArray(raw) }.getOrElse { JSONArray() }
        val result = mutableListOf<LibraryEntry>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val entry = runCatching {
                LibraryEntry(
                    id = item.optInt("id"),
                    type = item.optString("type"),
                    title = item.optString("title"),
                    cover = item.optString("cover"),
                    format = item.optString("format"),
                    status = item.optString("status"),
                    progress = item.optInt("progress"),
                    total = item.optInt("total"),
                    savedAt = item.optLong("savedAt"),
                    genres = item.optJSONArray("genres")?.let { values ->
                        (0 until values.length()).mapNotNull { genreIndex ->
                            values.optString(genreIndex).takeIf(String::isNotBlank)
                        }
                    }.orEmpty(),
                    provider = item.optString("provider", "AniList").ifBlank { "AniList" },
                    providerId = item.optString("providerId").ifBlank { item.optInt("id").toString() },
                    score = if (item.isNull("score")) null else item.optDouble("score"),
                    notes = item.optString("notes").takeIf { it.isNotBlank() },
                    repeatCount = item.optInt("repeatCount"),
                    updatedAt = item.optLong("updatedAt", item.optLong("savedAt")),
                    progressVolumes = item.optInt("progressVolumes"),
                    advancedScores = parseDoubleMap(item.opt("advancedScores")),
                    startedAtYear = item.optInt("startedAtYear").takeIf { it > 0 },
                    startedAtMonth = item.optInt("startedAtMonth").takeIf { it > 0 },
                    startedAtDay = item.optInt("startedAtDay").takeIf { it > 0 },
                    completedAtYear = item.optInt("completedAtYear").takeIf { it > 0 },
                    completedAtMonth = item.optInt("completedAtMonth").takeIf { it > 0 },
                    completedAtDay = item.optInt("completedAtDay").takeIf { it > 0 },
                    priority = item.optInt("priority"),
                    isPrivate = item.optBoolean("isPrivate"),
                    hiddenFromStatusLists = item.optBoolean("hiddenFromStatusLists"),
                    customLists = parseBooleanMap(item.opt("customLists")),
                    anilistEntryId = item.optInt("anilistEntryId").takeIf { it > 0 },
                    scoreFormat = item.optString("scoreFormat", "POINT_100"),
                    remoteUpdatedAt = item.optLong("remoteUpdatedAt"),
                    localRevision = item.optLong("localRevision"),
                    lastSyncedAt = item.optLong("lastSyncedAt")
                )
            }.getOrNull() ?: continue
            result.add(entry)
        }
        return result.sortedByDescending { it.savedAt }
    }

    private fun parseDoubleMap(raw: Any?): Map<String, Double> {
        if (raw == null || raw == JSONObject.NULL) return emptyMap()
        if (raw is JSONObject) return raw.keys().asSequence().associateWith { raw.optDouble(it) }
        if (raw is JSONArray) return (0 until raw.length()).associate { it.toString() to raw.optDouble(it) }
        val text = raw.toString()
        return runCatching {
            if (text.trimStart().startsWith("[")) {
                val array = JSONArray(text)
                (0 until array.length()).associate { it.toString() to array.optDouble(it) }
            } else {
                val obj = JSONObject(text)
                obj.keys().asSequence().associateWith { obj.optDouble(it) }
            }
        }.getOrDefault(emptyMap())
    }

    private fun parseBooleanMap(raw: Any?): Map<String, Boolean> {
        if (raw == null || raw == JSONObject.NULL) return emptyMap()
        if (raw is JSONObject) return raw.keys().asSequence().associateWith { raw.optBoolean(it) }
        if (raw is JSONArray) return (0 until raw.length()).mapNotNull { raw.optString(it).takeIf(String::isNotBlank) }.associateWith { true }
        val text = raw.toString()
        return runCatching {
            if (text.trimStart().startsWith("[")) {
                val array = JSONArray(text)
                (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }.associateWith { true }
            } else {
                val obj = JSONObject(text)
                obj.keys().asSequence().associateWith { obj.optBoolean(it) }
            }
        }.getOrDefault(emptyMap())
    }
    private fun LibraryEntry.toEntity() = LibraryEntryEntity(
        mediaType = type,
        provider = provider,
        providerId = providerId,
        localId = id,
        title = title,
        cover = cover,
        format = format,
        status = status,
        progress = progress,
        total = total,
        savedAt = savedAt,
        genresJson = JSONArray(genres.distinct()).toString(),
        score = score,
        notes = notes,
        repeatCount = repeatCount,
        updatedAt = updatedAt,
        progressVolumes = progressVolumes,
        advancedScoresJson = JSONObject(advancedScores).toString(),
        startedAtYear = startedAtYear,
        startedAtMonth = startedAtMonth,
        startedAtDay = startedAtDay,
        completedAtYear = completedAtYear,
        completedAtMonth = completedAtMonth,
        completedAtDay = completedAtDay,
        priority = priority,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customListsJson = JSONObject(customLists).toString(),
        anilistEntryId = anilistEntryId,
        scoreFormat = scoreFormat,
        remoteUpdatedAt = remoteUpdatedAt,
        localRevision = localRevision,
        lastSyncedAt = lastSyncedAt,
        dirty = dirty,
        deletedLocally = deletedLocally,
        lastReadAt = lastReadAt,
        dirtyFieldsJson = JSONArray(dirtyFields.sorted()).toString()
    )

    private fun LibraryEntryEntity.toLibraryEntryOrNull(): LibraryEntry? = runCatching {
        LibraryEntry(
            id = localId,
            type = mediaType,
            title = title,
            cover = cover,
            format = format,
            status = status,
            progress = progress,
            total = total,
            savedAt = savedAt,
            genres = runCatching {
                val values = JSONArray(genresJson)
                (0 until values.length()).mapNotNull { values.optString(it).takeIf(String::isNotBlank) }
            }.getOrDefault(emptyList()),
            provider = provider,
            providerId = providerId,
            score = score,
            notes = notes,
            repeatCount = repeatCount,
            updatedAt = updatedAt,
            progressVolumes = progressVolumes,
            advancedScores = parseDoubleMap(advancedScoresJson),
            startedAtYear = startedAtYear,
            startedAtMonth = startedAtMonth,
            startedAtDay = startedAtDay,
            completedAtYear = completedAtYear,
            completedAtMonth = completedAtMonth,
            completedAtDay = completedAtDay,
            priority = priority,
            isPrivate = isPrivate,
            hiddenFromStatusLists = hiddenFromStatusLists,
            customLists = parseBooleanMap(customListsJson),
            anilistEntryId = anilistEntryId,
            scoreFormat = scoreFormat,
            remoteUpdatedAt = remoteUpdatedAt,
            localRevision = localRevision,
            lastSyncedAt = lastSyncedAt,
            dirty = dirty,
            deletedLocally = deletedLocally,
            lastReadAt = lastReadAt,
            dirtyFields = runCatching {
                val values = JSONArray(dirtyFieldsJson)
                (0 until values.length()).mapNotNull { values.optString(it).takeIf(String::isNotBlank) }.toSet()
            }.getOrDefault(emptySet())
        )
    }.getOrNull()
}
