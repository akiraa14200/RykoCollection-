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

private const val ANI_GRAPHQL = "https://graphql.anilist.co"

@Serializable private data class AniSyncRequest(val query: String, val variables: JsonObject = buildJsonObject {})
@Serializable private data class AniSyncEnvelope(val data: AniSyncData? = null, val errors: List<AniSyncError> = emptyList())
@Serializable private data class AniSyncError(val message: String = "AniList request failed")
@Serializable private data class AniSyncData(
    val Viewer: AniSyncViewer? = null,
    val MediaListCollection: AniSyncCollection? = null,
)

@Serializable private data class AniSyncMutationData(val SaveMediaListEntry: AniSyncSavedEntry? = null)
@Serializable private data class AniSyncMutationEnvelope(val data: AniSyncMutationData? = null, val errors: List<AniSyncError> = emptyList())
@Serializable private data class AniSyncSavedEntry(val id: Int = 0, val updatedAt: Long = 0)
data class AniListSyncResult(val imported: Int, val uploaded: Int, val conflicts: Int)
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


    /**
     * Two-way sync for AniList-owned entries only. A newer local updatedAt is
     * uploaded; a newer remote updatedAt is imported. Equal timestamps are left
     * untouched. Other providers are never sent to AniList.
     */
    suspend fun syncMyList(): AniListSyncResult {
        val imported = importMyList()
        val token = AniListAuthStore.token(context)
            ?: throw IllegalStateException("Connect your AniList account before syncing.")
        val client = newClient()
        try {
            val viewer = request(client, token, "query { Viewer { id mediaListOptions { scoreFormat } } }")
                .data?.Viewer ?: throw IllegalStateException("AniList account could not be verified.")
            val scoreFormat = viewer.mediaListOptions?.scoreFormat ?: "POINT_100"
            var uploaded = 0
            var conflicts = 0
            listOf("ANIME" to "Anime", "MANGA" to "Manga").forEach { (apiType, localType) ->
                val remote = fetchEntries(client, token, viewer.id, apiType).associateBy { it.media.id }
                val local = LibraryStore.entries(context, localType).filter {
                    it.provider.equals("AniList", true)
                }
                local.forEach { entry ->
                    val remoteEntry = remote[entry.providerId.toIntOrNull()]
                    val localTime = entry.updatedAt
                    val remoteTime = (remoteEntry?.updatedAt ?: 0L) * 1000L
                    when {
                        remoteEntry == null || localTime > remoteTime -> {
                            saveEntry(client, token, entry, scoreFormat)
                            uploaded++
                        }
                        remoteTime > localTime -> conflicts++
                    }
                }
            }
            return AniListSyncResult(imported, uploaded, conflicts)
        } finally {
            client.close()
        }
    }

    private suspend fun saveEntry(client: HttpClient, token: String, entry: LibraryEntry, scoreFormat: String) {
        val score = entry.score?.let { value ->
            when (scoreFormat) {
                "POINT_10", "POINT_10_DECIMAL" -> value / 10.0
                "POINT_5" -> value / 20.0
                "POINT_3" -> value / 100.0 * 3.0
                else -> value
            }
        } ?: 0.0
        val mutation = """
            mutation(${'mediaId: Int!, \$status: MediaListStatus!, \$score: Float, \$progress: Int, \$repeat: Int, \$notes: String) {
              SaveMediaListEntry(mediaId: \$mediaId, status: \$status, score: \$score, progress: \$progress, repeat: \$repeat, notes: \$notes) {
                id updatedAt
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", entry.providerId.toInt())
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("repeat", entry.repeatCount)
            if (entry.notes == null) put("notes", kotlinx.serialization.json.JsonNull)
            else put("notes", entry.notes)
        }
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        if (response.data?.SaveMediaListEntry == null) {
            throw IllegalStateException("AniList did not confirm saving " + entry.title + ".")
        }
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

}
}mediaId: Int!, ${'status: MediaListStatus!, \$score: Float, \$progress: Int, \$repeat: Int, \$notes: String) {
              SaveMediaListEntry(mediaId: \$mediaId, status: \$status, score: \$score, progress: \$progress, repeat: \$repeat, notes: \$notes) {
                id updatedAt
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", entry.providerId.toInt())
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("repeat", entry.repeatCount)
            if (entry.notes == null) put("notes", kotlinx.serialization.json.JsonNull)
            else put("notes", entry.notes)
        }
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        if (response.data?.SaveMediaListEntry == null) {
            throw IllegalStateException("AniList did not confirm saving " + entry.title + ".")
        }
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

}
}status: MediaListStatus!, ${'score: Float, \$progress: Int, \$repeat: Int, \$notes: String) {
              SaveMediaListEntry(mediaId: \$mediaId, status: \$status, score: \$score, progress: \$progress, repeat: \$repeat, notes: \$notes) {
                id updatedAt
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", entry.providerId.toInt())
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("repeat", entry.repeatCount)
            if (entry.notes == null) put("notes", kotlinx.serialization.json.JsonNull)
            else put("notes", entry.notes)
        }
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        if (response.data?.SaveMediaListEntry == null) {
            throw IllegalStateException("AniList did not confirm saving " + entry.title + ".")
        }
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

}
}score: Float, ${'progress: Int, \$repeat: Int, \$notes: String) {
              SaveMediaListEntry(mediaId: \$mediaId, status: \$status, score: \$score, progress: \$progress, repeat: \$repeat, notes: \$notes) {
                id updatedAt
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", entry.providerId.toInt())
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("repeat", entry.repeatCount)
            if (entry.notes == null) put("notes", kotlinx.serialization.json.JsonNull)
            else put("notes", entry.notes)
        }
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        if (response.data?.SaveMediaListEntry == null) {
            throw IllegalStateException("AniList did not confirm saving " + entry.title + ".")
        }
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

}
}progress: Int, ${'repeat: Int, \$notes: String) {
              SaveMediaListEntry(mediaId: \$mediaId, status: \$status, score: \$score, progress: \$progress, repeat: \$repeat, notes: \$notes) {
                id updatedAt
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", entry.providerId.toInt())
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("repeat", entry.repeatCount)
            if (entry.notes == null) put("notes", kotlinx.serialization.json.JsonNull)
            else put("notes", entry.notes)
        }
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        if (response.data?.SaveMediaListEntry == null) {
            throw IllegalStateException("AniList did not confirm saving " + entry.title + ".")
        }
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

}
}repeat: Int, ${'notes: String) {
              SaveMediaListEntry(mediaId: \$mediaId, status: \$status, score: \$score, progress: \$progress, repeat: \$repeat, notes: \$notes) {
                id updatedAt
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", entry.providerId.toInt())
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("repeat", entry.repeatCount)
            if (entry.notes == null) put("notes", kotlinx.serialization.json.JsonNull)
            else put("notes", entry.notes)
        }
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        if (response.data?.SaveMediaListEntry == null) {
            throw IllegalStateException("AniList did not confirm saving " + entry.title + ".")
        }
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

}
}notes: String) {
              SaveMediaListEntry(mediaId: ${'mediaId, status: \$status, score: \$score, progress: \$progress, repeat: \$repeat, notes: \$notes) {
                id updatedAt
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", entry.providerId.toInt())
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("repeat", entry.repeatCount)
            if (entry.notes == null) put("notes", kotlinx.serialization.json.JsonNull)
            else put("notes", entry.notes)
        }
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        if (response.data?.SaveMediaListEntry == null) {
            throw IllegalStateException("AniList did not confirm saving " + entry.title + ".")
        }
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

}
}mediaId, status: ${'status, score: \$score, progress: \$progress, repeat: \$repeat, notes: \$notes) {
                id updatedAt
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", entry.providerId.toInt())
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("repeat", entry.repeatCount)
            if (entry.notes == null) put("notes", kotlinx.serialization.json.JsonNull)
            else put("notes", entry.notes)
        }
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        if (response.data?.SaveMediaListEntry == null) {
            throw IllegalStateException("AniList did not confirm saving " + entry.title + ".")
        }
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

}
}status, score: ${'score, progress: \$progress, repeat: \$repeat, notes: \$notes) {
                id updatedAt
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", entry.providerId.toInt())
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("repeat", entry.repeatCount)
            if (entry.notes == null) put("notes", kotlinx.serialization.json.JsonNull)
            else put("notes", entry.notes)
        }
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        if (response.data?.SaveMediaListEntry == null) {
            throw IllegalStateException("AniList did not confirm saving " + entry.title + ".")
        }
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

}
}score, progress: ${'progress, repeat: \$repeat, notes: \$notes) {
                id updatedAt
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", entry.providerId.toInt())
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("repeat", entry.repeatCount)
            if (entry.notes == null) put("notes", kotlinx.serialization.json.JsonNull)
            else put("notes", entry.notes)
        }
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        if (response.data?.SaveMediaListEntry == null) {
            throw IllegalStateException("AniList did not confirm saving " + entry.title + ".")
        }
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

}
}progress, repeat: ${'repeat, notes: \$notes) {
                id updatedAt
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", entry.providerId.toInt())
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("repeat", entry.repeatCount)
            if (entry.notes == null) put("notes", kotlinx.serialization.json.JsonNull)
            else put("notes", entry.notes)
        }
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        if (response.data?.SaveMediaListEntry == null) {
            throw IllegalStateException("AniList did not confirm saving " + entry.title + ".")
        }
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

}
}repeat, notes: ${'notes) {
                id updatedAt
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", entry.providerId.toInt())
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("repeat", entry.repeatCount)
            if (entry.notes == null) put("notes", kotlinx.serialization.json.JsonNull)
            else put("notes", entry.notes)
        }
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        if (response.data?.SaveMediaListEntry == null) {
            throw IllegalStateException("AniList did not confirm saving " + entry.title + ".")
        }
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

}
}notes) {
                id updatedAt
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("mediaId", entry.providerId.toInt())
            put("status", statusToAni(entry.status))
            put("score", score)
            put("progress", entry.progress)
            put("repeat", entry.repeatCount)
            if (entry.notes == null) put("notes", kotlinx.serialization.json.JsonNull)
            else put("notes", entry.notes)
        }
        val response: AniSyncMutationEnvelope = client.post(ANI_GRAPHQL) {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(AniSyncRequest(mutation, variables))
        }.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        if (response.data?.SaveMediaListEntry == null) {
            throw IllegalStateException("AniList did not confirm saving " + entry.title + ".")
        }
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

}
