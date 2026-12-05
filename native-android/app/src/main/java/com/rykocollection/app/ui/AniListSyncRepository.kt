package com.rykocollection.app.ui

import com.rykocollection.app.data.AniListHttpClient

import android.content.Context
import com.rykocollection.app.data.LibraryDatabase
import com.rykocollection.app.data.AniListSyncConflictEntity
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val ANI_GRAPHQL = "https://graphql.anilist.co"

@Serializable private data class AniSyncRequest(val query: String, val variables: JsonObject = buildJsonObject {})
@Serializable private data class AniSyncEnvelope(val data: AniSyncData? = null, val errors: List<AniSyncError> = emptyList())
@Serializable private data class AniSyncError(
    val message: String = "AniList request failed",
    val status: Int? = null,
    val validation: JsonObject? = null,
    val extensions: JsonObject? = null
)

private fun AniSyncError.displayMessage(): String {
    val details = validation?.entries?.mapNotNull { (field, value) ->
        val messages = when (value) {
            is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            is JsonPrimitive -> listOfNotNull(value.contentOrNull)
            else -> listOf(value.toString())
        }.filter { it.isNotBlank() }
        if (messages.isEmpty()) null else "$field: ${messages.joinToString("; ")}"
    }.orEmpty()
    return when {
        details.isNotEmpty() -> "AniList validation failed — ${details.joinToString(" · ")}"
        status == 401 || status == 403 -> "AniList rejected the connection. Reconnect your AniList account and try again."
        else -> message
    }
}
@Serializable private data class AniSyncData(
    val Viewer: AniSyncViewer? = null,
    val MediaListCollection: AniSyncCollection? = null,
    val MediaList: AniSyncEntry? = null
)
@Serializable private data class AniSyncMutationData(
    val SaveMediaListEntry: AniSyncEntry? = null,
    val DeleteMediaListEntry: AniSyncDeleted? = null
)
@Serializable private data class AniSyncMutationEnvelope(
    val data: AniSyncMutationData? = null,
    val errors: List<AniSyncError> = emptyList()
)
@Serializable private data class AniSyncDeleted(val deleted: Boolean = false)
data class AniListSaveConfirmation(
    val entry: LibraryEntry,
    val accountName: String,
    val anilistEntryId: Int,
    val updatedAt: Long
)
data class AniListSyncResult(
    val imported: Int,
    val uploaded: Int,
    val conflicts: Int,
    val failedDeletions: Int = 0
)
@Serializable private data class AniSyncViewer(
    val id: Int,
    val name: String? = null,
    val mediaListOptions: AniSyncListOptions? = null
)
@Serializable private data class AniSyncListOptions(
    val scoreFormat: String? = null,
    val animeList: AniSyncListTypeOptions? = null,
    val mangaList: AniSyncListTypeOptions? = null
)
@Serializable private data class AniSyncListTypeOptions(
    val advancedScoring: List<String> = emptyList(),
    val customLists: List<String> = emptyList()
)
@Serializable private data class AniSyncCollection(
    val lists: List<AniSyncList> = emptyList(),
    val hasNextChunk: Boolean = false
)
@Serializable private data class AniSyncList(val entries: List<AniSyncEntry> = emptyList())
@Serializable private data class AniSyncEntry(
    val id: Int,
    val mediaId: Int,
    val status: String? = null,
    val score: Double? = null,
    val progress: Int? = null,
    val progressVolumes: Int? = null,
    val advancedScores: Map<String, Double> = emptyMap(),
    val repeat: Int? = null,
    val notes: String? = null,
    val priority: Int? = null,
    @SerialName("private") val isPrivate: Boolean = false,
    val hiddenFromStatusLists: Boolean = false,
    val customLists: JsonElement? = null,
    val startedAt: AniSyncFuzzyDate? = null,
    val completedAt: AniSyncFuzzyDate? = null,
    val updatedAt: Long = 0,
    val media: AniSyncMedia
)
@Serializable private data class AniSyncFuzzyDate(
    val year: Int? = null,
    val month: Int? = null,
    val day: Int? = null
)
@Serializable private data class AniSyncMedia(
    val id: Int,
    val type: String? = null,
    val title: AniSyncTitle,
    val coverImage: AniSyncCover? = null,
    val format: String? = null,
    val episodes: Int? = null,
    val chapters: Int? = null,
    val genres: List<String> = emptyList()
)
@Serializable private data class AniSyncTitle(
    val english: String? = null,
    val romaji: String? = null,
    val native: String? = null
) {
    val display: String get() = english ?: romaji ?: native ?: "Untitled"
}
@Serializable private data class AniSyncCover(
    val large: String? = null,
    val extraLarge: String? = null
) {
    val url: String get() = extraLarge ?: large.orEmpty()
}


/**
 * AniList has returned customLists as null, a list of names, or an object
 * depending on the API response shape. Normalize all supported forms into
 * RykoCollection's stable local Boolean map.
 */
private fun JsonElement?.toLibraryCustomLists(): Map<String, Boolean> = when (this) {
    null, JsonNull -> emptyMap()
    is JsonArray -> mapNotNull { item ->
        (item as? JsonPrimitive)?.contentOrNull?.let { it to true }
    }.toMap()
    is JsonObject -> entries.mapNotNull { (name, value) ->
        (value as? JsonPrimitive)?.booleanOrNull?.let { name to it }
    }.toMap()
    else -> emptyMap()
}

/** Syncs AniList-owned entries only. Other providers are never uploaded. */
class AniListSyncRepository(private val context: Context) {
    private companion object {
        // Dashboard auto-import, manual sync, and WorkManager can otherwise
        // read/write the same AniList list concurrently.
        val operationMutex = Mutex()
    }

    suspend fun pendingConflicts(): List<AniListSyncConflictEntity> = LibraryDatabase.get(context).aniListSyncConflictDao().pending()

    suspend fun resolveConflict(conflictId: Long, keepLocal: Boolean): Boolean {
        val dao = LibraryDatabase.get(context).aniListSyncConflictDao()
        val conflict = dao.pending().firstOrNull { it.id == conflictId } ?: return false
        val savedLocalSnapshot = Json.decodeFromString<LibraryEntry>(conflict.localSnapshotJson)
        val currentLocal = LibraryStore.entries(context, conflict.mediaType).firstOrNull {
            it.provider.equals(conflict.provider, true) && it.providerId == conflict.providerId
        }
        if (currentLocal != null && currentLocal.updatedAt != savedLocalSnapshot.updatedAt) {
            throw IllegalStateException("This entry changed again. Sync once more before resolving this conflict.")
        }
        val local = currentLocal ?: savedLocalSnapshot
        if (keepLocal) {
            val token = AniListAuthStore.token(context) ?: throw IllegalStateException("Connect AniList before resolving conflicts.")
            val client = newClient()
            try {
                val viewer = fetchViewer(client, token)
                val options = viewer.mediaListOptions
                val listOptions = if (local.type == "Anime") options?.animeList else options?.mangaList
                val scoreFormat = options?.scoreFormat ?: local.scoreFormat
                val refreshed = saveEntryAndRefresh(client, token, viewer.id, local, scoreFormat, listOptions)
                if (!markSyncedIfUnchanged(local.type, local, refreshed, scoreFormat)) {
                    throw IllegalStateException("The local entry changed while resolving. The conflict has been kept.")
                }
            } finally { kotlin.Unit }
        } else {
            // This conflict card represents a score conflict. Keep the merged
            // progress/status/notes/custom-lists and apply only AniList's score.
            val remote = Json.decodeFromString<LibraryEntry>(conflict.remoteSnapshotJson)
            LibraryStore.update(context, local.copy(score = remote.score, scoreFormat = remote.scoreFormat))
            LibraryStore.awaitPendingWrites()
            if (!AniListAuthStore.token(context).isNullOrBlank()) {
                AniListSyncScheduler.syncSoon(context)
            }
        }
        dao.complete(conflict.id)
        return true
    }
    // Keep the legacy caller name, but route all pulls through the same
    // bidirectional merge engine so a refresh can never overwrite dirty fields.
    suspend fun importMyList(): Int = operationMutex.withLock { syncMyListLocked().imported }

    private suspend fun importMyListLocked(): Int {
        val token = AniListAuthStore.token(context)
            ?: throw IllegalStateException("Connect your AniList account before importing your list.")
        LibraryStore.awaitPendingWrites()
        val client = newClient()
        try {
            val viewer = fetchViewer(client, token)
            val scoreFormat = viewer.mediaListOptions?.scoreFormat ?: "POINT_100"
            var importedOrUpdated = 0
            val unresolved = LibraryDatabase.get(context).aniListSyncConflictDao().pending().map { it.mediaType + ":" + it.provider + ":" + it.providerId }.toSet()
            listOf("ANIME" to "Anime", "MANGA" to "Manga").forEach { (apiType, localType) ->
                val remoteEntries = fetchEntries(client, token, viewer.id, apiType)
                remoteEntries.forEach { remoteEntry ->
                    val existing = LibraryStore.entries(context, localType).firstOrNull {
                        it.provider.equals("AniList", true) && it.providerId == remoteEntry.mediaId.toString()
                    }
                    val conflictKey = localType + ":AniList:" + remoteEntry.mediaId
                    if (conflictKey !in unresolved && (existing == null || remoteEntry.updatedAt * 1000L > existing.updatedAt)) {
                        LibraryStore.save(
                            context,
                            remoteEntry.toLibraryEntry(localType, scoreFormat, existing?.savedAt)
                        )
                        importedOrUpdated++
                    }
                }
            }
            return importedOrUpdated
        } finally {
            client.close()
        }
    }

    /**
     * Fast path for local edits: upload only durable outbox entries and deletions.
     * It deliberately avoids downloading the complete remote library.
     */
    suspend fun syncPendingChanges(): AniListSyncResult =
        operationMutex.withLock { syncPendingChangesLocked() }

    private suspend fun syncPendingChangesLocked(): AniListSyncResult {
        LibraryStore.awaitPendingWrites()
        val database = LibraryDatabase.get(context)
        val outbox = database.syncOutboxDao()
        val deletionDao = database.aniListDeletionDao()
        val pendingOperations = outbox.pending().filter { it.provider.equals("AniList", true) }
        val pendingDeletions = deletionDao.pending().filter { it.provider.equals("AniList", true) }
        if (pendingOperations.isEmpty() && pendingDeletions.isEmpty()) {
            return AniListSyncResult(0, 0, pendingConflicts().size)
        }

        val token = AniListAuthStore.token(context)
            ?: throw IllegalStateException("Connect your AniList account before syncing pending changes.")
        val client = newClient()
        try {
            val viewer = fetchViewer(client, token)
            val options = viewer.mediaListOptions
            val scoreFormat = options?.scoreFormat ?: "POINT_100"
            var uploaded = 0

            pendingOperations.groupBy { it.entryKey }.forEach { (entryKey, operations) ->
                val latestOperation = operations.maxByOrNull { it.createdAt } ?: return@forEach
                val entry = LibraryStore.entries(context, latestOperation.mediaType).firstOrNull {
                    it.provider.equals("AniList", true) && it.providerId == latestOperation.providerId
                }
                if (entry == null) {
                    outbox.completeForEntry(entryKey)
                    return@forEach
                }

                try {
                    val listOptions = if (entry.type == "Manga") options?.mangaList else options?.animeList
                    val saved = saveEntryAndRefresh(client, token, viewer.id, entry, scoreFormat, listOptions)
                    if (!markSyncedIfUnchanged(entry.type, entry, saved, scoreFormat)) {
                        throw IllegalStateException("The local entry changed while it was syncing. It will be retried.")
                    }
                    uploaded++
                } catch (error: Throwable) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    outbox.recordFailure(latestOperation.operationId, error.message ?: "AniList update failed")
                    throw error
                }
            }

            pendingDeletions.forEach { deletion ->
                try {
                    val remoteEntryId = deletion.anilistEntryId ?: deletion.providerId.toIntOrNull()?.let { mediaId ->
                        fetchEntry(client, token, viewer.id, mediaId)?.id
                    }
                    if (remoteEntryId != null) deleteEntry(client, token, remoteEntryId)
                    deletionDao.complete(deletion.id)
                } catch (error: Throwable) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    deletionDao.recordFailure(deletion.id, error.message ?: "AniList deletion failed")
                    throw error
                }
            }

            return AniListSyncResult(0, uploaded, pendingConflicts().size)
        } finally {
            kotlin.Unit // Shared application HTTP client must remain open.
        }
    }

    /**
     * Full reconciliation is reserved for explicit refreshes and the periodic safety net.
     */
    suspend fun syncMyList(): AniListSyncResult = operationMutex.withLock { syncMyListLocked() }

    private suspend fun syncMyListLocked()    private suspend fun syncMyListLocked(): AniListSyncResult {
        val token = AniListAuthStore.token(context)
            ?: throw IllegalStateException("Connect your AniList account before syncing.")
        LibraryStore.awaitPendingWrites()
        val client = newClient()
        try {
            val viewer = fetchViewer(client, token)
            val options = viewer.mediaListOptions
            val scoreFormat = options?.scoreFormat ?: "POINT_100"
            var imported = 0
            var uploaded = 0
            var conflicts = 0
            var failedDeletions = 0
            val conflictDao = LibraryDatabase.get(context).aniListSyncConflictDao()
            val unresolvedKeys = conflictDao.pending().map { it.mediaType + ":" + it.provider + ":" + it.providerId }.toSet()

            listOf("ANIME" to "Anime", "MANGA" to "Manga").forEach { (apiType, localType) ->
                val listOptions = if (localType == "Anime") options?.animeList else options?.mangaList
                val remoteEntries = fetchEntries(client, token, viewer.id, apiType)
                val remoteByMediaId = remoteEntries.associateBy { it.mediaId }
                val localEntries = LibraryStore.entries(context, localType).filter {
                    it.provider.equals("AniList", true)
                }
                val localByMediaId = localEntries.associateBy {
                    it.providerId.toIntOrNull()
                        ?: throw IllegalStateException("Invalid AniList media ID for ${it.title}.")
                }

                remoteEntries.forEach { remoteEntry ->
                    val localEntry = localByMediaId[remoteEntry.mediaId]
                    val conflictKey = localType + ":AniList:" + remoteEntry.mediaId
                    if (conflictKey in unresolvedKeys) {
                        conflicts++
                        return@forEach
                    }
                    if (localEntry == null) {
                        LibraryStore.save(context, remoteEntry.toLibraryEntry(localType, scoreFormat))
                        imported++
                    } else {
                        when (AniListSyncPolicy.decide(
                            baseRemoteTime = localEntry.remoteUpdatedAt,
                            localUpdatedAt = localEntry.updatedAt,
                            remoteUpdatedAt = remoteEntry.updatedAt
                        )) {
                            AniListSyncDecision.NO_CHANGE -> Unit
                            AniListSyncDecision.IMPORT_REMOTE -> {
                                LibraryStore.save(context, remoteEntry.toLibraryEntry(localType, scoreFormat, localEntry.savedAt).copy(dirty = false))
                                LibraryStore.awaitPendingWrites()
                                LibraryDatabase.get(context).syncOutboxDao().completeForEntry(
                                    "$localType:anilist:${remoteEntry.mediaId}"
                                )
                                imported++
                            }
                            AniListSyncDecision.UPLOAD_LOCAL -> {
                                val refreshed = saveEntryAndRefresh(client, token, viewer.id, localEntry, scoreFormat, listOptions)
                                markSyncedIfUnchanged(localType, localEntry, refreshed, scoreFormat)
                                uploaded++
                            }
                            AniListSyncDecision.MERGE_FIELDS -> {
                                val remoteSnapshot = remoteEntry.toLibraryEntry(localType, scoreFormat, localEntry.savedAt)
                                val merge = LibraryConflictResolver.merge(localEntry, remoteSnapshot)
                                if (merge.scoreConflict) {
                                    conflictDao.upsert(
                                        AniListSyncConflictEntity(
                                            mediaType = localType,
                                            provider = "AniList",
                                            providerId = remoteEntry.mediaId.toString(),
                                            title = localEntry.title,
                                            cover = localEntry.cover,
                                            localSnapshotJson = Json.encodeToString(merge.entry),
                                            remoteSnapshotJson = Json.encodeToString(remoteSnapshot),
                                            localUpdatedAt = localEntry.updatedAt,
                                            remoteUpdatedAt = remoteEntry.updatedAt,
                                            createdAt = System.currentTimeMillis()
                                        )
                                    )
                                }
                                if (merge.shouldPush) {
                                    val mergedLocal = merge.entry.copy(updatedAt = localEntry.updatedAt, dirty = true)
                                    LibraryStore.save(context, mergedLocal)
                                    LibraryStore.awaitPendingWrites()
                                    val refreshed = saveEntryAndRefresh(
                                        client, token, viewer.id, mergedLocal, scoreFormat, listOptions
                                    )
                                    markSyncedIfUnchanged(localType, mergedLocal, refreshed, scoreFormat)
                                    uploaded++
                                } else {
                                    LibraryStore.save(context, remoteSnapshot.copy(dirty = false))
                                    LibraryStore.awaitPendingWrites()
                                    LibraryDatabase.get(context).syncOutboxDao().completeForEntry(
                                        "$localType:anilist:${remoteEntry.mediaId}"
                                    )
                                    imported++
                                }
                            }
                        }
                    }
                }

                // Local additions are uploaded; non-AniList providers are excluded above.
                localEntries.filter { it.providerId.toInt() !in remoteByMediaId.keys && (it.type + ":" + it.provider + ":" + it.providerId) !in unresolvedKeys }.forEach { entry ->
                    val refreshed = saveEntryAndRefresh(client, token, viewer.id, entry, scoreFormat, listOptions)
                    markSyncedIfUnchanged(localType, entry, refreshed, scoreFormat)
                    uploaded++
                }

                // Process durable tombstones after the complete remote list is fetched.
                val deletionDao = LibraryDatabase.get(context).aniListDeletionDao()
                deletionDao.pending()
                    .filter { it.mediaType == localType && it.provider.equals("AniList", true) }
                    .forEach { deletion ->
                        try {
                            val mediaId = deletion.providerId.toIntOrNull()
                            val remoteEntryId = deletion.anilistEntryId
                                ?: mediaId?.let { remoteByMediaId[it]?.id }
                            if (remoteEntryId != null) deleteEntry(client, token, remoteEntryId)
                            deletionDao.complete(deletion.id)
                        } catch (error: Throwable) {
                            if (error is kotlinx.coroutines.CancellationException) throw error
                            deletionDao.recordFailure(deletion.id, error.message ?: "AniList deletion failed")
                            failedDeletions++
                        }
                    }
            }
            conflicts = conflictDao.pending().size
            return AniListSyncResult(imported, uploaded, conflicts, failedDeletions)
        } finally {
            client.close()
        }
    }

    private suspend fun fetchViewer(client: HttpClient, token: String): AniSyncViewer {
        val query = """
            query {
              Viewer {
                id
                name
                mediaListOptions {
                  scoreFormat
                  animeList { advancedScoring customLists }
                  mangaList { advancedScoring customLists }
                }
              }
            }
        """.trimIndent()
        return request(client, token, query).data?.Viewer
            ?: throw IllegalStateException("AniList account could not be verified.")
    }

    private suspend fun markSyncedIfUnchanged(
        localType: String,
        snapshot: LibraryEntry,
        refreshed: AniSyncEntry,
        scoreFormat: String
    ): Boolean {
        val current = LibraryStore.entries(context, localType).firstOrNull {
            it.provider.equals("AniList", true) && it.providerId == snapshot.providerId
        } ?: return false
        if (current.updatedAt != snapshot.updatedAt) return false
        LibraryStore.save(
            context,
            refreshed.toLibraryEntry(localType, scoreFormat, snapshot.savedAt).copy(
                localRevision = current.localRevision,
                dirty = false,
                deletedLocally = false
            )
        )
        LibraryStore.awaitPendingWrites()
        LibraryDatabase.get(context).syncOutboxDao().completeForEntry(
            "$localType:anilist:${snapshot.providerId}"
        )
        return true
    }

    /**
     * AniList returns the canonical updated list entry in the mutation response,
     * so a second MediaList query is unnecessary.
     */
    private suspend fun saveEntryAndRefresh(
        client: HttpClient,
        token: String,
        userId: Int,
        entry: LibraryEntry,
        scoreFormat: String,
        listOptions: AniSyncListTypeOptions?
    ): AniSyncEntry {
        val saved = saveEntry(client, token, entry, scoreFormat, listOptions)
        if (saved.id <= 0 || saved.updatedAt <= 0L || saved.mediaId != entry.providerId.toInt()) {
            throw IllegalStateException("AniList returned an incomplete save confirmation for ${entry.title}.")
        }
        return saved
    }

    private suspend fun fetchEntry(
        client: HttpClient,
        token: String,
        userId: Int,
        mediaId: Int
    ): AniSyncEntry? {
        val query = """
            query(${'
              MediaList(userId: ${'$'}userId, mediaId: ${'$'}mediaId) {
                id mediaId status score advancedScores progress progressVolumes repeat private
                hiddenFromStatusLists priority notes customLists updatedAt
                startedAt { year month day } completedAt { year month day }
                media {
                  id type title { english romaji native }
                  coverImage { large extraLarge } format episodes chapters genres
                }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("userId", userId)
            put("mediaId", mediaId)
        }
        return request(client, token, query, variables).data?.MediaList
    }

    private suspend fun deleteEntry(client: HttpClient, token: String, entryId: Int) {
        val mutation = """
            mutation(${'$'}id: Int!) {
              DeleteMediaListEntry(id: ${'$'}id) { deleted }
            }
        """.trimIndent()
        val variables = buildJsonObject { put("id", entryId) }
        val httpResponse = AniListHttpClient.postGraphQL(mutation, variables, token)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        if (response.data?.DeleteMediaListEntry?.deleted != true) {
            throw IllegalStateException("AniList did not confirm deleting list entry $entryId.")
        }
    }

    private suspend fun saveEntry(
        client: HttpClient,
        token: String,
        entry: LibraryEntry,
        scoreFormat: String,
        listOptions: AniSyncListTypeOptions?
    ): AniSyncEntry {
        val mediaId = entry.providerId.toIntOrNull()
            ?: throw IllegalStateException("Invalid AniList media ID for ${entry.title}.")
        val score = entry.score?.takeIf { it > 0.0 }?.let { value ->
            when (scoreFormat) {
                "POINT_10", "POINT_10_DECIMAL" -> value / 10.0
                "POINT_5" -> value / 20.0
                "POINT_3" -> value / 100.0 * 3.0
                else -> value
            }
        }?.coerceIn(0.0, 100.0)

        val allFields = setOf(
            "status", "score", "progress", "progressVolumes", "repeatCount", "priority",
            "isPrivate", "hiddenFromStatusLists", "notes", "customLists", "advancedScores",
            "startedAt", "completedAt"
        )
        // Empty dirtyFields means a new/full entry; otherwise send only explicitly changed fields.
        val fields = entry.dirtyFields.ifEmpty { allFields }
        val declarations = mutableListOf("${'
                field: String,
                variable: String,
                type: String,
                value: JsonElement,
                argument: String = field
            ) {
                if (field in fields) {
                    declarations += "${'$'}$variable: $type"
                    arguments += "$argument: ${'$'}$variable"
                    put(variable, value)
                }
            }

            addField("status", "status", "MediaListStatus", JsonPrimitive(statusToAni(entry.status)))
            addField("score", "score", "Float", score?.let { JsonPrimitive(it) } ?: JsonNull)
            addField("progress", "progress", "Int", JsonPrimitive(entry.progress))
            addField("progressVolumes", "progressVolumes", "Int", JsonPrimitive(entry.progressVolumes))
            addField("repeatCount", "repeat", "Int", JsonPrimitive(entry.repeatCount), "repeat")
            addField("priority", "priority", "Int", JsonPrimitive(entry.priority))
            addField("isPrivate", "privateValue", "Boolean", JsonPrimitive(entry.isPrivate), "private")
            addField("hiddenFromStatusLists", "hiddenFromStatusLists", "Boolean", JsonPrimitive(entry.hiddenFromStatusLists))
            addField("notes", "notes", "String", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            addField(
                "customLists", "customLists", "[String]",
                JsonArray(entry.customLists.filterValues { it }.keys.map { JsonPrimitive(it) })
            )
            val advancedScores = listOptions?.advancedScoring.orEmpty().map { category ->
                entry.advancedScores[category] ?: 0.0
            }
            addField("advancedScores", "advancedScores", "[Float]", JsonArray(advancedScores.map { JsonPrimitive(it) }))
            val startedAt = entry.startedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.startedAtMonth?.let { put("month", it) }
                    entry.startedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull
            addField("startedAt", "startedAt", "FuzzyDateInput", startedAt)
            val completedAt = entry.completedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.completedAtMonth?.let { put("month", it) }
                    entry.completedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull
            addField("completedAt", "completedAt", "FuzzyDateInput", completedAt)
        }

        val mutation = """
            mutation(${declarations.joinToString(", ")}) {
              SaveMediaListEntry(${arguments.joinToString(", ")}) {
                id mediaId status score advancedScores progress progressVolumes repeat
                private hiddenFromStatusLists priority notes customLists updatedAt
                startedAt { year month day } completedAt { year month day }
                media {
                  id type title { english romaji native }
                  coverImage { large extraLarge } format episodes chapters genres
                }
              }
            }
        """.trimIndent()
        val httpResponse = AniListHttpClient.postGraphQL(mutation, variables, token)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        return response.data?.SaveMediaListEntry
            ?: throw IllegalStateException("AniList did not return the saved entry for ${entry.title}.")
    }

    private suspend fun fetchEntries(
        client: HttpClient,
        token: String,
        userId: Int,
        apiType: String
    ): List<AniSyncEntry> {
        val query = """
            query(${'$'}userId: Int!, ${'$'}type: MediaType!, ${'$'}chunk: Int!, ${'$'}perChunk: Int!) {
              MediaListCollection(userId: ${'$'}userId, type: ${'$'}type, chunk: ${'$'}chunk, perChunk: ${'$'}perChunk) {
                lists {
                  entries {
                    id mediaId status score advancedScores progress progressVolumes repeat private
                    hiddenFromStatusLists priority notes customLists updatedAt
                    startedAt { year month day } completedAt { year month day }
                    media {
                      id type title { english romaji native }
                      coverImage { large extraLarge } format episodes chapters genres
                    }
                  }
                }
                hasNextChunk
              }
            }
        """.trimIndent()
        val allEntries = mutableListOf<AniSyncEntry>()
        var chunk = 1
        do {
            val variables = buildJsonObject {
                put("userId", userId)
                put("type", apiType)
                put("chunk", chunk)
                put("perChunk", 500)
            }
            val collection = request(client, token, query, variables).data?.MediaListCollection
                ?: throw IllegalStateException("AniList returned an empty list response.")
            allEntries += collection.lists.flatMap { it.entries }
            chunk++
        } while (collection.hasNextChunk)
        return allEntries.distinctBy { it.mediaId }
    }

    private suspend fun request(
        client: HttpClient,
        token: String,
        query: String,
        variables: JsonObject = buildJsonObject {}
    ): AniSyncEnvelope {
        val httpResponse = AniListHttpClient.postGraphQL(query, variables, token)
        val response: AniSyncEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        return response
    }

    private fun newClient(): HttpClient = AniListHttpClient.instance

    private fun AniSyncEntry.toLibraryEntry(
        localType: String,
        scoreFormat: String,
        savedAtOverride: Long? = null
    ) = LibraryEntry(
        id = media.id,
        type = localType,
        title = media.title.display,
        cover = media.coverImage?.url.orEmpty(),
        format = media.format.orEmpty(),
        status = statusFromAni(status, localType),
        progress = progress ?: 0,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat ?: 0,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes ?: 0,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority ?: 0,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists.toLibraryCustomLists(),
        anilistEntryId = id,
        scoreFormat = scoreFormat,
        remoteUpdatedAt = updatedAt,
        lastSyncedAt = System.currentTimeMillis()
    )

    private fun statusFromAni(status: String?, type: String): String = when (status) {
        "CURRENT" -> if (type == "Manga") "Reading" else "Watching"
        "COMPLETED" -> "Completed"
        "PAUSED" -> "On Hold"
        "DROPPED" -> "Dropped"
        "REPEATING" -> "Repeating"
        else -> if (type == "Manga") "Plan to Read" else "Plan to Watch"
    }

    private fun statusToAni(status: String): String = when (status) {
        "Watching", "Reading" -> "CURRENT"
        "Completed" -> "COMPLETED"
        "On Hold" -> "PAUSED"
        "Dropped" -> "DROPPED"
        "Repeating" -> "REPEATING"
        else -> "PLANNING"
    }

    private fun scoreTo100(score: Double?, format: String): Double? {
        if (score == null || score <= 0.0) return null
        return when (format) {
            "POINT_10", "POINT_10_DECIMAL" -> score * 10.0
            "POINT_5" -> score * 20.0
            "POINT_3" -> score / 3.0 * 100.0
            else -> score
        }.coerceIn(0.0, 100.0)
    }
}
}userId: Int!, ${'
              MediaList(userId: ${'$'}userId, mediaId: ${'$'}mediaId) {
                id mediaId status score advancedScores progress progressVolumes repeat private
                hiddenFromStatusLists priority notes customLists updatedAt
                startedAt { year month day } completedAt { year month day }
                media {
                  id type title { english romaji native }
                  coverImage { large extraLarge } format episodes chapters genres
                }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("userId", userId)
            put("mediaId", mediaId)
        }
        return request(client, token, query, variables).data?.MediaList
            ?: throw IllegalStateException("AniList did not return the saved entry for media $mediaId.")
    }

    private suspend fun deleteEntry(client: HttpClient, token: String, entryId: Int) {
        val mutation = """
            mutation(${'$'}id: Int!) {
              DeleteMediaListEntry(id: ${'$'}id) { deleted }
            }
        """.trimIndent()
        val variables = buildJsonObject { put("id", entryId) }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        if (response.data?.DeleteMediaListEntry?.deleted != true) {
            throw IllegalStateException("AniList did not confirm deleting list entry $entryId.")
        }
    }

    private suspend fun saveEntry(
        client: HttpClient,
        token: String,
        entry: LibraryEntry,
        scoreFormat: String,
        listOptions: AniSyncListTypeOptions?
    ): AniSyncSavedEntry {
        val mediaId = entry.providerId.toIntOrNull()
            ?: throw IllegalStateException("Invalid AniList media ID for ${entry.title}.")
        val score = entry.score?.takeIf { it > 0.0 }?.let { value ->
            when (scoreFormat) {
                "POINT_10", "POINT_10_DECIMAL" -> value / 10.0
                "POINT_5" -> value / 20.0
                "POINT_3" -> value / 100.0 * 3.0
                else -> value
            }
        }?.coerceIn(0.0, 100.0)
        val advancedScores = listOptions?.advancedScoring.orEmpty().map { category ->
            entry.advancedScores[category] ?: 0.0
        }
        val customLists = entry.customLists.filterValues { it }.keys.toList()
        val mutation = """
            mutation(
              ${'$'}entryId: Int, ${'$'}mediaId: Int!, ${'$'}status: MediaListStatus!, ${'$'}score: Float,
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                id: ${'$'}entryId, mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            entry.anilistEntryId?.let { put("entryId", it) }
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            score?.let { put("score", it) }
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            if (customLists.isNotEmpty()) put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            if (advancedScores.isNotEmpty()) put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
            put("startedAt", entry.startedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.startedAtMonth?.let { put("month", it) }
                    entry.startedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
            put("completedAt", entry.completedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.completedAtMonth?.let { put("month", it) }
                    entry.completedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
        }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        val saved = response.data?.SaveMediaListEntry
            ?: throw IllegalStateException("AniList did not confirm saving ${entry.title}.")
        if (saved.id <= 0 || saved.updatedAt <= 0L) {
            throw IllegalStateException("AniList returned an incomplete save confirmation for ${entry.title}.")
        }
        return saved
    }

    private suspend fun fetchEntries(
        client: HttpClient,
        token: String,
        userId: Int,
        apiType: String
    ): List<AniSyncEntry> {
        val query = """
            query(${'$'}userId: Int!, ${'$'}type: MediaType!, ${'$'}chunk: Int!, ${'$'}perChunk: Int!) {
              MediaListCollection(userId: ${'$'}userId, type: ${'$'}type, chunk: ${'$'}chunk, perChunk: ${'$'}perChunk) {
                lists {
                  entries {
                    id mediaId status score advancedScores progress progressVolumes repeat private
                    hiddenFromStatusLists priority notes customLists updatedAt
                    startedAt { year month day } completedAt { year month day }
                    media {
                      id type title { english romaji native }
                      coverImage { large extraLarge } format episodes chapters genres
                    }
                  }
                }
                hasNextChunk
              }
            }
        """.trimIndent()
        val allEntries = mutableListOf<AniSyncEntry>()
        var chunk = 1
        do {
            val variables = buildJsonObject {
                put("userId", userId)
                put("type", apiType)
                put("chunk", chunk)
                put("perChunk", 500)
            }
            val collection = request(client, token, query, variables).data?.MediaListCollection
                ?: throw IllegalStateException("AniList returned an empty list response.")
            allEntries += collection.lists.flatMap { it.entries }
            chunk++
        } while (collection.hasNextChunk)
        return allEntries.distinctBy { it.mediaId }
    }

    private suspend fun request(
        client: HttpClient,
        token: String,
        query: String,
        variables: JsonObject = buildJsonObject {}
    ): AniSyncEnvelope {
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        return response
    }

    private fun newClient() = HttpClient(Android) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
    }

    private fun AniSyncEntry.toLibraryEntry(
        localType: String,
        scoreFormat: String,
        savedAtOverride: Long? = null
    ) = LibraryEntry(
        id = media.id,
        type = localType,
        title = media.title.display,
        cover = media.coverImage?.url.orEmpty(),
        format = media.format.orEmpty(),
        status = statusFromAni(status, localType),
        progress = progress ?: 0,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat ?: 0,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes ?: 0,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority ?: 0,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists.toLibraryCustomLists(),
        anilistEntryId = id,
        scoreFormat = scoreFormat,
        remoteUpdatedAt = updatedAt,
        lastSyncedAt = System.currentTimeMillis()
    )

    private fun statusFromAni(status: String?, type: String): String = when (status) {
        "CURRENT" -> if (type == "Manga") "Reading" else "Watching"
        "COMPLETED" -> "Completed"
        "PAUSED" -> "On Hold"
        "DROPPED" -> "Dropped"
        "REPEATING" -> "Repeating"
        else -> if (type == "Manga") "Plan to Read" else "Plan to Watch"
    }

    private fun statusToAni(status: String): String = when (status) {
        "Watching", "Reading" -> "CURRENT"
        "Completed" -> "COMPLETED"
        "On Hold" -> "PAUSED"
        "Dropped" -> "DROPPED"
        "Repeating" -> "REPEATING"
        else -> "PLANNING"
    }

    private fun scoreTo100(score: Double?, format: String): Double? {
        if (score == null || score <= 0.0) return null
        return when (format) {
            "POINT_10", "POINT_10_DECIMAL" -> score * 10.0
            "POINT_5" -> score * 20.0
            "POINT_3" -> score / 3.0 * 100.0
            else -> score
        }.coerceIn(0.0, 100.0)
    }
}
}mediaId: Int!) {
              MediaList(userId: ${'$'}userId, mediaId: ${'$'}mediaId) {
                id mediaId status score advancedScores progress progressVolumes repeat private
                hiddenFromStatusLists priority notes customLists updatedAt
                startedAt { year month day } completedAt { year month day }
                media {
                  id type title { english romaji native }
                  coverImage { large extraLarge } format episodes chapters genres
                }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("userId", userId)
            put("mediaId", mediaId)
        }
        return request(client, token, query, variables).data?.MediaList
            ?: throw IllegalStateException("AniList did not return the saved entry for media $mediaId.")
    }

    private suspend fun deleteEntry(client: HttpClient, token: String, entryId: Int) {
        val mutation = """
            mutation(${'$'}id: Int!) {
              DeleteMediaListEntry(id: ${'$'}id) { deleted }
            }
        """.trimIndent()
        val variables = buildJsonObject { put("id", entryId) }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        if (response.data?.DeleteMediaListEntry?.deleted != true) {
            throw IllegalStateException("AniList did not confirm deleting list entry $entryId.")
        }
    }

    private suspend fun saveEntry(
        client: HttpClient,
        token: String,
        entry: LibraryEntry,
        scoreFormat: String,
        listOptions: AniSyncListTypeOptions?
    ): AniSyncSavedEntry {
        val mediaId = entry.providerId.toIntOrNull()
            ?: throw IllegalStateException("Invalid AniList media ID for ${entry.title}.")
        val score = entry.score?.takeIf { it > 0.0 }?.let { value ->
            when (scoreFormat) {
                "POINT_10", "POINT_10_DECIMAL" -> value / 10.0
                "POINT_5" -> value / 20.0
                "POINT_3" -> value / 100.0 * 3.0
                else -> value
            }
        }?.coerceIn(0.0, 100.0)
        val advancedScores = listOptions?.advancedScoring.orEmpty().map { category ->
            entry.advancedScores[category] ?: 0.0
        }
        val customLists = entry.customLists.filterValues { it }.keys.toList()
        val mutation = """
            mutation(
              ${'$'}entryId: Int, ${'$'}mediaId: Int!, ${'$'}status: MediaListStatus!, ${'$'}score: Float,
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                id: ${'$'}entryId, mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            entry.anilistEntryId?.let { put("entryId", it) }
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            score?.let { put("score", it) }
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            if (customLists.isNotEmpty()) put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            if (advancedScores.isNotEmpty()) put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
            put("startedAt", entry.startedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.startedAtMonth?.let { put("month", it) }
                    entry.startedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
            put("completedAt", entry.completedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.completedAtMonth?.let { put("month", it) }
                    entry.completedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
        }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        val saved = response.data?.SaveMediaListEntry
            ?: throw IllegalStateException("AniList did not confirm saving ${entry.title}.")
        if (saved.id <= 0 || saved.updatedAt <= 0L) {
            throw IllegalStateException("AniList returned an incomplete save confirmation for ${entry.title}.")
        }
        return saved
    }

    private suspend fun fetchEntries(
        client: HttpClient,
        token: String,
        userId: Int,
        apiType: String
    ): List<AniSyncEntry> {
        val query = """
            query(${'$'}userId: Int!, ${'$'}type: MediaType!, ${'$'}chunk: Int!, ${'$'}perChunk: Int!) {
              MediaListCollection(userId: ${'$'}userId, type: ${'$'}type, chunk: ${'$'}chunk, perChunk: ${'$'}perChunk) {
                lists {
                  entries {
                    id mediaId status score advancedScores progress progressVolumes repeat private
                    hiddenFromStatusLists priority notes customLists updatedAt
                    startedAt { year month day } completedAt { year month day }
                    media {
                      id type title { english romaji native }
                      coverImage { large extraLarge } format episodes chapters genres
                    }
                  }
                }
                hasNextChunk
              }
            }
        """.trimIndent()
        val allEntries = mutableListOf<AniSyncEntry>()
        var chunk = 1
        do {
            val variables = buildJsonObject {
                put("userId", userId)
                put("type", apiType)
                put("chunk", chunk)
                put("perChunk", 500)
            }
            val collection = request(client, token, query, variables).data?.MediaListCollection
                ?: throw IllegalStateException("AniList returned an empty list response.")
            allEntries += collection.lists.flatMap { it.entries }
            chunk++
        } while (collection.hasNextChunk)
        return allEntries.distinctBy { it.mediaId }
    }

    private suspend fun request(
        client: HttpClient,
        token: String,
        query: String,
        variables: JsonObject = buildJsonObject {}
    ): AniSyncEnvelope {
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        return response
    }

    private fun newClient() = HttpClient(Android) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
    }

    private fun AniSyncEntry.toLibraryEntry(
        localType: String,
        scoreFormat: String,
        savedAtOverride: Long? = null
    ) = LibraryEntry(
        id = media.id,
        type = localType,
        title = media.title.display,
        cover = media.coverImage?.url.orEmpty(),
        format = media.format.orEmpty(),
        status = statusFromAni(status, localType),
        progress = progress ?: 0,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat ?: 0,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes ?: 0,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority ?: 0,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists.toLibraryCustomLists(),
        anilistEntryId = id,
        scoreFormat = scoreFormat,
        remoteUpdatedAt = updatedAt,
        lastSyncedAt = System.currentTimeMillis()
    )

    private fun statusFromAni(status: String?, type: String): String = when (status) {
        "CURRENT" -> if (type == "Manga") "Reading" else "Watching"
        "COMPLETED" -> "Completed"
        "PAUSED" -> "On Hold"
        "DROPPED" -> "Dropped"
        "REPEATING" -> "Repeating"
        else -> if (type == "Manga") "Plan to Read" else "Plan to Watch"
    }

    private fun statusToAni(status: String): String = when (status) {
        "Watching", "Reading" -> "CURRENT"
        "Completed" -> "COMPLETED"
        "On Hold" -> "PAUSED"
        "Dropped" -> "DROPPED"
        "Repeating" -> "REPEATING"
        else -> "PLANNING"
    }

    private fun scoreTo100(score: Double?, format: String): Double? {
        if (score == null || score <= 0.0) return null
        return when (format) {
            "POINT_10", "POINT_10_DECIMAL" -> score * 10.0
            "POINT_5" -> score * 20.0
            "POINT_3" -> score / 3.0 * 100.0
            else -> score
        }.coerceIn(0.0, 100.0)
    }
}
}entryId: Int", "${'
                field: String,
                variable: String,
                type: String,
                value: JsonElement,
                argument: String = field
            ) {
                if (field in fields) {
                    declarations += "${'$'}$variable: $type"
                    arguments += "$argument: ${'$'}$variable"
                    put(variable, value)
                }
            }

            addField("score", "score", "Float", score?.let { JsonPrimitive(it) } ?: JsonNull)
            addField("progress", "progress", "Int", JsonPrimitive(entry.progress))
            addField("progressVolumes", "progressVolumes", "Int", JsonPrimitive(entry.progressVolumes))
            addField("repeatCount", "repeat", "Int", JsonPrimitive(entry.repeatCount), "repeat")
            addField("priority", "priority", "Int", JsonPrimitive(entry.priority))
            addField("isPrivate", "privateValue", "Boolean", JsonPrimitive(entry.isPrivate), "private")
            addField("hiddenFromStatusLists", "hiddenFromStatusLists", "Boolean", JsonPrimitive(entry.hiddenFromStatusLists))
            addField("notes", "notes", "String", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            addField(
                "customLists", "customLists", "[String]",
                JsonArray(entry.customLists.filterValues { it }.keys.map { JsonPrimitive(it) })
            )
            val advancedScores = listOptions?.advancedScoring.orEmpty().map { category ->
                entry.advancedScores[category] ?: 0.0
            }
            addField("advancedScores", "advancedScores", "[Float]", JsonArray(advancedScores.map { JsonPrimitive(it) }))
            val startedAt = entry.startedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.startedAtMonth?.let { put("month", it) }
                    entry.startedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull
            addField("startedAt", "startedAt", "FuzzyDateInput", startedAt)
            val completedAt = entry.completedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.completedAtMonth?.let { put("month", it) }
                    entry.completedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull
            addField("completedAt", "completedAt", "FuzzyDateInput", completedAt)
        }

        val mutation = """
            mutation(${declarations.joinToString(", ")}) {
              SaveMediaListEntry(${arguments.joinToString(", ")}) {
                id mediaId status score advancedScores progress progressVolumes repeat
                private hiddenFromStatusLists priority notes customLists updatedAt
                startedAt { year month day } completedAt { year month day }
                media {
                  id type title { english romaji native }
                  coverImage { large extraLarge } format episodes chapters genres
                }
              }
            }
        """.trimIndent()
        val httpResponse = AniListHttpClient.postGraphQL(mutation, variables, token)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        return response.data?.SaveMediaListEntry
            ?: throw IllegalStateException("AniList did not return the saved entry for ${entry.title}.")
    }

    private suspend fun fetchEntries(
        client: HttpClient,
        token: String,
        userId: Int,
        apiType: String
    ): List<AniSyncEntry> {
        val query = """
            query(${'$'}userId: Int!, ${'$'}type: MediaType!, ${'$'}chunk: Int!, ${'$'}perChunk: Int!) {
              MediaListCollection(userId: ${'$'}userId, type: ${'$'}type, chunk: ${'$'}chunk, perChunk: ${'$'}perChunk) {
                lists {
                  entries {
                    id mediaId status score advancedScores progress progressVolumes repeat private
                    hiddenFromStatusLists priority notes customLists updatedAt
                    startedAt { year month day } completedAt { year month day }
                    media {
                      id type title { english romaji native }
                      coverImage { large extraLarge } format episodes chapters genres
                    }
                  }
                }
                hasNextChunk
              }
            }
        """.trimIndent()
        val allEntries = mutableListOf<AniSyncEntry>()
        var chunk = 1
        do {
            val variables = buildJsonObject {
                put("userId", userId)
                put("type", apiType)
                put("chunk", chunk)
                put("perChunk", 500)
            }
            val collection = request(client, token, query, variables).data?.MediaListCollection
                ?: throw IllegalStateException("AniList returned an empty list response.")
            allEntries += collection.lists.flatMap { it.entries }
            chunk++
        } while (collection.hasNextChunk)
        return allEntries.distinctBy { it.mediaId }
    }

    private suspend fun request(
        client: HttpClient,
        token: String,
        query: String,
        variables: JsonObject = buildJsonObject {}
    ): AniSyncEnvelope {
        val httpResponse = AniListHttpClient.postGraphQL(query, variables, token)
        val response: AniSyncEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        return response
    }

    private fun newClient(): HttpClient = AniListHttpClient.instance

    private fun AniSyncEntry.toLibraryEntry(
        localType: String,
        scoreFormat: String,
        savedAtOverride: Long? = null
    ) = LibraryEntry(
        id = media.id,
        type = localType,
        title = media.title.display,
        cover = media.coverImage?.url.orEmpty(),
        format = media.format.orEmpty(),
        status = statusFromAni(status, localType),
        progress = progress ?: 0,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat ?: 0,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes ?: 0,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority ?: 0,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists.toLibraryCustomLists(),
        anilistEntryId = id,
        scoreFormat = scoreFormat,
        remoteUpdatedAt = updatedAt,
        lastSyncedAt = System.currentTimeMillis()
    )

    private fun statusFromAni(status: String?, type: String): String = when (status) {
        "CURRENT" -> if (type == "Manga") "Reading" else "Watching"
        "COMPLETED" -> "Completed"
        "PAUSED" -> "On Hold"
        "DROPPED" -> "Dropped"
        "REPEATING" -> "Repeating"
        else -> if (type == "Manga") "Plan to Read" else "Plan to Watch"
    }

    private fun statusToAni(status: String): String = when (status) {
        "Watching", "Reading" -> "CURRENT"
        "Completed" -> "COMPLETED"
        "On Hold" -> "PAUSED"
        "Dropped" -> "DROPPED"
        "Repeating" -> "REPEATING"
        else -> "PLANNING"
    }

    private fun scoreTo100(score: Double?, format: String): Double? {
        if (score == null || score <= 0.0) return null
        return when (format) {
            "POINT_10", "POINT_10_DECIMAL" -> score * 10.0
            "POINT_5" -> score * 20.0
            "POINT_3" -> score / 3.0 * 100.0
            else -> score
        }.coerceIn(0.0, 100.0)
    }
}
}userId: Int!, ${'
              MediaList(userId: ${'$'}userId, mediaId: ${'$'}mediaId) {
                id mediaId status score advancedScores progress progressVolumes repeat private
                hiddenFromStatusLists priority notes customLists updatedAt
                startedAt { year month day } completedAt { year month day }
                media {
                  id type title { english romaji native }
                  coverImage { large extraLarge } format episodes chapters genres
                }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("userId", userId)
            put("mediaId", mediaId)
        }
        return request(client, token, query, variables).data?.MediaList
            ?: throw IllegalStateException("AniList did not return the saved entry for media $mediaId.")
    }

    private suspend fun deleteEntry(client: HttpClient, token: String, entryId: Int) {
        val mutation = """
            mutation(${'$'}id: Int!) {
              DeleteMediaListEntry(id: ${'$'}id) { deleted }
            }
        """.trimIndent()
        val variables = buildJsonObject { put("id", entryId) }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        if (response.data?.DeleteMediaListEntry?.deleted != true) {
            throw IllegalStateException("AniList did not confirm deleting list entry $entryId.")
        }
    }

    private suspend fun saveEntry(
        client: HttpClient,
        token: String,
        entry: LibraryEntry,
        scoreFormat: String,
        listOptions: AniSyncListTypeOptions?
    ): AniSyncSavedEntry {
        val mediaId = entry.providerId.toIntOrNull()
            ?: throw IllegalStateException("Invalid AniList media ID for ${entry.title}.")
        val score = entry.score?.takeIf { it > 0.0 }?.let { value ->
            when (scoreFormat) {
                "POINT_10", "POINT_10_DECIMAL" -> value / 10.0
                "POINT_5" -> value / 20.0
                "POINT_3" -> value / 100.0 * 3.0
                else -> value
            }
        }?.coerceIn(0.0, 100.0)
        val advancedScores = listOptions?.advancedScoring.orEmpty().map { category ->
            entry.advancedScores[category] ?: 0.0
        }
        val customLists = entry.customLists.filterValues { it }.keys.toList()
        val mutation = """
            mutation(
              ${'$'}entryId: Int, ${'$'}mediaId: Int!, ${'$'}status: MediaListStatus!, ${'$'}score: Float,
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                id: ${'$'}entryId, mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            entry.anilistEntryId?.let { put("entryId", it) }
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            score?.let { put("score", it) }
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            if (customLists.isNotEmpty()) put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            if (advancedScores.isNotEmpty()) put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
            put("startedAt", entry.startedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.startedAtMonth?.let { put("month", it) }
                    entry.startedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
            put("completedAt", entry.completedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.completedAtMonth?.let { put("month", it) }
                    entry.completedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
        }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        val saved = response.data?.SaveMediaListEntry
            ?: throw IllegalStateException("AniList did not confirm saving ${entry.title}.")
        if (saved.id <= 0 || saved.updatedAt <= 0L) {
            throw IllegalStateException("AniList returned an incomplete save confirmation for ${entry.title}.")
        }
        return saved
    }

    private suspend fun fetchEntries(
        client: HttpClient,
        token: String,
        userId: Int,
        apiType: String
    ): List<AniSyncEntry> {
        val query = """
            query(${'$'}userId: Int!, ${'$'}type: MediaType!, ${'$'}chunk: Int!, ${'$'}perChunk: Int!) {
              MediaListCollection(userId: ${'$'}userId, type: ${'$'}type, chunk: ${'$'}chunk, perChunk: ${'$'}perChunk) {
                lists {
                  entries {
                    id mediaId status score advancedScores progress progressVolumes repeat private
                    hiddenFromStatusLists priority notes customLists updatedAt
                    startedAt { year month day } completedAt { year month day }
                    media {
                      id type title { english romaji native }
                      coverImage { large extraLarge } format episodes chapters genres
                    }
                  }
                }
                hasNextChunk
              }
            }
        """.trimIndent()
        val allEntries = mutableListOf<AniSyncEntry>()
        var chunk = 1
        do {
            val variables = buildJsonObject {
                put("userId", userId)
                put("type", apiType)
                put("chunk", chunk)
                put("perChunk", 500)
            }
            val collection = request(client, token, query, variables).data?.MediaListCollection
                ?: throw IllegalStateException("AniList returned an empty list response.")
            allEntries += collection.lists.flatMap { it.entries }
            chunk++
        } while (collection.hasNextChunk)
        return allEntries.distinctBy { it.mediaId }
    }

    private suspend fun request(
        client: HttpClient,
        token: String,
        query: String,
        variables: JsonObject = buildJsonObject {}
    ): AniSyncEnvelope {
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        return response
    }

    private fun newClient() = HttpClient(Android) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
    }

    private fun AniSyncEntry.toLibraryEntry(
        localType: String,
        scoreFormat: String,
        savedAtOverride: Long? = null
    ) = LibraryEntry(
        id = media.id,
        type = localType,
        title = media.title.display,
        cover = media.coverImage?.url.orEmpty(),
        format = media.format.orEmpty(),
        status = statusFromAni(status, localType),
        progress = progress ?: 0,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat ?: 0,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes ?: 0,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority ?: 0,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists.toLibraryCustomLists(),
        anilistEntryId = id,
        scoreFormat = scoreFormat,
        remoteUpdatedAt = updatedAt,
        lastSyncedAt = System.currentTimeMillis()
    )

    private fun statusFromAni(status: String?, type: String): String = when (status) {
        "CURRENT" -> if (type == "Manga") "Reading" else "Watching"
        "COMPLETED" -> "Completed"
        "PAUSED" -> "On Hold"
        "DROPPED" -> "Dropped"
        "REPEATING" -> "Repeating"
        else -> if (type == "Manga") "Plan to Read" else "Plan to Watch"
    }

    private fun statusToAni(status: String): String = when (status) {
        "Watching", "Reading" -> "CURRENT"
        "Completed" -> "COMPLETED"
        "On Hold" -> "PAUSED"
        "Dropped" -> "DROPPED"
        "Repeating" -> "REPEATING"
        else -> "PLANNING"
    }

    private fun scoreTo100(score: Double?, format: String): Double? {
        if (score == null || score <= 0.0) return null
        return when (format) {
            "POINT_10", "POINT_10_DECIMAL" -> score * 10.0
            "POINT_5" -> score * 20.0
            "POINT_3" -> score / 3.0 * 100.0
            else -> score
        }.coerceIn(0.0, 100.0)
    }
}
}mediaId: Int!) {
              MediaList(userId: ${'$'}userId, mediaId: ${'$'}mediaId) {
                id mediaId status score advancedScores progress progressVolumes repeat private
                hiddenFromStatusLists priority notes customLists updatedAt
                startedAt { year month day } completedAt { year month day }
                media {
                  id type title { english romaji native }
                  coverImage { large extraLarge } format episodes chapters genres
                }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("userId", userId)
            put("mediaId", mediaId)
        }
        return request(client, token, query, variables).data?.MediaList
            ?: throw IllegalStateException("AniList did not return the saved entry for media $mediaId.")
    }

    private suspend fun deleteEntry(client: HttpClient, token: String, entryId: Int) {
        val mutation = """
            mutation(${'$'}id: Int!) {
              DeleteMediaListEntry(id: ${'$'}id) { deleted }
            }
        """.trimIndent()
        val variables = buildJsonObject { put("id", entryId) }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        if (response.data?.DeleteMediaListEntry?.deleted != true) {
            throw IllegalStateException("AniList did not confirm deleting list entry $entryId.")
        }
    }

    private suspend fun saveEntry(
        client: HttpClient,
        token: String,
        entry: LibraryEntry,
        scoreFormat: String,
        listOptions: AniSyncListTypeOptions?
    ): AniSyncSavedEntry {
        val mediaId = entry.providerId.toIntOrNull()
            ?: throw IllegalStateException("Invalid AniList media ID for ${entry.title}.")
        val score = entry.score?.takeIf { it > 0.0 }?.let { value ->
            when (scoreFormat) {
                "POINT_10", "POINT_10_DECIMAL" -> value / 10.0
                "POINT_5" -> value / 20.0
                "POINT_3" -> value / 100.0 * 3.0
                else -> value
            }
        }?.coerceIn(0.0, 100.0)
        val advancedScores = listOptions?.advancedScoring.orEmpty().map { category ->
            entry.advancedScores[category] ?: 0.0
        }
        val customLists = entry.customLists.filterValues { it }.keys.toList()
        val mutation = """
            mutation(
              ${'$'}entryId: Int, ${'$'}mediaId: Int!, ${'$'}status: MediaListStatus!, ${'$'}score: Float,
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                id: ${'$'}entryId, mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            entry.anilistEntryId?.let { put("entryId", it) }
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            score?.let { put("score", it) }
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            if (customLists.isNotEmpty()) put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            if (advancedScores.isNotEmpty()) put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
            put("startedAt", entry.startedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.startedAtMonth?.let { put("month", it) }
                    entry.startedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
            put("completedAt", entry.completedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.completedAtMonth?.let { put("month", it) }
                    entry.completedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
        }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        val saved = response.data?.SaveMediaListEntry
            ?: throw IllegalStateException("AniList did not confirm saving ${entry.title}.")
        if (saved.id <= 0 || saved.updatedAt <= 0L) {
            throw IllegalStateException("AniList returned an incomplete save confirmation for ${entry.title}.")
        }
        return saved
    }

    private suspend fun fetchEntries(
        client: HttpClient,
        token: String,
        userId: Int,
        apiType: String
    ): List<AniSyncEntry> {
        val query = """
            query(${'$'}userId: Int!, ${'$'}type: MediaType!, ${'$'}chunk: Int!, ${'$'}perChunk: Int!) {
              MediaListCollection(userId: ${'$'}userId, type: ${'$'}type, chunk: ${'$'}chunk, perChunk: ${'$'}perChunk) {
                lists {
                  entries {
                    id mediaId status score advancedScores progress progressVolumes repeat private
                    hiddenFromStatusLists priority notes customLists updatedAt
                    startedAt { year month day } completedAt { year month day }
                    media {
                      id type title { english romaji native }
                      coverImage { large extraLarge } format episodes chapters genres
                    }
                  }
                }
                hasNextChunk
              }
            }
        """.trimIndent()
        val allEntries = mutableListOf<AniSyncEntry>()
        var chunk = 1
        do {
            val variables = buildJsonObject {
                put("userId", userId)
                put("type", apiType)
                put("chunk", chunk)
                put("perChunk", 500)
            }
            val collection = request(client, token, query, variables).data?.MediaListCollection
                ?: throw IllegalStateException("AniList returned an empty list response.")
            allEntries += collection.lists.flatMap { it.entries }
            chunk++
        } while (collection.hasNextChunk)
        return allEntries.distinctBy { it.mediaId }
    }

    private suspend fun request(
        client: HttpClient,
        token: String,
        query: String,
        variables: JsonObject = buildJsonObject {}
    ): AniSyncEnvelope {
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        return response
    }

    private fun newClient() = HttpClient(Android) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
    }

    private fun AniSyncEntry.toLibraryEntry(
        localType: String,
        scoreFormat: String,
        savedAtOverride: Long? = null
    ) = LibraryEntry(
        id = media.id,
        type = localType,
        title = media.title.display,
        cover = media.coverImage?.url.orEmpty(),
        format = media.format.orEmpty(),
        status = statusFromAni(status, localType),
        progress = progress ?: 0,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat ?: 0,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes ?: 0,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority ?: 0,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists.toLibraryCustomLists(),
        anilistEntryId = id,
        scoreFormat = scoreFormat,
        remoteUpdatedAt = updatedAt,
        lastSyncedAt = System.currentTimeMillis()
    )

    private fun statusFromAni(status: String?, type: String): String = when (status) {
        "CURRENT" -> if (type == "Manga") "Reading" else "Watching"
        "COMPLETED" -> "Completed"
        "PAUSED" -> "On Hold"
        "DROPPED" -> "Dropped"
        "REPEATING" -> "Repeating"
        else -> if (type == "Manga") "Plan to Read" else "Plan to Watch"
    }

    private fun statusToAni(status: String): String = when (status) {
        "Watching", "Reading" -> "CURRENT"
        "Completed" -> "COMPLETED"
        "On Hold" -> "PAUSED"
        "Dropped" -> "DROPPED"
        "Repeating" -> "REPEATING"
        else -> "PLANNING"
    }

    private fun scoreTo100(score: Double?, format: String): Double? {
        if (score == null || score <= 0.0) return null
        return when (format) {
            "POINT_10", "POINT_10_DECIMAL" -> score * 10.0
            "POINT_5" -> score * 20.0
            "POINT_3" -> score / 3.0 * 100.0
            else -> score
        }.coerceIn(0.0, 100.0)
    }
}
}mediaId: Int!")
        val arguments = mutableListOf("id: ${'
                field: String,
                variable: String,
                type: String,
                value: JsonElement,
                argument: String = field
            ) {
                if (field in fields) {
                    declarations += "${'$'}$variable: $type"
                    arguments += "$argument: ${'$'}$variable"
                    put(variable, value)
                }
            }

            addField("score", "score", "Float", score?.let { JsonPrimitive(it) } ?: JsonNull)
            addField("progress", "progress", "Int", JsonPrimitive(entry.progress))
            addField("progressVolumes", "progressVolumes", "Int", JsonPrimitive(entry.progressVolumes))
            addField("repeatCount", "repeat", "Int", JsonPrimitive(entry.repeatCount), "repeat")
            addField("priority", "priority", "Int", JsonPrimitive(entry.priority))
            addField("isPrivate", "privateValue", "Boolean", JsonPrimitive(entry.isPrivate), "private")
            addField("hiddenFromStatusLists", "hiddenFromStatusLists", "Boolean", JsonPrimitive(entry.hiddenFromStatusLists))
            addField("notes", "notes", "String", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            addField(
                "customLists", "customLists", "[String]",
                JsonArray(entry.customLists.filterValues { it }.keys.map { JsonPrimitive(it) })
            )
            val advancedScores = listOptions?.advancedScoring.orEmpty().map { category ->
                entry.advancedScores[category] ?: 0.0
            }
            addField("advancedScores", "advancedScores", "[Float]", JsonArray(advancedScores.map { JsonPrimitive(it) }))
            val startedAt = entry.startedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.startedAtMonth?.let { put("month", it) }
                    entry.startedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull
            addField("startedAt", "startedAt", "FuzzyDateInput", startedAt)
            val completedAt = entry.completedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.completedAtMonth?.let { put("month", it) }
                    entry.completedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull
            addField("completedAt", "completedAt", "FuzzyDateInput", completedAt)
        }

        val mutation = """
            mutation(${declarations.joinToString(", ")}) {
              SaveMediaListEntry(${arguments.joinToString(", ")}) {
                id mediaId status score advancedScores progress progressVolumes repeat
                private hiddenFromStatusLists priority notes customLists updatedAt
                startedAt { year month day } completedAt { year month day }
                media {
                  id type title { english romaji native }
                  coverImage { large extraLarge } format episodes chapters genres
                }
              }
            }
        """.trimIndent()
        val httpResponse = AniListHttpClient.postGraphQL(mutation, variables, token)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        return response.data?.SaveMediaListEntry
            ?: throw IllegalStateException("AniList did not return the saved entry for ${entry.title}.")
    }

    private suspend fun fetchEntries(
        client: HttpClient,
        token: String,
        userId: Int,
        apiType: String
    ): List<AniSyncEntry> {
        val query = """
            query(${'$'}userId: Int!, ${'$'}type: MediaType!, ${'$'}chunk: Int!, ${'$'}perChunk: Int!) {
              MediaListCollection(userId: ${'$'}userId, type: ${'$'}type, chunk: ${'$'}chunk, perChunk: ${'$'}perChunk) {
                lists {
                  entries {
                    id mediaId status score advancedScores progress progressVolumes repeat private
                    hiddenFromStatusLists priority notes customLists updatedAt
                    startedAt { year month day } completedAt { year month day }
                    media {
                      id type title { english romaji native }
                      coverImage { large extraLarge } format episodes chapters genres
                    }
                  }
                }
                hasNextChunk
              }
            }
        """.trimIndent()
        val allEntries = mutableListOf<AniSyncEntry>()
        var chunk = 1
        do {
            val variables = buildJsonObject {
                put("userId", userId)
                put("type", apiType)
                put("chunk", chunk)
                put("perChunk", 500)
            }
            val collection = request(client, token, query, variables).data?.MediaListCollection
                ?: throw IllegalStateException("AniList returned an empty list response.")
            allEntries += collection.lists.flatMap { it.entries }
            chunk++
        } while (collection.hasNextChunk)
        return allEntries.distinctBy { it.mediaId }
    }

    private suspend fun request(
        client: HttpClient,
        token: String,
        query: String,
        variables: JsonObject = buildJsonObject {}
    ): AniSyncEnvelope {
        val httpResponse = AniListHttpClient.postGraphQL(query, variables, token)
        val response: AniSyncEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        return response
    }

    private fun newClient(): HttpClient = AniListHttpClient.instance

    private fun AniSyncEntry.toLibraryEntry(
        localType: String,
        scoreFormat: String,
        savedAtOverride: Long? = null
    ) = LibraryEntry(
        id = media.id,
        type = localType,
        title = media.title.display,
        cover = media.coverImage?.url.orEmpty(),
        format = media.format.orEmpty(),
        status = statusFromAni(status, localType),
        progress = progress ?: 0,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat ?: 0,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes ?: 0,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority ?: 0,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists.toLibraryCustomLists(),
        anilistEntryId = id,
        scoreFormat = scoreFormat,
        remoteUpdatedAt = updatedAt,
        lastSyncedAt = System.currentTimeMillis()
    )

    private fun statusFromAni(status: String?, type: String): String = when (status) {
        "CURRENT" -> if (type == "Manga") "Reading" else "Watching"
        "COMPLETED" -> "Completed"
        "PAUSED" -> "On Hold"
        "DROPPED" -> "Dropped"
        "REPEATING" -> "Repeating"
        else -> if (type == "Manga") "Plan to Read" else "Plan to Watch"
    }

    private fun statusToAni(status: String): String = when (status) {
        "Watching", "Reading" -> "CURRENT"
        "Completed" -> "COMPLETED"
        "On Hold" -> "PAUSED"
        "Dropped" -> "DROPPED"
        "Repeating" -> "REPEATING"
        else -> "PLANNING"
    }

    private fun scoreTo100(score: Double?, format: String): Double? {
        if (score == null || score <= 0.0) return null
        return when (format) {
            "POINT_10", "POINT_10_DECIMAL" -> score * 10.0
            "POINT_5" -> score * 20.0
            "POINT_3" -> score / 3.0 * 100.0
            else -> score
        }.coerceIn(0.0, 100.0)
    }
}
}userId: Int!, ${'
              MediaList(userId: ${'$'}userId, mediaId: ${'$'}mediaId) {
                id mediaId status score advancedScores progress progressVolumes repeat private
                hiddenFromStatusLists priority notes customLists updatedAt
                startedAt { year month day } completedAt { year month day }
                media {
                  id type title { english romaji native }
                  coverImage { large extraLarge } format episodes chapters genres
                }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("userId", userId)
            put("mediaId", mediaId)
        }
        return request(client, token, query, variables).data?.MediaList
            ?: throw IllegalStateException("AniList did not return the saved entry for media $mediaId.")
    }

    private suspend fun deleteEntry(client: HttpClient, token: String, entryId: Int) {
        val mutation = """
            mutation(${'$'}id: Int!) {
              DeleteMediaListEntry(id: ${'$'}id) { deleted }
            }
        """.trimIndent()
        val variables = buildJsonObject { put("id", entryId) }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        if (response.data?.DeleteMediaListEntry?.deleted != true) {
            throw IllegalStateException("AniList did not confirm deleting list entry $entryId.")
        }
    }

    private suspend fun saveEntry(
        client: HttpClient,
        token: String,
        entry: LibraryEntry,
        scoreFormat: String,
        listOptions: AniSyncListTypeOptions?
    ): AniSyncSavedEntry {
        val mediaId = entry.providerId.toIntOrNull()
            ?: throw IllegalStateException("Invalid AniList media ID for ${entry.title}.")
        val score = entry.score?.takeIf { it > 0.0 }?.let { value ->
            when (scoreFormat) {
                "POINT_10", "POINT_10_DECIMAL" -> value / 10.0
                "POINT_5" -> value / 20.0
                "POINT_3" -> value / 100.0 * 3.0
                else -> value
            }
        }?.coerceIn(0.0, 100.0)
        val advancedScores = listOptions?.advancedScoring.orEmpty().map { category ->
            entry.advancedScores[category] ?: 0.0
        }
        val customLists = entry.customLists.filterValues { it }.keys.toList()
        val mutation = """
            mutation(
              ${'$'}entryId: Int, ${'$'}mediaId: Int!, ${'$'}status: MediaListStatus!, ${'$'}score: Float,
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                id: ${'$'}entryId, mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            entry.anilistEntryId?.let { put("entryId", it) }
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            score?.let { put("score", it) }
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            if (customLists.isNotEmpty()) put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            if (advancedScores.isNotEmpty()) put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
            put("startedAt", entry.startedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.startedAtMonth?.let { put("month", it) }
                    entry.startedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
            put("completedAt", entry.completedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.completedAtMonth?.let { put("month", it) }
                    entry.completedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
        }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        val saved = response.data?.SaveMediaListEntry
            ?: throw IllegalStateException("AniList did not confirm saving ${entry.title}.")
        if (saved.id <= 0 || saved.updatedAt <= 0L) {
            throw IllegalStateException("AniList returned an incomplete save confirmation for ${entry.title}.")
        }
        return saved
    }

    private suspend fun fetchEntries(
        client: HttpClient,
        token: String,
        userId: Int,
        apiType: String
    ): List<AniSyncEntry> {
        val query = """
            query(${'$'}userId: Int!, ${'$'}type: MediaType!, ${'$'}chunk: Int!, ${'$'}perChunk: Int!) {
              MediaListCollection(userId: ${'$'}userId, type: ${'$'}type, chunk: ${'$'}chunk, perChunk: ${'$'}perChunk) {
                lists {
                  entries {
                    id mediaId status score advancedScores progress progressVolumes repeat private
                    hiddenFromStatusLists priority notes customLists updatedAt
                    startedAt { year month day } completedAt { year month day }
                    media {
                      id type title { english romaji native }
                      coverImage { large extraLarge } format episodes chapters genres
                    }
                  }
                }
                hasNextChunk
              }
            }
        """.trimIndent()
        val allEntries = mutableListOf<AniSyncEntry>()
        var chunk = 1
        do {
            val variables = buildJsonObject {
                put("userId", userId)
                put("type", apiType)
                put("chunk", chunk)
                put("perChunk", 500)
            }
            val collection = request(client, token, query, variables).data?.MediaListCollection
                ?: throw IllegalStateException("AniList returned an empty list response.")
            allEntries += collection.lists.flatMap { it.entries }
            chunk++
        } while (collection.hasNextChunk)
        return allEntries.distinctBy { it.mediaId }
    }

    private suspend fun request(
        client: HttpClient,
        token: String,
        query: String,
        variables: JsonObject = buildJsonObject {}
    ): AniSyncEnvelope {
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        return response
    }

    private fun newClient() = HttpClient(Android) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
    }

    private fun AniSyncEntry.toLibraryEntry(
        localType: String,
        scoreFormat: String,
        savedAtOverride: Long? = null
    ) = LibraryEntry(
        id = media.id,
        type = localType,
        title = media.title.display,
        cover = media.coverImage?.url.orEmpty(),
        format = media.format.orEmpty(),
        status = statusFromAni(status, localType),
        progress = progress ?: 0,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat ?: 0,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes ?: 0,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority ?: 0,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists.toLibraryCustomLists(),
        anilistEntryId = id,
        scoreFormat = scoreFormat,
        remoteUpdatedAt = updatedAt,
        lastSyncedAt = System.currentTimeMillis()
    )

    private fun statusFromAni(status: String?, type: String): String = when (status) {
        "CURRENT" -> if (type == "Manga") "Reading" else "Watching"
        "COMPLETED" -> "Completed"
        "PAUSED" -> "On Hold"
        "DROPPED" -> "Dropped"
        "REPEATING" -> "Repeating"
        else -> if (type == "Manga") "Plan to Read" else "Plan to Watch"
    }

    private fun statusToAni(status: String): String = when (status) {
        "Watching", "Reading" -> "CURRENT"
        "Completed" -> "COMPLETED"
        "On Hold" -> "PAUSED"
        "Dropped" -> "DROPPED"
        "Repeating" -> "REPEATING"
        else -> "PLANNING"
    }

    private fun scoreTo100(score: Double?, format: String): Double? {
        if (score == null || score <= 0.0) return null
        return when (format) {
            "POINT_10", "POINT_10_DECIMAL" -> score * 10.0
            "POINT_5" -> score * 20.0
            "POINT_3" -> score / 3.0 * 100.0
            else -> score
        }.coerceIn(0.0, 100.0)
    }
}
}mediaId: Int!) {
              MediaList(userId: ${'$'}userId, mediaId: ${'$'}mediaId) {
                id mediaId status score advancedScores progress progressVolumes repeat private
                hiddenFromStatusLists priority notes customLists updatedAt
                startedAt { year month day } completedAt { year month day }
                media {
                  id type title { english romaji native }
                  coverImage { large extraLarge } format episodes chapters genres
                }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("userId", userId)
            put("mediaId", mediaId)
        }
        return request(client, token, query, variables).data?.MediaList
            ?: throw IllegalStateException("AniList did not return the saved entry for media $mediaId.")
    }

    private suspend fun deleteEntry(client: HttpClient, token: String, entryId: Int) {
        val mutation = """
            mutation(${'$'}id: Int!) {
              DeleteMediaListEntry(id: ${'$'}id) { deleted }
            }
        """.trimIndent()
        val variables = buildJsonObject { put("id", entryId) }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        if (response.data?.DeleteMediaListEntry?.deleted != true) {
            throw IllegalStateException("AniList did not confirm deleting list entry $entryId.")
        }
    }

    private suspend fun saveEntry(
        client: HttpClient,
        token: String,
        entry: LibraryEntry,
        scoreFormat: String,
        listOptions: AniSyncListTypeOptions?
    ): AniSyncSavedEntry {
        val mediaId = entry.providerId.toIntOrNull()
            ?: throw IllegalStateException("Invalid AniList media ID for ${entry.title}.")
        val score = entry.score?.takeIf { it > 0.0 }?.let { value ->
            when (scoreFormat) {
                "POINT_10", "POINT_10_DECIMAL" -> value / 10.0
                "POINT_5" -> value / 20.0
                "POINT_3" -> value / 100.0 * 3.0
                else -> value
            }
        }?.coerceIn(0.0, 100.0)
        val advancedScores = listOptions?.advancedScoring.orEmpty().map { category ->
            entry.advancedScores[category] ?: 0.0
        }
        val customLists = entry.customLists.filterValues { it }.keys.toList()
        val mutation = """
            mutation(
              ${'$'}entryId: Int, ${'$'}mediaId: Int!, ${'$'}status: MediaListStatus!, ${'$'}score: Float,
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                id: ${'$'}entryId, mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            entry.anilistEntryId?.let { put("entryId", it) }
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            score?.let { put("score", it) }
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            if (customLists.isNotEmpty()) put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            if (advancedScores.isNotEmpty()) put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
            put("startedAt", entry.startedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.startedAtMonth?.let { put("month", it) }
                    entry.startedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
            put("completedAt", entry.completedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.completedAtMonth?.let { put("month", it) }
                    entry.completedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
        }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        val saved = response.data?.SaveMediaListEntry
            ?: throw IllegalStateException("AniList did not confirm saving ${entry.title}.")
        if (saved.id <= 0 || saved.updatedAt <= 0L) {
            throw IllegalStateException("AniList returned an incomplete save confirmation for ${entry.title}.")
        }
        return saved
    }

    private suspend fun fetchEntries(
        client: HttpClient,
        token: String,
        userId: Int,
        apiType: String
    ): List<AniSyncEntry> {
        val query = """
            query(${'$'}userId: Int!, ${'$'}type: MediaType!, ${'$'}chunk: Int!, ${'$'}perChunk: Int!) {
              MediaListCollection(userId: ${'$'}userId, type: ${'$'}type, chunk: ${'$'}chunk, perChunk: ${'$'}perChunk) {
                lists {
                  entries {
                    id mediaId status score advancedScores progress progressVolumes repeat private
                    hiddenFromStatusLists priority notes customLists updatedAt
                    startedAt { year month day } completedAt { year month day }
                    media {
                      id type title { english romaji native }
                      coverImage { large extraLarge } format episodes chapters genres
                    }
                  }
                }
                hasNextChunk
              }
            }
        """.trimIndent()
        val allEntries = mutableListOf<AniSyncEntry>()
        var chunk = 1
        do {
            val variables = buildJsonObject {
                put("userId", userId)
                put("type", apiType)
                put("chunk", chunk)
                put("perChunk", 500)
            }
            val collection = request(client, token, query, variables).data?.MediaListCollection
                ?: throw IllegalStateException("AniList returned an empty list response.")
            allEntries += collection.lists.flatMap { it.entries }
            chunk++
        } while (collection.hasNextChunk)
        return allEntries.distinctBy { it.mediaId }
    }

    private suspend fun request(
        client: HttpClient,
        token: String,
        query: String,
        variables: JsonObject = buildJsonObject {}
    ): AniSyncEnvelope {
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        return response
    }

    private fun newClient() = HttpClient(Android) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
    }

    private fun AniSyncEntry.toLibraryEntry(
        localType: String,
        scoreFormat: String,
        savedAtOverride: Long? = null
    ) = LibraryEntry(
        id = media.id,
        type = localType,
        title = media.title.display,
        cover = media.coverImage?.url.orEmpty(),
        format = media.format.orEmpty(),
        status = statusFromAni(status, localType),
        progress = progress ?: 0,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat ?: 0,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes ?: 0,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority ?: 0,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists.toLibraryCustomLists(),
        anilistEntryId = id,
        scoreFormat = scoreFormat,
        remoteUpdatedAt = updatedAt,
        lastSyncedAt = System.currentTimeMillis()
    )

    private fun statusFromAni(status: String?, type: String): String = when (status) {
        "CURRENT" -> if (type == "Manga") "Reading" else "Watching"
        "COMPLETED" -> "Completed"
        "PAUSED" -> "On Hold"
        "DROPPED" -> "Dropped"
        "REPEATING" -> "Repeating"
        else -> if (type == "Manga") "Plan to Read" else "Plan to Watch"
    }

    private fun statusToAni(status: String): String = when (status) {
        "Watching", "Reading" -> "CURRENT"
        "Completed" -> "COMPLETED"
        "On Hold" -> "PAUSED"
        "Dropped" -> "DROPPED"
        "Repeating" -> "REPEATING"
        else -> "PLANNING"
    }

    private fun scoreTo100(score: Double?, format: String): Double? {
        if (score == null || score <= 0.0) return null
        return when (format) {
            "POINT_10", "POINT_10_DECIMAL" -> score * 10.0
            "POINT_5" -> score * 20.0
            "POINT_3" -> score / 3.0 * 100.0
            else -> score
        }.coerceIn(0.0, 100.0)
    }
}
}entryId", "mediaId: ${'
                field: String,
                variable: String,
                type: String,
                value: JsonElement,
                argument: String = field
            ) {
                if (field in fields) {
                    declarations += "${'$'}$variable: $type"
                    arguments += "$argument: ${'$'}$variable"
                    put(variable, value)
                }
            }

            addField("score", "score", "Float", score?.let { JsonPrimitive(it) } ?: JsonNull)
            addField("progress", "progress", "Int", JsonPrimitive(entry.progress))
            addField("progressVolumes", "progressVolumes", "Int", JsonPrimitive(entry.progressVolumes))
            addField("repeatCount", "repeat", "Int", JsonPrimitive(entry.repeatCount), "repeat")
            addField("priority", "priority", "Int", JsonPrimitive(entry.priority))
            addField("isPrivate", "privateValue", "Boolean", JsonPrimitive(entry.isPrivate), "private")
            addField("hiddenFromStatusLists", "hiddenFromStatusLists", "Boolean", JsonPrimitive(entry.hiddenFromStatusLists))
            addField("notes", "notes", "String", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            addField(
                "customLists", "customLists", "[String]",
                JsonArray(entry.customLists.filterValues { it }.keys.map { JsonPrimitive(it) })
            )
            val advancedScores = listOptions?.advancedScoring.orEmpty().map { category ->
                entry.advancedScores[category] ?: 0.0
            }
            addField("advancedScores", "advancedScores", "[Float]", JsonArray(advancedScores.map { JsonPrimitive(it) }))
            val startedAt = entry.startedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.startedAtMonth?.let { put("month", it) }
                    entry.startedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull
            addField("startedAt", "startedAt", "FuzzyDateInput", startedAt)
            val completedAt = entry.completedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.completedAtMonth?.let { put("month", it) }
                    entry.completedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull
            addField("completedAt", "completedAt", "FuzzyDateInput", completedAt)
        }

        val mutation = """
            mutation(${declarations.joinToString(", ")}) {
              SaveMediaListEntry(${arguments.joinToString(", ")}) {
                id mediaId status score advancedScores progress progressVolumes repeat
                private hiddenFromStatusLists priority notes customLists updatedAt
                startedAt { year month day } completedAt { year month day }
                media {
                  id type title { english romaji native }
                  coverImage { large extraLarge } format episodes chapters genres
                }
              }
            }
        """.trimIndent()
        val httpResponse = AniListHttpClient.postGraphQL(mutation, variables, token)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        return response.data?.SaveMediaListEntry
            ?: throw IllegalStateException("AniList did not return the saved entry for ${entry.title}.")
    }

    private suspend fun fetchEntries(
        client: HttpClient,
        token: String,
        userId: Int,
        apiType: String
    ): List<AniSyncEntry> {
        val query = """
            query(${'$'}userId: Int!, ${'$'}type: MediaType!, ${'$'}chunk: Int!, ${'$'}perChunk: Int!) {
              MediaListCollection(userId: ${'$'}userId, type: ${'$'}type, chunk: ${'$'}chunk, perChunk: ${'$'}perChunk) {
                lists {
                  entries {
                    id mediaId status score advancedScores progress progressVolumes repeat private
                    hiddenFromStatusLists priority notes customLists updatedAt
                    startedAt { year month day } completedAt { year month day }
                    media {
                      id type title { english romaji native }
                      coverImage { large extraLarge } format episodes chapters genres
                    }
                  }
                }
                hasNextChunk
              }
            }
        """.trimIndent()
        val allEntries = mutableListOf<AniSyncEntry>()
        var chunk = 1
        do {
            val variables = buildJsonObject {
                put("userId", userId)
                put("type", apiType)
                put("chunk", chunk)
                put("perChunk", 500)
            }
            val collection = request(client, token, query, variables).data?.MediaListCollection
                ?: throw IllegalStateException("AniList returned an empty list response.")
            allEntries += collection.lists.flatMap { it.entries }
            chunk++
        } while (collection.hasNextChunk)
        return allEntries.distinctBy { it.mediaId }
    }

    private suspend fun request(
        client: HttpClient,
        token: String,
        query: String,
        variables: JsonObject = buildJsonObject {}
    ): AniSyncEnvelope {
        val httpResponse = AniListHttpClient.postGraphQL(query, variables, token)
        val response: AniSyncEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        return response
    }

    private fun newClient(): HttpClient = AniListHttpClient.instance

    private fun AniSyncEntry.toLibraryEntry(
        localType: String,
        scoreFormat: String,
        savedAtOverride: Long? = null
    ) = LibraryEntry(
        id = media.id,
        type = localType,
        title = media.title.display,
        cover = media.coverImage?.url.orEmpty(),
        format = media.format.orEmpty(),
        status = statusFromAni(status, localType),
        progress = progress ?: 0,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat ?: 0,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes ?: 0,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority ?: 0,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists.toLibraryCustomLists(),
        anilistEntryId = id,
        scoreFormat = scoreFormat,
        remoteUpdatedAt = updatedAt,
        lastSyncedAt = System.currentTimeMillis()
    )

    private fun statusFromAni(status: String?, type: String): String = when (status) {
        "CURRENT" -> if (type == "Manga") "Reading" else "Watching"
        "COMPLETED" -> "Completed"
        "PAUSED" -> "On Hold"
        "DROPPED" -> "Dropped"
        "REPEATING" -> "Repeating"
        else -> if (type == "Manga") "Plan to Read" else "Plan to Watch"
    }

    private fun statusToAni(status: String): String = when (status) {
        "Watching", "Reading" -> "CURRENT"
        "Completed" -> "COMPLETED"
        "On Hold" -> "PAUSED"
        "Dropped" -> "DROPPED"
        "Repeating" -> "REPEATING"
        else -> "PLANNING"
    }

    private fun scoreTo100(score: Double?, format: String): Double? {
        if (score == null || score <= 0.0) return null
        return when (format) {
            "POINT_10", "POINT_10_DECIMAL" -> score * 10.0
            "POINT_5" -> score * 20.0
            "POINT_3" -> score / 3.0 * 100.0
            else -> score
        }.coerceIn(0.0, 100.0)
    }
}
}userId: Int!, ${'
              MediaList(userId: ${'$'}userId, mediaId: ${'$'}mediaId) {
                id mediaId status score advancedScores progress progressVolumes repeat private
                hiddenFromStatusLists priority notes customLists updatedAt
                startedAt { year month day } completedAt { year month day }
                media {
                  id type title { english romaji native }
                  coverImage { large extraLarge } format episodes chapters genres
                }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("userId", userId)
            put("mediaId", mediaId)
        }
        return request(client, token, query, variables).data?.MediaList
            ?: throw IllegalStateException("AniList did not return the saved entry for media $mediaId.")
    }

    private suspend fun deleteEntry(client: HttpClient, token: String, entryId: Int) {
        val mutation = """
            mutation(${'$'}id: Int!) {
              DeleteMediaListEntry(id: ${'$'}id) { deleted }
            }
        """.trimIndent()
        val variables = buildJsonObject { put("id", entryId) }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        if (response.data?.DeleteMediaListEntry?.deleted != true) {
            throw IllegalStateException("AniList did not confirm deleting list entry $entryId.")
        }
    }

    private suspend fun saveEntry(
        client: HttpClient,
        token: String,
        entry: LibraryEntry,
        scoreFormat: String,
        listOptions: AniSyncListTypeOptions?
    ): AniSyncSavedEntry {
        val mediaId = entry.providerId.toIntOrNull()
            ?: throw IllegalStateException("Invalid AniList media ID for ${entry.title}.")
        val score = entry.score?.takeIf { it > 0.0 }?.let { value ->
            when (scoreFormat) {
                "POINT_10", "POINT_10_DECIMAL" -> value / 10.0
                "POINT_5" -> value / 20.0
                "POINT_3" -> value / 100.0 * 3.0
                else -> value
            }
        }?.coerceIn(0.0, 100.0)
        val advancedScores = listOptions?.advancedScoring.orEmpty().map { category ->
            entry.advancedScores[category] ?: 0.0
        }
        val customLists = entry.customLists.filterValues { it }.keys.toList()
        val mutation = """
            mutation(
              ${'$'}entryId: Int, ${'$'}mediaId: Int!, ${'$'}status: MediaListStatus!, ${'$'}score: Float,
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                id: ${'$'}entryId, mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            entry.anilistEntryId?.let { put("entryId", it) }
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            score?.let { put("score", it) }
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            if (customLists.isNotEmpty()) put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            if (advancedScores.isNotEmpty()) put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
            put("startedAt", entry.startedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.startedAtMonth?.let { put("month", it) }
                    entry.startedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
            put("completedAt", entry.completedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.completedAtMonth?.let { put("month", it) }
                    entry.completedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
        }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        val saved = response.data?.SaveMediaListEntry
            ?: throw IllegalStateException("AniList did not confirm saving ${entry.title}.")
        if (saved.id <= 0 || saved.updatedAt <= 0L) {
            throw IllegalStateException("AniList returned an incomplete save confirmation for ${entry.title}.")
        }
        return saved
    }

    private suspend fun fetchEntries(
        client: HttpClient,
        token: String,
        userId: Int,
        apiType: String
    ): List<AniSyncEntry> {
        val query = """
            query(${'$'}userId: Int!, ${'$'}type: MediaType!, ${'$'}chunk: Int!, ${'$'}perChunk: Int!) {
              MediaListCollection(userId: ${'$'}userId, type: ${'$'}type, chunk: ${'$'}chunk, perChunk: ${'$'}perChunk) {
                lists {
                  entries {
                    id mediaId status score advancedScores progress progressVolumes repeat private
                    hiddenFromStatusLists priority notes customLists updatedAt
                    startedAt { year month day } completedAt { year month day }
                    media {
                      id type title { english romaji native }
                      coverImage { large extraLarge } format episodes chapters genres
                    }
                  }
                }
                hasNextChunk
              }
            }
        """.trimIndent()
        val allEntries = mutableListOf<AniSyncEntry>()
        var chunk = 1
        do {
            val variables = buildJsonObject {
                put("userId", userId)
                put("type", apiType)
                put("chunk", chunk)
                put("perChunk", 500)
            }
            val collection = request(client, token, query, variables).data?.MediaListCollection
                ?: throw IllegalStateException("AniList returned an empty list response.")
            allEntries += collection.lists.flatMap { it.entries }
            chunk++
        } while (collection.hasNextChunk)
        return allEntries.distinctBy { it.mediaId }
    }

    private suspend fun request(
        client: HttpClient,
        token: String,
        query: String,
        variables: JsonObject = buildJsonObject {}
    ): AniSyncEnvelope {
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        return response
    }

    private fun newClient() = HttpClient(Android) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
    }

    private fun AniSyncEntry.toLibraryEntry(
        localType: String,
        scoreFormat: String,
        savedAtOverride: Long? = null
    ) = LibraryEntry(
        id = media.id,
        type = localType,
        title = media.title.display,
        cover = media.coverImage?.url.orEmpty(),
        format = media.format.orEmpty(),
        status = statusFromAni(status, localType),
        progress = progress ?: 0,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat ?: 0,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes ?: 0,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority ?: 0,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists.toLibraryCustomLists(),
        anilistEntryId = id,
        scoreFormat = scoreFormat,
        remoteUpdatedAt = updatedAt,
        lastSyncedAt = System.currentTimeMillis()
    )

    private fun statusFromAni(status: String?, type: String): String = when (status) {
        "CURRENT" -> if (type == "Manga") "Reading" else "Watching"
        "COMPLETED" -> "Completed"
        "PAUSED" -> "On Hold"
        "DROPPED" -> "Dropped"
        "REPEATING" -> "Repeating"
        else -> if (type == "Manga") "Plan to Read" else "Plan to Watch"
    }

    private fun statusToAni(status: String): String = when (status) {
        "Watching", "Reading" -> "CURRENT"
        "Completed" -> "COMPLETED"
        "On Hold" -> "PAUSED"
        "Dropped" -> "DROPPED"
        "Repeating" -> "REPEATING"
        else -> "PLANNING"
    }

    private fun scoreTo100(score: Double?, format: String): Double? {
        if (score == null || score <= 0.0) return null
        return when (format) {
            "POINT_10", "POINT_10_DECIMAL" -> score * 10.0
            "POINT_5" -> score * 20.0
            "POINT_3" -> score / 3.0 * 100.0
            else -> score
        }.coerceIn(0.0, 100.0)
    }
}
}mediaId: Int!) {
              MediaList(userId: ${'$'}userId, mediaId: ${'$'}mediaId) {
                id mediaId status score advancedScores progress progressVolumes repeat private
                hiddenFromStatusLists priority notes customLists updatedAt
                startedAt { year month day } completedAt { year month day }
                media {
                  id type title { english romaji native }
                  coverImage { large extraLarge } format episodes chapters genres
                }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("userId", userId)
            put("mediaId", mediaId)
        }
        return request(client, token, query, variables).data?.MediaList
            ?: throw IllegalStateException("AniList did not return the saved entry for media $mediaId.")
    }

    private suspend fun deleteEntry(client: HttpClient, token: String, entryId: Int) {
        val mutation = """
            mutation(${'$'}id: Int!) {
              DeleteMediaListEntry(id: ${'$'}id) { deleted }
            }
        """.trimIndent()
        val variables = buildJsonObject { put("id", entryId) }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        if (response.data?.DeleteMediaListEntry?.deleted != true) {
            throw IllegalStateException("AniList did not confirm deleting list entry $entryId.")
        }
    }

    private suspend fun saveEntry(
        client: HttpClient,
        token: String,
        entry: LibraryEntry,
        scoreFormat: String,
        listOptions: AniSyncListTypeOptions?
    ): AniSyncSavedEntry {
        val mediaId = entry.providerId.toIntOrNull()
            ?: throw IllegalStateException("Invalid AniList media ID for ${entry.title}.")
        val score = entry.score?.takeIf { it > 0.0 }?.let { value ->
            when (scoreFormat) {
                "POINT_10", "POINT_10_DECIMAL" -> value / 10.0
                "POINT_5" -> value / 20.0
                "POINT_3" -> value / 100.0 * 3.0
                else -> value
            }
        }?.coerceIn(0.0, 100.0)
        val advancedScores = listOptions?.advancedScoring.orEmpty().map { category ->
            entry.advancedScores[category] ?: 0.0
        }
        val customLists = entry.customLists.filterValues { it }.keys.toList()
        val mutation = """
            mutation(
              ${'$'}entryId: Int, ${'$'}mediaId: Int!, ${'$'}status: MediaListStatus!, ${'$'}score: Float,
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                id: ${'$'}entryId, mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            entry.anilistEntryId?.let { put("entryId", it) }
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            score?.let { put("score", it) }
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            if (customLists.isNotEmpty()) put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            if (advancedScores.isNotEmpty()) put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
            put("startedAt", entry.startedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.startedAtMonth?.let { put("month", it) }
                    entry.startedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
            put("completedAt", entry.completedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.completedAtMonth?.let { put("month", it) }
                    entry.completedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
        }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        val saved = response.data?.SaveMediaListEntry
            ?: throw IllegalStateException("AniList did not confirm saving ${entry.title}.")
        if (saved.id <= 0 || saved.updatedAt <= 0L) {
            throw IllegalStateException("AniList returned an incomplete save confirmation for ${entry.title}.")
        }
        return saved
    }

    private suspend fun fetchEntries(
        client: HttpClient,
        token: String,
        userId: Int,
        apiType: String
    ): List<AniSyncEntry> {
        val query = """
            query(${'$'}userId: Int!, ${'$'}type: MediaType!, ${'$'}chunk: Int!, ${'$'}perChunk: Int!) {
              MediaListCollection(userId: ${'$'}userId, type: ${'$'}type, chunk: ${'$'}chunk, perChunk: ${'$'}perChunk) {
                lists {
                  entries {
                    id mediaId status score advancedScores progress progressVolumes repeat private
                    hiddenFromStatusLists priority notes customLists updatedAt
                    startedAt { year month day } completedAt { year month day }
                    media {
                      id type title { english romaji native }
                      coverImage { large extraLarge } format episodes chapters genres
                    }
                  }
                }
                hasNextChunk
              }
            }
        """.trimIndent()
        val allEntries = mutableListOf<AniSyncEntry>()
        var chunk = 1
        do {
            val variables = buildJsonObject {
                put("userId", userId)
                put("type", apiType)
                put("chunk", chunk)
                put("perChunk", 500)
            }
            val collection = request(client, token, query, variables).data?.MediaListCollection
                ?: throw IllegalStateException("AniList returned an empty list response.")
            allEntries += collection.lists.flatMap { it.entries }
            chunk++
        } while (collection.hasNextChunk)
        return allEntries.distinctBy { it.mediaId }
    }

    private suspend fun request(
        client: HttpClient,
        token: String,
        query: String,
        variables: JsonObject = buildJsonObject {}
    ): AniSyncEnvelope {
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        return response
    }

    private fun newClient() = HttpClient(Android) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
    }

    private fun AniSyncEntry.toLibraryEntry(
        localType: String,
        scoreFormat: String,
        savedAtOverride: Long? = null
    ) = LibraryEntry(
        id = media.id,
        type = localType,
        title = media.title.display,
        cover = media.coverImage?.url.orEmpty(),
        format = media.format.orEmpty(),
        status = statusFromAni(status, localType),
        progress = progress ?: 0,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat ?: 0,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes ?: 0,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority ?: 0,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists.toLibraryCustomLists(),
        anilistEntryId = id,
        scoreFormat = scoreFormat,
        remoteUpdatedAt = updatedAt,
        lastSyncedAt = System.currentTimeMillis()
    )

    private fun statusFromAni(status: String?, type: String): String = when (status) {
        "CURRENT" -> if (type == "Manga") "Reading" else "Watching"
        "COMPLETED" -> "Completed"
        "PAUSED" -> "On Hold"
        "DROPPED" -> "Dropped"
        "REPEATING" -> "Repeating"
        else -> if (type == "Manga") "Plan to Read" else "Plan to Watch"
    }

    private fun statusToAni(status: String): String = when (status) {
        "Watching", "Reading" -> "CURRENT"
        "Completed" -> "COMPLETED"
        "On Hold" -> "PAUSED"
        "Dropped" -> "DROPPED"
        "Repeating" -> "REPEATING"
        else -> "PLANNING"
    }

    private fun scoreTo100(score: Double?, format: String): Double? {
        if (score == null || score <= 0.0) return null
        return when (format) {
            "POINT_10", "POINT_10_DECIMAL" -> score * 10.0
            "POINT_5" -> score * 20.0
            "POINT_3" -> score / 3.0 * 100.0
            else -> score
        }.coerceIn(0.0, 100.0)
    }
}
}mediaId")

        val variables = buildJsonObject {
            entry.anilistEntryId?.let { put("entryId", it) }
            put("mediaId", mediaId)

            fun addField(
                field: String,
                variable: String,
                type: String,
                value: JsonElement,
                argument: String = field
            ) {
                if (field in fields) {
                    declarations += "${'$'}$variable: $type"
                    arguments += "$argument: ${'$'}$variable"
                    put(variable, value)
                }
            }

            addField("score", "score", "Float", score?.let { JsonPrimitive(it) } ?: JsonNull)
            addField("progress", "progress", "Int", JsonPrimitive(entry.progress))
            addField("progressVolumes", "progressVolumes", "Int", JsonPrimitive(entry.progressVolumes))
            addField("repeatCount", "repeat", "Int", JsonPrimitive(entry.repeatCount), "repeat")
            addField("priority", "priority", "Int", JsonPrimitive(entry.priority))
            addField("isPrivate", "privateValue", "Boolean", JsonPrimitive(entry.isPrivate), "private")
            addField("hiddenFromStatusLists", "hiddenFromStatusLists", "Boolean", JsonPrimitive(entry.hiddenFromStatusLists))
            addField("notes", "notes", "String", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            addField(
                "customLists", "customLists", "[String]",
                JsonArray(entry.customLists.filterValues { it }.keys.map { JsonPrimitive(it) })
            )
            val advancedScores = listOptions?.advancedScoring.orEmpty().map { category ->
                entry.advancedScores[category] ?: 0.0
            }
            addField("advancedScores", "advancedScores", "[Float]", JsonArray(advancedScores.map { JsonPrimitive(it) }))
            val startedAt = entry.startedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.startedAtMonth?.let { put("month", it) }
                    entry.startedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull
            addField("startedAt", "startedAt", "FuzzyDateInput", startedAt)
            val completedAt = entry.completedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.completedAtMonth?.let { put("month", it) }
                    entry.completedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull
            addField("completedAt", "completedAt", "FuzzyDateInput", completedAt)
        }

        val mutation = """
            mutation(${declarations.joinToString(", ")}) {
              SaveMediaListEntry(${arguments.joinToString(", ")}) {
                id mediaId status score advancedScores progress progressVolumes repeat
                private hiddenFromStatusLists priority notes customLists updatedAt
                startedAt { year month day } completedAt { year month day }
                media {
                  id type title { english romaji native }
                  coverImage { large extraLarge } format episodes chapters genres
                }
              }
            }
        """.trimIndent()
        val httpResponse = AniListHttpClient.postGraphQL(mutation, variables, token)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        return response.data?.SaveMediaListEntry
            ?: throw IllegalStateException("AniList did not return the saved entry for ${entry.title}.")
    }

    private suspend fun fetchEntries(
        client: HttpClient,
        token: String,
        userId: Int,
        apiType: String
    ): List<AniSyncEntry> {
        val query = """
            query(${'$'}userId: Int!, ${'$'}type: MediaType!, ${'$'}chunk: Int!, ${'$'}perChunk: Int!) {
              MediaListCollection(userId: ${'$'}userId, type: ${'$'}type, chunk: ${'$'}chunk, perChunk: ${'$'}perChunk) {
                lists {
                  entries {
                    id mediaId status score advancedScores progress progressVolumes repeat private
                    hiddenFromStatusLists priority notes customLists updatedAt
                    startedAt { year month day } completedAt { year month day }
                    media {
                      id type title { english romaji native }
                      coverImage { large extraLarge } format episodes chapters genres
                    }
                  }
                }
                hasNextChunk
              }
            }
        """.trimIndent()
        val allEntries = mutableListOf<AniSyncEntry>()
        var chunk = 1
        do {
            val variables = buildJsonObject {
                put("userId", userId)
                put("type", apiType)
                put("chunk", chunk)
                put("perChunk", 500)
            }
            val collection = request(client, token, query, variables).data?.MediaListCollection
                ?: throw IllegalStateException("AniList returned an empty list response.")
            allEntries += collection.lists.flatMap { it.entries }
            chunk++
        } while (collection.hasNextChunk)
        return allEntries.distinctBy { it.mediaId }
    }

    private suspend fun request(
        client: HttpClient,
        token: String,
        query: String,
        variables: JsonObject = buildJsonObject {}
    ): AniSyncEnvelope {
        val httpResponse = AniListHttpClient.postGraphQL(query, variables, token)
        val response: AniSyncEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        return response
    }

    private fun newClient(): HttpClient = AniListHttpClient.instance

    private fun AniSyncEntry.toLibraryEntry(
        localType: String,
        scoreFormat: String,
        savedAtOverride: Long? = null
    ) = LibraryEntry(
        id = media.id,
        type = localType,
        title = media.title.display,
        cover = media.coverImage?.url.orEmpty(),
        format = media.format.orEmpty(),
        status = statusFromAni(status, localType),
        progress = progress ?: 0,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat ?: 0,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes ?: 0,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority ?: 0,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists.toLibraryCustomLists(),
        anilistEntryId = id,
        scoreFormat = scoreFormat,
        remoteUpdatedAt = updatedAt,
        lastSyncedAt = System.currentTimeMillis()
    )

    private fun statusFromAni(status: String?, type: String): String = when (status) {
        "CURRENT" -> if (type == "Manga") "Reading" else "Watching"
        "COMPLETED" -> "Completed"
        "PAUSED" -> "On Hold"
        "DROPPED" -> "Dropped"
        "REPEATING" -> "Repeating"
        else -> if (type == "Manga") "Plan to Read" else "Plan to Watch"
    }

    private fun statusToAni(status: String): String = when (status) {
        "Watching", "Reading" -> "CURRENT"
        "Completed" -> "COMPLETED"
        "On Hold" -> "PAUSED"
        "Dropped" -> "DROPPED"
        "Repeating" -> "REPEATING"
        else -> "PLANNING"
    }

    private fun scoreTo100(score: Double?, format: String): Double? {
        if (score == null || score <= 0.0) return null
        return when (format) {
            "POINT_10", "POINT_10_DECIMAL" -> score * 10.0
            "POINT_5" -> score * 20.0
            "POINT_3" -> score / 3.0 * 100.0
            else -> score
        }.coerceIn(0.0, 100.0)
    }
}
}userId: Int!, ${'
              MediaList(userId: ${'$'}userId, mediaId: ${'$'}mediaId) {
                id mediaId status score advancedScores progress progressVolumes repeat private
                hiddenFromStatusLists priority notes customLists updatedAt
                startedAt { year month day } completedAt { year month day }
                media {
                  id type title { english romaji native }
                  coverImage { large extraLarge } format episodes chapters genres
                }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("userId", userId)
            put("mediaId", mediaId)
        }
        return request(client, token, query, variables).data?.MediaList
            ?: throw IllegalStateException("AniList did not return the saved entry for media $mediaId.")
    }

    private suspend fun deleteEntry(client: HttpClient, token: String, entryId: Int) {
        val mutation = """
            mutation(${'$'}id: Int!) {
              DeleteMediaListEntry(id: ${'$'}id) { deleted }
            }
        """.trimIndent()
        val variables = buildJsonObject { put("id", entryId) }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        if (response.data?.DeleteMediaListEntry?.deleted != true) {
            throw IllegalStateException("AniList did not confirm deleting list entry $entryId.")
        }
    }

    private suspend fun saveEntry(
        client: HttpClient,
        token: String,
        entry: LibraryEntry,
        scoreFormat: String,
        listOptions: AniSyncListTypeOptions?
    ): AniSyncSavedEntry {
        val mediaId = entry.providerId.toIntOrNull()
            ?: throw IllegalStateException("Invalid AniList media ID for ${entry.title}.")
        val score = entry.score?.takeIf { it > 0.0 }?.let { value ->
            when (scoreFormat) {
                "POINT_10", "POINT_10_DECIMAL" -> value / 10.0
                "POINT_5" -> value / 20.0
                "POINT_3" -> value / 100.0 * 3.0
                else -> value
            }
        }?.coerceIn(0.0, 100.0)
        val advancedScores = listOptions?.advancedScoring.orEmpty().map { category ->
            entry.advancedScores[category] ?: 0.0
        }
        val customLists = entry.customLists.filterValues { it }.keys.toList()
        val mutation = """
            mutation(
              ${'$'}entryId: Int, ${'$'}mediaId: Int!, ${'$'}status: MediaListStatus!, ${'$'}score: Float,
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                id: ${'$'}entryId, mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            entry.anilistEntryId?.let { put("entryId", it) }
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            score?.let { put("score", it) }
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            if (customLists.isNotEmpty()) put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            if (advancedScores.isNotEmpty()) put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
            put("startedAt", entry.startedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.startedAtMonth?.let { put("month", it) }
                    entry.startedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
            put("completedAt", entry.completedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.completedAtMonth?.let { put("month", it) }
                    entry.completedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
        }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        val saved = response.data?.SaveMediaListEntry
            ?: throw IllegalStateException("AniList did not confirm saving ${entry.title}.")
        if (saved.id <= 0 || saved.updatedAt <= 0L) {
            throw IllegalStateException("AniList returned an incomplete save confirmation for ${entry.title}.")
        }
        return saved
    }

    private suspend fun fetchEntries(
        client: HttpClient,
        token: String,
        userId: Int,
        apiType: String
    ): List<AniSyncEntry> {
        val query = """
            query(${'$'}userId: Int!, ${'$'}type: MediaType!, ${'$'}chunk: Int!, ${'$'}perChunk: Int!) {
              MediaListCollection(userId: ${'$'}userId, type: ${'$'}type, chunk: ${'$'}chunk, perChunk: ${'$'}perChunk) {
                lists {
                  entries {
                    id mediaId status score advancedScores progress progressVolumes repeat private
                    hiddenFromStatusLists priority notes customLists updatedAt
                    startedAt { year month day } completedAt { year month day }
                    media {
                      id type title { english romaji native }
                      coverImage { large extraLarge } format episodes chapters genres
                    }
                  }
                }
                hasNextChunk
              }
            }
        """.trimIndent()
        val allEntries = mutableListOf<AniSyncEntry>()
        var chunk = 1
        do {
            val variables = buildJsonObject {
                put("userId", userId)
                put("type", apiType)
                put("chunk", chunk)
                put("perChunk", 500)
            }
            val collection = request(client, token, query, variables).data?.MediaListCollection
                ?: throw IllegalStateException("AniList returned an empty list response.")
            allEntries += collection.lists.flatMap { it.entries }
            chunk++
        } while (collection.hasNextChunk)
        return allEntries.distinctBy { it.mediaId }
    }

    private suspend fun request(
        client: HttpClient,
        token: String,
        query: String,
        variables: JsonObject = buildJsonObject {}
    ): AniSyncEnvelope {
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        return response
    }

    private fun newClient() = HttpClient(Android) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
    }

    private fun AniSyncEntry.toLibraryEntry(
        localType: String,
        scoreFormat: String,
        savedAtOverride: Long? = null
    ) = LibraryEntry(
        id = media.id,
        type = localType,
        title = media.title.display,
        cover = media.coverImage?.url.orEmpty(),
        format = media.format.orEmpty(),
        status = statusFromAni(status, localType),
        progress = progress ?: 0,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat ?: 0,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes ?: 0,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority ?: 0,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists.toLibraryCustomLists(),
        anilistEntryId = id,
        scoreFormat = scoreFormat,
        remoteUpdatedAt = updatedAt,
        lastSyncedAt = System.currentTimeMillis()
    )

    private fun statusFromAni(status: String?, type: String): String = when (status) {
        "CURRENT" -> if (type == "Manga") "Reading" else "Watching"
        "COMPLETED" -> "Completed"
        "PAUSED" -> "On Hold"
        "DROPPED" -> "Dropped"
        "REPEATING" -> "Repeating"
        else -> if (type == "Manga") "Plan to Read" else "Plan to Watch"
    }

    private fun statusToAni(status: String): String = when (status) {
        "Watching", "Reading" -> "CURRENT"
        "Completed" -> "COMPLETED"
        "On Hold" -> "PAUSED"
        "Dropped" -> "DROPPED"
        "Repeating" -> "REPEATING"
        else -> "PLANNING"
    }

    private fun scoreTo100(score: Double?, format: String): Double? {
        if (score == null || score <= 0.0) return null
        return when (format) {
            "POINT_10", "POINT_10_DECIMAL" -> score * 10.0
            "POINT_5" -> score * 20.0
            "POINT_3" -> score / 3.0 * 100.0
            else -> score
        }.coerceIn(0.0, 100.0)
    }
}
}mediaId: Int!) {
              MediaList(userId: ${'$'}userId, mediaId: ${'$'}mediaId) {
                id mediaId status score advancedScores progress progressVolumes repeat private
                hiddenFromStatusLists priority notes customLists updatedAt
                startedAt { year month day } completedAt { year month day }
                media {
                  id type title { english romaji native }
                  coverImage { large extraLarge } format episodes chapters genres
                }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("userId", userId)
            put("mediaId", mediaId)
        }
        return request(client, token, query, variables).data?.MediaList
            ?: throw IllegalStateException("AniList did not return the saved entry for media $mediaId.")
    }

    private suspend fun deleteEntry(client: HttpClient, token: String, entryId: Int) {
        val mutation = """
            mutation(${'$'}id: Int!) {
              DeleteMediaListEntry(id: ${'$'}id) { deleted }
            }
        """.trimIndent()
        val variables = buildJsonObject { put("id", entryId) }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.displayMessage()) }
        if (response.data?.DeleteMediaListEntry?.deleted != true) {
            throw IllegalStateException("AniList did not confirm deleting list entry $entryId.")
        }
    }

    private suspend fun saveEntry(
        client: HttpClient,
        token: String,
        entry: LibraryEntry,
        scoreFormat: String,
        listOptions: AniSyncListTypeOptions?
    ): AniSyncSavedEntry {
        val mediaId = entry.providerId.toIntOrNull()
            ?: throw IllegalStateException("Invalid AniList media ID for ${entry.title}.")
        val score = entry.score?.takeIf { it > 0.0 }?.let { value ->
            when (scoreFormat) {
                "POINT_10", "POINT_10_DECIMAL" -> value / 10.0
                "POINT_5" -> value / 20.0
                "POINT_3" -> value / 100.0 * 3.0
                else -> value
            }
        }?.coerceIn(0.0, 100.0)
        val advancedScores = listOptions?.advancedScoring.orEmpty().map { category ->
            entry.advancedScores[category] ?: 0.0
        }
        val customLists = entry.customLists.filterValues { it }.keys.toList()
        val mutation = """
            mutation(
              ${'$'}entryId: Int, ${'$'}mediaId: Int!, ${'$'}status: MediaListStatus!, ${'$'}score: Float,
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                id: ${'$'}entryId, mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            entry.anilistEntryId?.let { put("entryId", it) }
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            score?.let { put("score", it) }
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            if (customLists.isNotEmpty()) put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            if (advancedScores.isNotEmpty()) put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
            put("startedAt", entry.startedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.startedAtMonth?.let { put("month", it) }
                    entry.startedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
            put("completedAt", entry.completedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.completedAtMonth?.let { put("month", it) }
                    entry.completedAtDay?.let { put("day", it) }
                }
            } ?: JsonNull)
        }
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncMutationEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        val saved = response.data?.SaveMediaListEntry
            ?: throw IllegalStateException("AniList did not confirm saving ${entry.title}.")
        if (saved.id <= 0 || saved.updatedAt <= 0L) {
            throw IllegalStateException("AniList returned an incomplete save confirmation for ${entry.title}.")
        }
        return saved
    }

    private suspend fun fetchEntries(
        client: HttpClient,
        token: String,
        userId: Int,
        apiType: String
    ): List<AniSyncEntry> {
        val query = """
            query(${'$'}userId: Int!, ${'$'}type: MediaType!, ${'$'}chunk: Int!, ${'$'}perChunk: Int!) {
              MediaListCollection(userId: ${'$'}userId, type: ${'$'}type, chunk: ${'$'}chunk, perChunk: ${'$'}perChunk) {
                lists {
                  entries {
                    id mediaId status score advancedScores progress progressVolumes repeat private
                    hiddenFromStatusLists priority notes customLists updatedAt
                    startedAt { year month day } completedAt { year month day }
                    media {
                      id type title { english romaji native }
                      coverImage { large extraLarge } format episodes chapters genres
                    }
                  }
                }
                hasNextChunk
              }
            }
        """.trimIndent()
        val allEntries = mutableListOf<AniSyncEntry>()
        var chunk = 1
        do {
            val variables = buildJsonObject {
                put("userId", userId)
                put("type", apiType)
                put("chunk", chunk)
                put("perChunk", 500)
            }
            val collection = request(client, token, query, variables).data?.MediaListCollection
                ?: throw IllegalStateException("AniList returned an empty list response.")
            allEntries += collection.lists.flatMap { it.entries }
            chunk++
        } while (collection.hasNextChunk)
        return allEntries.distinctBy { it.mediaId }
    }

    private suspend fun request(
        client: HttpClient,
        token: String,
        query: String,
        variables: JsonObject = buildJsonObject {}
    ): AniSyncEnvelope {
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniSyncEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        return response
    }

    private fun newClient() = HttpClient(Android) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
    }

    private fun AniSyncEntry.toLibraryEntry(
        localType: String,
        scoreFormat: String,
        savedAtOverride: Long? = null
    ) = LibraryEntry(
        id = media.id,
        type = localType,
        title = media.title.display,
        cover = media.coverImage?.url.orEmpty(),
        format = media.format.orEmpty(),
        status = statusFromAni(status, localType),
        progress = progress ?: 0,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat ?: 0,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes ?: 0,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority ?: 0,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists.toLibraryCustomLists(),
        anilistEntryId = id,
        scoreFormat = scoreFormat,
        remoteUpdatedAt = updatedAt,
        lastSyncedAt = System.currentTimeMillis()
    )

    private fun statusFromAni(status: String?, type: String): String = when (status) {
        "CURRENT" -> if (type == "Manga") "Reading" else "Watching"
        "COMPLETED" -> "Completed"
        "PAUSED" -> "On Hold"
        "DROPPED" -> "Dropped"
        "REPEATING" -> "Repeating"
        else -> if (type == "Manga") "Plan to Read" else "Plan to Watch"
    }

    private fun statusToAni(status: String): String = when (status) {
        "Watching", "Reading" -> "CURRENT"
        "Completed" -> "COMPLETED"
        "On Hold" -> "PAUSED"
        "Dropped" -> "DROPPED"
        "Repeating" -> "REPEATING"
        else -> "PLANNING"
    }

    private fun scoreTo100(score: Double?, format: String): Double? {
        if (score == null || score <= 0.0) return null
        return when (format) {
            "POINT_10", "POINT_10_DECIMAL" -> score * 10.0
            "POINT_5" -> score * 20.0
            "POINT_3" -> score / 3.0 * 100.0
            else -> score
        }.coerceIn(0.0, 100.0)
    }
}
