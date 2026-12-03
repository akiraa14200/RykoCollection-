package com.rykocollection.app.ui

import android.content.Context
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
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val ANI_GRAPHQL = "https://graphql.anilist.co"

@Serializable private data class AniSyncRequest(val query: String, val variables: JsonObject = buildJsonObject {})
@Serializable private data class AniSyncEnvelope(val data: AniSyncData? = null, val errors: List<AniSyncError> = emptyList())
@Serializable private data class AniSyncError(val message: String = "AniList request failed")
@Serializable private data class AniSyncData(
    val Viewer: AniSyncViewer? = null,
    val MediaListCollection: AniSyncCollection? = null,
)

@Serializable private data class AniSyncMutationData(val SaveMediaListEntry: AniSyncSavedEntry? = null, val DeleteMediaListEntry: AniSyncDeleted? = null)
@Serializable private data class AniSyncDeleted(val deleted: Boolean = false)
@Serializable private data class AniSyncMutationEnvelope(val data: AniSyncMutationData? = null, val errors: List<AniSyncError> = emptyList())
@Serializable private data class AniSyncSavedEntry(val id: Int = 0, val updatedAt: Long = 0)
data class AniListSyncResult(val imported: Int, val uploaded: Int, val conflicts: Int, val failedDeletions: Int = 0)
@Serializable private data class AniSyncViewer(val id: Int, val mediaListOptions: AniSyncListOptions? = null)
@Serializable private data class AniSyncListOptions(val scoreFormat: String? = null)
@Serializable private data class AniSyncCollection(val lists: List<AniSyncList> = emptyList(), val hasNextChunk: Boolean = false)
@Serializable private data class AniSyncList(val entries: List<AniSyncEntry> = emptyList())
@Serializable private data class AniSyncEntry(
    val id: Int, val mediaId: Int, val status: String? = null, val score: Double? = null,
    val progress: Int = 0, val progressVolumes: Int = 0, val advancedScores: List<Double> = emptyList(),
    val repeat: Int = 0, val notes: String? = null, val priority: Int = 0,
    @SerialName("private") val isPrivate: Boolean = false,
    val hiddenFromStatusLists: Boolean = false, val customLists: List<String> = emptyList(),
    val startedAt: AniSyncFuzzyDate? = null, val completedAt: AniSyncFuzzyDate? = null,
    val updatedAt: Long = 0, val media: AniSyncMedia
)
@Serializable private data class AniSyncFuzzyDate(val year: Int? = null, val month: Int? = null, val day: Int? = null)
@Serializable private data class AniSyncMedia(
    val id: Int, val type: String? = null, val title: AniSyncTitle,
    val coverImage: AniSyncCover? = null, val format: String? = null,
    val episodes: Int? = null, val chapters: Int? = null, val genres: List<String> = emptyList()
)
@Serializable private data class AniSyncTitle(
    val english: String? = null, val romaji: String? = null, val native: String? = null
) { val display: String get() = english ?: romaji ?: native ?: "Untitled" }
@Serializable private data class AniSyncCover(val large: String? = null, val extraLarge: String? = null) {
    val url: String get() = extraLarge ?: large.orEmpty()
}
/** Syncs only AniList-provider entries. Kitsu, Tenrai and all other providers are excluded. */
class AniListSyncRepository(private val context: Context) {
    /**
     * Imports the signed-in user's AniList lists into the local Library.
     * This is deliberately one-way: it never uploads local entries or edits AniList.
     */
    suspend fun importMyList(): Int {
        val token = AniListAuthStore.token(context)
            ?: throw IllegalStateException("Connect your AniList account before importing your list.")
        val client = newClient()
        try {
            val viewer = request(client, token, "query { Viewer { id mediaListOptions { scoreFormat } } }")
                .data?.Viewer ?: throw IllegalStateException("AniList account could not be verified.")
            var importedOrUpdated = 0
            listOf("ANIME" to "Anime", "MANGA" to "Manga").forEach { (apiType, localType) ->
                val remoteEntries = fetchEntries(client, token, viewer.id, apiType)
                remoteEntries.forEach { remoteEntry ->
                    val existing = LibraryStore.entries(context, localType).firstOrNull {
                        it.provider.equals("AniList", ignoreCase = true) &&
                            it.providerId == remoteEntry.media.id.toString()
                    }
                    val incoming = remoteEntry.toLibraryEntry(localType, viewer.mediaListOptions?.scoreFormat ?: "POINT_100", existing?.savedAt)
                    if (existing == null || remoteEntry.updatedAt * 1000L > existing.updatedAt) {
                        LibraryStore.save(context, incoming)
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
     * Two-way sync for AniList-owned entries only. A newer local updatedAt is
     * uploaded; a newer remote updatedAt is imported. Equal timestamps are left
     * untouched. Other providers are never sent to AniList.
     */
    suspend fun syncMyList(): AniListSyncResult {
        val token = AniListAuthStore.token(context)
            ?: throw IllegalStateException("Connect your AniList account before syncing.")
        val client = newClient()
        try {
            val viewer = request(client, token, "query { Viewer { id mediaListOptions { scoreFormat } } }")
                .data?.Viewer ?: throw IllegalStateException("AniList account could not be verified.")
            val scoreFormat = viewer.mediaListOptions?.scoreFormat ?: "POINT_100"
            var imported = 0
            var uploaded = 0
            var conflicts = 0
            var failedDeletions = 0

            // Fetch each complete remote list before changing local data. This is
            // important: importing first can erase a newer local edit before it
            // gets compared with AniList.
            listOf("ANIME" to "Anime", "MANGA" to "Manga").forEach { (apiType, localType) ->
                val remoteEntries = fetchEntries(client, token, viewer.id, apiType)
                val remoteByMediaId = remoteEntries.associateBy { it.mediaId }
                val localEntries = LibraryStore.entries(context, localType).filter {
                    it.provider.equals("AniList", ignoreCase = true)
                }
                val localByMediaId = localEntries.associateBy {
                    it.providerId.toIntOrNull()
                        ?: throw IllegalStateException("Invalid AniList media ID for ${it.title}.")
                }

                // Resolve every shared item by the newest timestamp. AniList's
                // updatedAt is seconds; Room stores milliseconds.
                remoteEntries.forEach { remoteEntry ->
                    val localEntry = localByMediaId[remoteEntry.mediaId]
                    if (localEntry == null) {
                        LibraryStore.save(
                            context,
                            remoteEntry.toLibraryEntry(localType, scoreFormat)
                        )
                        imported++
                    } else {
                        val localTime = localEntry.updatedAt
                        val remoteTime = remoteEntry.updatedAt * 1000L
                        when {
                            remoteTime > localTime -> {
                                LibraryStore.save(
                                    context,
                                    remoteEntry.toLibraryEntry(localType, scoreFormat, localEntry.savedAt)
                                )
                                imported++
                                conflicts++
                            }
                            localTime > remoteTime -> {
                                val serverUpdatedAt = saveEntry(client, token, localEntry, scoreFormat)
                                markSyncedIfUnchanged(localType, localEntry, serverUpdatedAt)
                                uploaded++
                            }
                        }
                    }
                }

                // Local AniList entries absent remotely are new local additions.
                localEntries.filter { entry -> entry.providerId.toInt() !in remoteByMediaId.keys }.forEach { entry ->
                    val serverUpdatedAt = saveEntry(client, token, entry, scoreFormat)
                    markSyncedIfUnchanged(localType, entry, serverUpdatedAt)
                    uploaded++
                }

                // Process durable local deletion records only after the complete
                // remote list is fetched, so we can resolve media IDs to AniList
                // list-entry IDs safely. Failed deletes remain queued for retry.
                val database = com.rykocollection.app.data.LibraryDatabase.get(context)
                val deletionDao = database.aniListDeletionDao()
                deletionDao.pending()
                    .filter { it.mediaType == localType && it.provider.equals("AniList", true) }
                    .forEach { deletion ->
                        try {
                            val mediaId = deletion.providerId.toIntOrNull()
                            val remoteEntryId = deletion.anilistEntryId
                                ?: mediaId?.let { remoteByMediaId[it]?.id }
                            if (remoteEntryId != null) {
                                deleteEntry(client, token, remoteEntryId)
                            }
                            // If it is already absent remotely, the desired state
                            // is already reached and the tombstone can be cleared.
                            deletionDao.complete(deletion.id)
                        } catch (error: Throwable) {
                            if (error is kotlinx.coroutines.CancellationException) throw error
                            deletionDao.recordFailure(deletion.id, error.message ?: "AniList deletion failed")
                            failedDeletions++
                        }
                    }
            }
            return AniListSyncResult(imported, uploaded, conflicts, failedDeletions)
        } finally {
            client.close()
        }
    }

    /**
     * A successful upload must adopt AniList's server timestamp. Otherwise the
     * device's millisecond timestamp remains slightly newer than AniList's
     * second-resolution timestamp and the same item is uploaded on every sync.
     * Do not replace a local edit made while the network request was running.
     */
    private fun markSyncedIfUnchanged(localType: String, snapshot: LibraryEntry, serverUpdatedAt: Long) {
        val current = LibraryStore.entries(context, localType).firstOrNull {
            it.provider.equals("AniList", ignoreCase = true) && it.providerId == snapshot.providerId
        } ?: return
        if (current.updatedAt == snapshot.updatedAt) {
            LibraryStore.save(context, current.copy(updatedAt = serverUpdatedAt * 1000L))
        }
    }

    private suspend fun deleteEntry(client: HttpClient, token: String, entryId: Int) {
        val mutation = """
            mutation($id: Int!) {
              DeleteMediaListEntry(id: $id) { deleted }
            }
        """.trimIndent()
        val variables = buildJsonObject { put("id", entryId) }
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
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
        scoreFormat: String
    ): Long {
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
        val mutation = """
            mutation(
              $mediaId: Int!, $status: MediaListStatus!, $score: Float,
              $progress: Int, $progressVolumes: Int, $repeat: Int,
              $priority: Int, $isPrivate: Boolean, $hiddenFromStatusLists: Boolean,
              $notes: String, $customLists: [String: Boolean],
              $advancedScores: [Float], $startedAt: FuzzyDateInput,
              $completedAt: FuzzyDateInput
            ) {
              SaveMediaListEntry(
                mediaId: $mediaId, status: $status, score: $score,
                progress: $progress, progressVolumes: $progressVolumes,
                repeat: $repeat, priority: $priority, private: $isPrivate,
                hiddenFromStatusLists: $hiddenFromStatusLists, notes: $notes,
                customLists: $customLists, advancedScores: $advancedScores,
                startedAt: $startedAt, completedAt: $completedAt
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
            put("isPrivate", entry.isPrivate)
            put("hiddenFromStatusLists", entry.hiddenFromStatusLists)
            put("notes", entry.notes?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
            put("customLists", buildJsonObject { entry.customLists.forEach { put(it, true) } })
            put("advancedScores", kotlinx.serialization.json.JsonArray(entry.advancedScores.map { value ->
                val converted = when (scoreFormat) {
                    "POINT_10", "POINT_10_DECIMAL" -> value / 10.0
                    "POINT_5" -> value / 20.0
                    "POINT_3" -> value / 100.0 * 3.0
                    else -> value
                }
                kotlinx.serialization.json.JsonPrimitive(converted)
            }))
            put("startedAt", entry.startedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.startedAtMonth?.let { put("month", it) }
                    entry.startedAtDay?.let { put("day", it) }
                }
            } ?: kotlinx.serialization.json.JsonNull)
            put("completedAt", entry.completedAtYear?.let { year ->
                buildJsonObject {
                    put("year", year)
                    entry.completedAtMonth?.let { put("month", it) }
                    entry.completedAtDay?.let { put("day", it) }
                }
            } ?: kotlinx.serialization.json.JsonNull)
        }
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        val saved = response.data?.SaveMediaListEntry
            ?: throw IllegalStateException("AniList did not confirm saving ${entry.title}.")
        if (saved.id <= 0 || saved.updatedAt <= 0L) {
            throw IllegalStateException("AniList returned an incomplete save confirmation for ${entry.title}.")
        }
        return saved.updatedAt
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
                lists { entries {
                  id mediaId status score advancedScores progress progressVolumes repeat private hiddenFromStatusLists
                  priority notes customLists updatedAt startedAt { year month day } completedAt { year month day }
                  media { id type title { english romaji native } coverImage { large extraLarge } format episodes chapters genres }
                } }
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
                ?: break
            allEntries += collection.lists.flatMap { it.entries }
            chunk++
        } while (collection.hasNextChunk)
        return allEntries
    }

    private suspend fun request(
        client: HttpClient, token: String, query: String,
        variables: JsonObject = buildJsonObject {}
    ): AniSyncEnvelope {
        val response: AniSyncEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(AniSyncRequest(query, variables))
        }.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        return response
    }

    private fun newClient() = HttpClient(Android) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; isLenient = true }) }
    }

    private fun AniSyncEntry.toLibraryEntry(
        localType: String, scoreFormat: String, savedAtOverride: Long? = null
    ) = LibraryEntry(
        id = media.id, type = localType, title = media.title.display, cover = media.coverImage?.url.orEmpty(),
        format = media.format.orEmpty(), status = statusFromAni(status, localType), progress = progress,
        total = (if (localType == "Manga") media.chapters else media.episodes) ?: 0,
        savedAt = savedAtOverride ?: updatedAt * 1000L, genres = media.genres, provider = "AniList",
        providerId = media.id.toString(), score = scoreTo100(score, scoreFormat), notes = notes,
        repeatCount = repeat, updatedAt = updatedAt * 1000L,
        progressVolumes = progressVolumes,
        advancedScores = advancedScores.mapNotNull { scoreTo100(it, scoreFormat) },
        startedAtYear = startedAt?.year, startedAtMonth = startedAt?.month, startedAtDay = startedAt?.day,
        completedAtYear = completedAt?.year, completedAtMonth = completedAt?.month, completedAtDay = completedAt?.day,
        priority = priority, isPrivate = isPrivate, hiddenFromStatusLists = hiddenFromStatusLists,
        customLists = customLists, anilistEntryId = id, scoreFormat = scoreFormat,
        remoteUpdatedAt = updatedAt, lastSyncedAt = System.currentTimeMillis()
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
