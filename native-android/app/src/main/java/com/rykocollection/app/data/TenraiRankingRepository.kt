package com.rykocollection.app.data

import io.ktor.client.HttpClient
import io.ktor.client.statement.bodyAsText
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.decodeFromString

@Serializable
private data class TenraiRankEnvelope(val data: List<TenraiRankEntry> = emptyList())

@Serializable
private data class TenraiRankEntry(
    val mal_id: Int = 0,
    val title: String = "Untitled",
    val title_english: String? = null,
    val title_japanese: String? = null,
    val images: TenraiRankImages? = null,
    val score: Double? = null,
    val members: Int? = null,
    val popularity: Int? = null,
    val rank: Int? = null,
    val type: String? = null,
    val year: Int? = null,
    val status: String? = null
)

@Serializable
private data class TenraiRankImages(
    val webp: TenraiRankImage? = null,
    val jpg: TenraiRankImage? = null
)

@Serializable
private data class TenraiRankImage(
    val large_image_url: String? = null,
    val image_url: String? = null
)

class TenraiRankingRepository {
    suspend fun rankedMedia(manga: Boolean, sort: String, page: Int = 1): List<AniListRankMedia> {
        val mediaPath = if (manga) "manga" else "anime"
        val client = HttpClient(Android) {
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true; isLenient = true })
            }
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000
                requestTimeoutMillis = 20_000
                socketTimeoutMillis = 20_000
            }
        }
        try {
            val endpoint = when (sort) {
                "POPULARITY" -> "https://api.tenrai.org/v1/top/$mediaPath"
                "TRENDING" -> "https://api.tenrai.org/v1/$mediaPath"
                else -> "https://api.tenrai.org/v1/top/$mediaPath"
            }
            val cacheKey = AppDataCache.key(
                "tenrai-rankings",
                mediaPath,
                sort,
                page.coerceAtLeast(1).toString()
            )
            val payload = AppDataCache.getOrFetch(cacheKey, 15 * 60 * 1000L) {
                client.get(endpoint) {
                    parameter("page", page.coerceAtLeast(1))
                    parameter("limit", 30)
                    when (sort) {
                        "POPULARITY" -> parameter("filter", "bypopularity")
                        "TRENDING" -> {
                            parameter("order_by", "members_gained_7d")
                            parameter("sort", "desc")
                        }
                    }
                }.bodyAsText()
            }
            val response = Json { ignoreUnknownKeys = true; isLenient = true }
                .decodeFromString<TenraiRankEnvelope>(payload)
            return response.data.mapNotNull { item ->
                if (item.mal_id <= 0) return@mapNotNull null
                val cover = item.images?.webp?.large_image_url
                    ?: item.images?.jpg?.large_image_url
                    ?: item.images?.webp?.image_url
                    ?: item.images?.jpg?.image_url
                AniListRankMedia(
                    id = item.mal_id,
                    title = AniListRankTitle(
                        english = item.title_english?.takeIf(String::isNotBlank),
                        romaji = item.title.takeIf(String::isNotBlank),
                        native = item.title_japanese
                    ),
                    coverImage = AniListRankCover(large = cover),
                    averageScore = item.score?.let { (it * 10).toInt() },
                    popularity = item.members ?: item.popularity,
                    format = item.type,
                    seasonYear = item.year,
                    status = item.status
                )
            }
        } finally {
            client.close()
        }
    }
}
