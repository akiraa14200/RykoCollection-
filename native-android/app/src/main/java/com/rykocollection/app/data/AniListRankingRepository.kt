package com.rykocollection.app.data

import com.rykocollection.app.ui.AniListRequestGate

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class AniListRankEnvelope(val data: AniListRankData? = null, val errors: List<AniListRankError> = emptyList())
@Serializable
data class AniListRankError(val message: String = "AniList ranking request failed")
@Serializable
data class AniListRankData(val Page: AniListRankPage? = null)
@Serializable
data class AniListRankPage(val media: List<AniListRankMedia> = emptyList())
@Serializable
data class AniListRankMedia(
    val id: Int,
    val title: AniListRankTitle,
    val coverImage: AniListRankCover? = null,
    val averageScore: Int? = null,
    val popularity: Int? = null,
    val format: String? = null,
    val seasonYear: Int? = null,
    val status: String? = null
)
@Serializable
data class AniListRankTitle(val english: String? = null, val romaji: String? = null, val native: String? = null) {
    val display: String get() = english ?: romaji ?: native ?: "Untitled"
}
@Serializable
data class AniListRankCover(val large: String? = null, val extraLarge: String? = null) {
    val url: String get() = extraLarge ?: large.orEmpty()
}

class AniListRankingRepository {
    suspend fun rankedMedia(manga: Boolean, sort: String, page: Int = 1): List<AniListRankMedia> {
        val mediaType = if (manga) "MANGA" else "ANIME"
        val sortClause = when (sort) {
            "POPULARITY" -> "sort: [POPULARITY_DESC]"
            "TRENDING" -> "sort: [TRENDING_DESC]"
            else -> "sort: [SCORE_DESC, POPULARITY_DESC], popularity_greater: 1000, averageScore_greater: 0"
        }
        val query = """
            query {
              Page(page: ${page.coerceAtLeast(1)}, perPage: 30) {
                media(type: $mediaType, $sortClause, isAdult: false) {
                  id title { english romaji native }
                  coverImage { large extraLarge }
                  averageScore popularity format seasonYear status
                }
              }
            }
        """.trimIndent()
        val client = HttpClient(Android) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; isLenient = true }) }
        }
        try {
            AniListRequestGate.awaitTurn()
            val httpResponse = client.post("https://graphql.anilist.co") {
                contentType(ContentType.Application.Json)
                setBody(mapOf("query" to query))
            }
            AniListRequestGate.check(httpResponse)
            val response: AniListRankEnvelope = httpResponse.body()
            response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
            return response.data?.Page?.media.orEmpty()
                .filter { it.averageScore != null || sort != "TOP_RATED" }
        } finally {
            client.close()
        }
    }
}
