package com.rykocollection.app.data

import android.content.Context
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

enum class CatalogueProvider(val label: String) {
    ANILIST("AniList"), JIKAN("Jikan"), KITSU("Kitsu");

    companion object {
        fun from(value: String?): CatalogueProvider =
            entries.firstOrNull { it.name.equals(value, true) || it.label.equals(value, true) } ?: ANILIST
    }
}

object CatalogueProviderStore {
    private const val PREFS = "ryko_catalogue_settings"
    private const val KEY_PROVIDER = "active_provider"

    fun get(context: Context): CatalogueProvider = CatalogueProvider.from(
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PROVIDER, "ANILIST")
    )

    fun set(context: Context, provider: CatalogueProvider) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_PROVIDER, provider.name).apply()
    }
}

/**
 * Common media model adapter for providers supported by the native catalogue.
 * Provider IDs are never translated between services; callers must retain the
 * provider alongside the ID when navigating or saving an item.
 */
class CatalogueProviderRepository(private val provider: CatalogueProvider) {
    private val client = HttpClient(Android) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
    }
    private val parser = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun searchMedia(term: String, manga: Boolean = false): List<AniListMedia> =
        when (provider) {
            CatalogueProvider.ANILIST -> AniListRepository().useRepository { it.searchMedia(term, manga) }
            CatalogueProvider.JIKAN -> jikanList(if (manga) "manga" else "anime", "q" to term, "limit" to "25")
            CatalogueProvider.KITSU -> kitsuList(if (manga) "manga" else "anime", "filter[text]" to term, "page[limit]" to "20")
        }

    suspend fun trendingMedia(manga: Boolean = false): List<AniListMedia> =
        when (provider) {
            CatalogueProvider.ANILIST -> AniListRepository().useRepository { it.trendingMedia(manga) }
            CatalogueProvider.JIKAN -> jikanList(if (manga) "manga" else "anime", "order_by" to "popularity", "sort" to "asc", "limit" to "25")
            CatalogueProvider.KITSU -> kitsuList("trending/${if (manga) "manga" else "anime"}", "page[limit]" to "25")
        }

    suspend fun popularRecommendations(manga: Boolean = false): List<AniListMedia> =
        when (provider) {
            CatalogueProvider.ANILIST -> AniListRepository().useRepository { it.popularRecommendations(manga) }
            CatalogueProvider.JIKAN -> jikanList("top/${if (manga) "manga" else "anime"}", "limit" to "25")
            CatalogueProvider.KITSU -> kitsuList("trending/${if (manga) "manga" else "anime"}", "page[limit]" to "25")
        }

    suspend fun getMedia(id: Int, manga: Boolean = false): AniListDetail? =
        when (provider) {
            CatalogueProvider.ANILIST -> AniListRepository().useRepository { it.getMedia(id) }
            CatalogueProvider.JIKAN -> {
                val root = getJson("https://api.jikan.moe/v4/${if (manga) "manga" else "anime"}/$id/full")
                root.obj("data")?.toJikanDetail()
            }
            CatalogueProvider.KITSU -> {
                val root = getJson("https://kitsu.io/api/edge/${if (manga) "manga" else "anime"}/$id")
                root.obj("data")?.toKitsuDetail()
            }
        }

    private suspend fun jikanList(path: String, vararg params: Pair<String, String>): List<AniListMedia> {
        val root = getJson("https://api.jikan.moe/v4/$path", params)
        return root.array("data").mapNotNull { it.objOrNull()?.toJikanMedia() }
    }

    private suspend fun kitsuList(path: String, vararg params: Pair<String, String>): List<AniListMedia> {
        val root = getJson("https://kitsu.io/api/edge/$path", params)
        return root.array("data").mapNotNull { it.objOrNull()?.toKitsuMedia() }
    }

    private suspend fun getJson(endpoint: String, params: Array<out Pair<String, String>> = emptyArray()): JsonObject {
        val response = client.get(endpoint) {
            params.forEach { (key, value) -> parameter(key, value) }
        }
        return parser.parseToJsonElement(response.body<String>()).jsonObject
    }

    private fun JsonObject.toJikanMedia(): AniListMedia {
        val title = str("title_english") ?: str("title") ?: str("title_japanese") ?: "Untitled"
        val image = obj("images")?.obj("webp")?.str("large_image_url")
            ?: obj("images")?.obj("jpg")?.str("large_image_url")
        val airedYear = obj("aired")?.obj("from")?.str("year")?.toIntOrNull()
        return AniListMedia(
            id = int("mal_id"), title = AniListTitle(english = title, romaji = str("title"), native = str("title_japanese")),
            coverImage = AniListCover(large = image), averageScore = (double("score")?.times(10))?.toInt(),
            format = str("type")?.uppercase()?.replace(" ", "_"), seasonYear = airedYear,
            description = str("synopsis"), episodes = intOrNull("episodes"), chapters = intOrNull("chapters"),
            status = normalizeStatus(str("status")), genres = array("genres").mapNotNull { it.objOrNull()?.str("name") }
        )
    }

    private fun JsonObject.toJikanDetail(): AniListDetail {
        val media = toJikanMedia()
        val aired = obj("aired")
        val published = obj("published")
        return AniListDetail(
            id = media.id, idMal = media.id, title = media.title, coverImage = media.coverImage,
            averageScore = media.averageScore, popularity = intOrNull("popularity"), favourites = intOrNull("favorites"),
            format = media.format, seasonYear = media.seasonYear, description = media.description,
            episodes = intOrNull("episodes"), chapters = intOrNull("chapters"), volumes = intOrNull("volumes"),
            duration = null, status = media.status, genres = media.genres, source = str("source"),
            synonyms = array("title_synonyms").mapNotNull { it.primitiveString() },
            startDate = date(aired?.obj("from") ?: published?.obj("from")),
            endDate = date(aired?.obj("to") ?: published?.obj("to"))
        )
    }

    private fun JsonObject.toKitsuMedia(): AniListMedia {
        val attrs = obj("attributes") ?: this
        val titles = attrs.obj("titles")
        val title = attrs.str("canonicalTitle") ?: titles?.str("en") ?: titles?.str("en_jp")
            ?: attrs.str("slug") ?: "Untitled"
        val cover = attrs.obj("posterImage")?.str("large")
            ?: attrs.obj("posterImage")?.str("medium")
            ?: attrs.obj("coverImage")?.str("large")
        val manga = attrs.intOrNull("chapterCount") != null || attrs.intOrNull("volumeCount") != null
        return AniListMedia(
            id = (str("id") ?: attrs.str("id"))?.toIntOrNull() ?: 0,
            title = AniListTitle(english = title, romaji = titles?.str("en_jp"), native = titles?.str("ja_jp")),
            coverImage = AniListCover(large = cover),
            averageScore = attrs.double("averageRating")?.toInt(),
            format = attrs.str("subtype")?.uppercase() ?: if (manga) "MANGA" else "TV",
            seasonYear = attrs.str("startDate")?.take(4)?.toIntOrNull(),
            description = attrs.str("synopsis") ?: attrs.str("description"),
            episodes = attrs.intOrNull("episodeCount"), chapters = attrs.intOrNull("chapterCount"),
            status = normalizeKitsuStatus(attrs.str("status")),
            genres = emptyList()
        )
    }

    private fun JsonObject.toKitsuDetail(): AniListDetail {
        val media = toKitsuMedia()
        val attrs = obj("attributes") ?: this
        return AniListDetail(
            id = media.id, title = media.title, coverImage = media.coverImage,
            averageScore = media.averageScore, format = media.format, seasonYear = media.seasonYear,
            description = media.description, episodes = media.episodes, chapters = media.chapters,
            volumes = attrs.intOrNull("volumeCount"), status = media.status,
            startDate = parseDate(attrs.str("startDate")), endDate = parseDate(attrs.str("endDate")),
            synonyms = attrs.array("abbreviatedTitles").mapNotNull { it.primitiveString() }
        )
    }

    private fun date(value: JsonObject?): AniListFuzzyDate? = value?.str("string")?.let(::parseDate)
    private fun parseDate(value: String?): AniListFuzzyDate? {
        val parts = value?.split("-") ?: return null
        return AniListFuzzyDate(parts.getOrNull(0)?.toIntOrNull(), parts.getOrNull(1)?.toIntOrNull(), parts.getOrNull(2)?.toIntOrNull())
    }

    private fun normalizeStatus(value: String?): String? = when (value?.lowercase()) {
        "currently airing", "publishing" -> "RELEASING"
        "finished airing", "finished" -> "FINISHED"
        "not yet aired", "not yet published", "upcoming" -> "NOT_YET_RELEASED"
        "on hiatus" -> "HIATUS"
        else -> value?.uppercase()?.replace(" ", "_")
    }

    private fun normalizeKitsuStatus(value: String?): String? = when (value?.lowercase()) {
        "current" -> "RELEASING"
        "finished" -> "FINISHED"
        "upcoming" -> "NOT_YET_RELEASED"
        "tba" -> "NOT_YET_RELEASED"
        else -> value?.uppercase()
    }

    private fun JsonObject.str(key: String): String? =
        this[key]?.takeUnless { it is kotlinx.serialization.json.JsonNull }?.primitiveString()
    private fun JsonObject.int(key: String): Int = intOrNull(key) ?: 0
    private fun JsonObject.intOrNull(key: String): Int? = str(key)?.toDoubleOrNull()?.toInt()
    private fun JsonObject.double(key: String): Double? = str(key)?.toDoubleOrNull()
    private fun JsonObject.obj(key: String): JsonObject? = this[key]?.objOrNull()
    private fun JsonObject.array(key: String): List<JsonElement> = (this[key] as? JsonArray)?.toList().orEmpty()
    private fun JsonElement.objOrNull(): JsonObject? = runCatching { jsonObject }.getOrNull()
    private fun JsonElement.primitiveString(): String? = runCatching { jsonPrimitive.content }.getOrNull()

    fun close() = client.close()
}

private suspend fun <T> AniListRepository.useRepository(block: suspend (AniListRepository) -> T): T {
    return try { block(this) } finally { close() }
}
