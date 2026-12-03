package com.rykocollection.app.ui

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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val ANI_GRAPHQL = "https://graphql.anilist.co"

@Serializable private data class AniSyncRequest(val query: String, val variables: JsonObject = buildJsonObject {})
@Serializable private data class AniSyncEnvelope(val data: AniSyncData? = null, val errors: List<AniSyncError> = emptyList())
@Serializable private data class AniSyncError(val message: String = "AniList request failed")
@Serializable private data class AniSyncData(
    val Viewer: AniSyncViewer? = null,
    val MediaListCollection: AniSyncCollection? = null
)
@Serializable private data class AniSyncMutationData(
    val SaveMediaListEntry: AniSyncSavedEntry? = null,
    val DeleteMediaListEntry: AniSyncDeleted? = null
)
@Serializable private data class AniSyncMutationEnvelope(
    val data: AniSyncMutationData? = null,
    val errors: List<AniSyncError> = emptyList()
)
@Serializable private data class AniSyncSavedEntry(val id: Int = 0, val updatedAt: Long = 0)
@Serializable private data class AniSyncDeleted(val deleted: Boolean = false)
data class AniListSyncResult(
    val imported: Int,
    val uploaded: Int,
    val conflicts: Int,
    val failedDeletions: Int = 0
)
@Serializable private data class AniSyncViewer(
    val id: Int,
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
    val progress: Int = 0,
    val progressVolumes: Int = 0,
    val advancedScores: Map<String, Double> = emptyMap(),
    val repeat: Int = 0,
    val notes: String? = null,
    val priority: Int = 0,
    @SerialName("private") val isPrivate: Boolean = false,
    val hiddenFromStatusLists: Boolean = false,
    val customLists: Map<String, Boolean> = emptyMap(),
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

/** Syncs AniList-owned entries only. Other providers are never uploaded. */
class AniListSyncRepository(private val context: Context) {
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
                val saved = saveEntry(client, token, local, options?.scoreFormat ?: local.scoreFormat, listOptions)
                if (!markSyncedIfUnchanged(local.type, local, saved)) {
                    throw IllegalStateException("The local entry changed while resolving. The conflict has been kept.")
                }
            } finally { client.close() }
        } else {
            LibraryStore.save(context, Json.decodeFromString<LibraryEntry>(conflict.remoteSnapshotJson))
        }
        dao.complete(conflict.id)
        return true
    }
    suspend fun importMyList(): Int {
        val token = AniListAuthStore.token(context)
            ?: throw IllegalStateException("Connect your AniList account before importing your list.")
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
     * Three-way timestamp comparison against the last confirmed AniList revision.
     * Both-side changes are stored for explicit user resolution.
     */
    suspend fun syncMyList(): AniListSyncResult {
        val token = AniListAuthStore.token(context)
            ?: throw IllegalStateException("Connect your AniList account before syncing.")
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
                                LibraryStore.save(context, remoteEntry.toLibraryEntry(localType, scoreFormat, localEntry.savedAt))
                                imported++
                            }
                            AniListSyncDecision.UPLOAD_LOCAL -> {
                                val saved = saveEntry(client, token, localEntry, scoreFormat, listOptions)
                                markSyncedIfUnchanged(localType, localEntry, saved)
                                uploaded++
                            }
                            AniListSyncDecision.CONFLICT_UPLOAD_LOCAL,
                            AniListSyncDecision.CONFLICT_IMPORT_REMOTE -> {
                                conflicts++
                                val remoteSnapshot = remoteEntry.toLibraryEntry(localType, scoreFormat, localEntry.savedAt)
                                conflictDao.upsert(AniListSyncConflictEntity(
                                    mediaType = localType, provider = "AniList", providerId = localEntry.providerId,
                                    title = localEntry.title, cover = localEntry.cover,
                                    localSnapshotJson = Json.encodeToString(localEntry),
                                    remoteSnapshotJson = Json.encodeToString(remoteSnapshot),
                                    localUpdatedAt = localEntry.updatedAt, remoteUpdatedAt = remoteEntry.updatedAt,
                                    createdAt = System.currentTimeMillis()
                                ))
                            }
                        }
                    }
                }

                // Local additions are uploaded; non-AniList providers are excluded above.
                localEntries.filter { it.providerId.toInt() !in remoteByMediaId.keys && (it.type + ":" + it.provider + ":" + it.providerId) !in unresolvedKeys }.forEach { entry ->
                    val saved = saveEntry(client, token, entry, scoreFormat, listOptions)
                    markSyncedIfUnchanged(localType, entry, saved)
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

    private fun markSyncedIfUnchanged(
        localType: String,
        snapshot: LibraryEntry,
        saved: AniSyncSavedEntry
    ): Boolean {
        val current = LibraryStore.entries(context, localType).firstOrNull {
            it.provider.equals("AniList", true) && it.providerId == snapshot.providerId
        } ?: return false
        if (current.updatedAt != snapshot.updatedAt) return false
        LibraryStore.save(
            context,
            current.copy(
                updatedAt = saved.updatedAt * 1000L,
                remoteUpdatedAt = saved.updatedAt,
                lastSyncedAt = System.currentTimeMillis(),
                anilistEntryId = saved.id
            )
        )
        return true
    }

    private suspend fun deleteEntry(client: HttpClient, token: String, entryId: Int) {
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
        val variables = buildJsonObject { put("id", entryId) }
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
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
        val score = entry.score?.let { value ->
            when (scoreFormat) {
                "POINT_10", "POINT_10_DECIMAL" -> value / 10.0
                "POINT_5" -> value / 20.0
                "POINT_3" -> value / 100.0 * 3.0
                else -> value
            }
        } ?: 0.0
        val advancedScores = listOptions?.advancedScoring.orEmpty().map { category ->
            entry.advancedScores[category] ?: 0.0
        }
        val customLists = entry.customLists.filterValues { it }.keys.toList()
        val mutation = """
            mutation(
              ${'
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                id: ${' ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("entryId", entry.anilistEntryId?.let(::JsonPrimitive) ?: JsonNull)
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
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
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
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
        val response: AniSyncEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }.body()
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
        progress = progress,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists,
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
}entryId: Int, ${'
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("entryId", entry.anilistEntryId?.let { JsonPrimitive(it) } ?: JsonNull)
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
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
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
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
        val response: AniSyncEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }.body()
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
        progress = progress,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists,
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
}mediaId: Int!, ${'
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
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
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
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
        val response: AniSyncEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }.body()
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
        progress = progress,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists,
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
}status: MediaListStatus!, ${'
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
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
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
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
        val response: AniSyncEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }.body()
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
        progress = progress,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists,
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
}score: Float,
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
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
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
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
        val response: AniSyncEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }.body()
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
        progress = progress,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists,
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
}entryId, mediaId: ${' ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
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
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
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
        val response: AniSyncEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }.body()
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
        progress = progress,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists,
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
}entryId: Int, ${'
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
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
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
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
        val response: AniSyncEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }.body()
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
        progress = progress,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists,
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
}mediaId: Int!, ${'
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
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
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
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
        val response: AniSyncEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }.body()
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
        progress = progress,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists,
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
}status: MediaListStatus!, ${'
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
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
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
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
        val response: AniSyncEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }.body()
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
        progress = progress,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists,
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
}score: Float,
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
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
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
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
        val response: AniSyncEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }.body()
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
        progress = progress,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists,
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
}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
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
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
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
        val response: AniSyncEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }.body()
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
        progress = progress,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists,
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
}entryId: Int, ${'
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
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
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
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
        val response: AniSyncEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }.body()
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
        progress = progress,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists,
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
}mediaId: Int!, ${'
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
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
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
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
        val response: AniSyncEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }.body()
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
        progress = progress,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists,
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
}status: MediaListStatus!, ${'
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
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
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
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
        val response: AniSyncEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }.body()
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
        progress = progress,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists,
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
}score: Float,
              ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}repeat: Int,
              ${'$'}priority: Int, ${'$'}private: Boolean, ${'$'}hiddenFromStatusLists: Boolean,
              ${'$'}notes: String, ${'$'}customLists: [String],
              ${'$'}advancedScores: [Float], ${'$'}startedAt: FuzzyDateInput,
              ${'$'}completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes,
                repeat: ${'$'}repeat, priority: ${'$'}priority, private: ${'$'}private,
                hiddenFromStatusLists: ${'$'}hiddenFromStatusLists, notes: ${'$'}notes,
                customLists: ${'$'}customLists, advancedScores: ${'$'}advancedScores,
                startedAt: ${'$'}startedAt, completedAt: ${'$'}completedAt
              ) { id updatedAt }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("progressVolumes", entry.progressVolumes)
            put("repeat", entry.repeatCount)
            put("priority", entry.priority)
            put("private", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { JsonPrimitive(it) } ?: JsonNull)
            put("customLists", JsonArray(customLists.map { JsonPrimitive(it) }))
            put("advancedScores", JsonArray(advancedScores.map { JsonPrimitive(it) }))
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
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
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
        val response: AniSyncEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer ${token}")
            setBody(AniSyncRequest(query, variables))
        }.body()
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
        progress = progress,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L,
        genres = media.genres,
        provider = "AniList",
        providerId = media.id.toString(),
        score = scoreTo100(score, scoreFormat),
        notes = notes,
        repeatCount = repeat,
        updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes,
        advancedScores = advancedScores,
        startedAtYear = startedAt?.year,
        startedAtMonth = startedAt?.month,
        startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year,
        completedAtMonth = completedAt?.month,
        completedAtDay = completedAt?.day,
        priority = priority,
        isPrivate = isPrivate,
        hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists,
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
