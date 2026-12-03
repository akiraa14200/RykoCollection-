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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

private const val ANI_GRAPHQL = "https://graphql.anilist.co"

@Serializable private data class AniSyncRequest(val query: String, val variables: JsonObject = buildJsonObject {})
@Serializable private data class AniSyncEnvelope(val data: AniSyncData? = null, val errors: List<AniSyncError> = emptyList())
@Serializable private data class AniSyncError(val message: String = "AniList request failed")
@Serializable private data class AniSyncData(
    val Viewer: AniSyncViewer? = null,
    val MediaListCollection: AniSyncCollection? = null,
    val SaveMediaListEntry: AniSyncSavedEntry? = null
)
@Serializable private data class AniSyncViewer(val id: Int, val mediaListOptions: AniSyncListOptions? = null)
@Serializable private data class AniSyncListOptions(val scoreFormat: String? = null)
@Serializable private data class AniSyncCollection(val lists: List<AniSyncList> = emptyList())
@Serializable private data class AniSyncList(val entries: List<AniSyncEntry> = emptyList())
@Serializable private data class AniSyncEntry(
    val id: Int, val mediaId: Int, val status: String? = null, val score: Double? = null,
    val progress: Int = 0, val repeat: Int = 0, val notes: String? = null,
    val updatedAt: Long = 0, val media: AniSyncMedia
)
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
@Serializable private data class AniSyncSavedEntry(
    val id: Int, val mediaId: Int, val status: String? = null, val score: Double? = null,
    val progress: Int = 0, val repeat: Int = 0, val notes: String? = null
)

data class AniListSyncResult(val imported: Int, val uploaded: Int, val updated: Int) {
    val summary: String get() = "AniList sync complete · $imported imported · $uploaded uploaded · $updated refreshed"
}

/** Syncs only AniList-provider entries. Kitsu, Tenrai and all other providers are excluded. */
class AniListSyncRepository(private val context: Context) {
    suspend fun sync(): AniListSyncResult {
        val token = AniListAuthStore.token(context)
            ?: throw IllegalStateException("Connect your AniList account before syncing.")
        val client = newClient()
        try {
            val viewer = request(client, token, "query { Viewer { id mediaListOptions { scoreFormat } } }")
                .data?.Viewer ?: throw IllegalStateException("AniList did not return your account.")
            val scoreFormat = viewer.mediaListOptions?.scoreFormat ?: "POINT_100"
            var imported = 0
            var uploaded = 0
            var updated = 0

            listOf("ANIME" to "Anime", "MANGA" to "Manga").forEach { (apiType, localType) ->
                val remoteById = fetchEntries(client, token, viewer.id, apiType).associateBy { it.media.id }
                val local = LibraryStore.entries(context, localType)
                    .filter { it.provider.equals("AniList", ignoreCase = true) }

                local.forEach { entry ->
                    val mediaId = entry.providerId.toIntOrNull() ?: return@forEach
                    val remoteEntry = remoteById[mediaId]
                    if (remoteEntry == null || entry.updatedAt / 1000L > remoteEntry.updatedAt + 1L) {
                        saveRemote(client, token, entry, scoreFormat)
                        uploaded++
                    }
                }

                val remote = fetchEntries(client, token, viewer.id, apiType)
                remote.forEach { remoteEntry ->
                    val media = remoteEntry.media
                    val existing = LibraryStore.entries(context, localType).firstOrNull {
                        it.provider.equals("AniList", ignoreCase = true) && it.providerId == media.id.toString()
                    }
                    val remoteUpdatedAt = remoteEntry.updatedAt * 1000L
                    if (existing == null) {
                        LibraryStore.save(context, remoteEntry.toLibraryEntry(localType, scoreFormat))
                        imported++
                    } else if (remoteUpdatedAt >= existing.updatedAt - 1000L) {
                        val newEntry = remoteEntry.toLibraryEntry(localType, scoreFormat, existing.savedAt)
                        LibraryStore.save(context, newEntry)
                        if (existing.status != newEntry.status || existing.progress != newEntry.progress ||
                            existing.score != newEntry.score || existing.notes != newEntry.notes) updated++
                    }
                }
            }
            return AniListSyncResult(imported, uploaded, updated)
        } finally { client.close() }
    }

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
                    if (existing == null || remoteEntry.updatedAt * 1000L >= existing.updatedAt) {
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

    /** Pushes one changed entry immediately; non-AniList providers are ignored. */
    suspend fun pushEntry(entry: LibraryEntry): Boolean {
        if (!entry.provider.equals("AniList", ignoreCase = true)) return false
        val mediaId = entry.providerId.toIntOrNull() ?: return false
        val token = AniListAuthStore.token(context) ?: return false
        val client = newClient()
        try {
            val viewer = request(client, token, "query { Viewer { id mediaListOptions { scoreFormat } } }")
                .data?.Viewer ?: throw IllegalStateException("AniList account could not be verified.")
            saveRemote(client, token, entry.copy(id = mediaId), viewer.mediaListOptions?.scoreFormat ?: "POINT_100")
            return true
        } finally { client.close() }
    }

    private suspend fun fetchEntries(client: HttpClient, token: String, userId: Int, apiType: String): List<AniSyncEntry> {
        val query = """
            query(${'$'}userId: Int!, ${'$'}type: MediaType!) {
              MediaListCollection(userId: ${'$'}userId, type: ${'$'}type) {
                lists { entries {
                  id mediaId status score progress repeat notes updatedAt
                  media { id type title { english romaji native } coverImage { large extraLarge } format episodes chapters genres }
                } }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject { put("userId", userId); put("type", apiType) }
        return request(client, token, query, variables).data?.MediaListCollection?.lists.orEmpty()
            .flatMap { it.entries }
    }

    private suspend fun saveRemote(client: HttpClient, token: String, entry: LibraryEntry, scoreFormat: String) {
        val mediaId = entry.providerId.toIntOrNull() ?: entry.id
        val query = """
            mutation(
              ${'$'}mediaId: Int!, ${'$'}status: MediaListStatus!, ${'$'}score: Float,
              ${'$'}progress: Int, ${'$'}repeat: Int, ${'$'}notes: String
            ) {
              SaveMediaListEntry(mediaId: ${'$'}mediaId, status: ${'$'}status, score: ${'$'}score,
                progress: ${'$'}progress, repeat: ${'$'}repeat, notes: ${'$'}notes) {
                id mediaId status score progress repeat notes
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", mediaId)
            put("status", statusToAni(entry.status))
            put("score", entry.score?.let { scoreFrom100(it, scoreFormat) } ?: 0.0)
            put("progress", entry.progress.coerceAtLeast(0))
            put("repeat", entry.repeatCount.coerceAtLeast(0))
            entry.notes?.let { put("notes", it) }
        }
        request(client, token, query, variables).data?.SaveMediaListEntry
            ?: throw IllegalStateException("AniList did not confirm the library update.")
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
        repeatCount = repeat, updatedAt = updatedAt * 1000L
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

    private fun scoreFrom100(score: Double, format: String): Double {
        val raw = when (format) {
            "POINT_10", "POINT_10_DECIMAL" -> score / 10.0
            "POINT_5" -> score / 20.0
            "POINT_3" -> score / 100.0 * 3.0
            else -> score
        }
        return if (format == "POINT_10" || format == "POINT_5" || format == "POINT_3") raw.roundToInt().toDouble() else raw
    }
}
