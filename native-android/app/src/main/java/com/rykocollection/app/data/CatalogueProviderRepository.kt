package com.rykocollection.app.data

import android.content.Context
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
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
 * Converts Jikan and Kitsu responses into the app's shared media model.
 * IDs are provider-scoped: callers must always retain the provider with the ID.
 */
class CatalogueProviderRepository(private val provider: CatalogueProvider) {
    private val client = HttpClient(Android) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 20_000
            socketTimeoutMillis = 20_000
        }
    }
    private val parser = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun searchMedia(term: String, manga: Boolean = false): List<AniListMedia> =
        when (provider) {
            CatalogueProvider.ANILIST -> AniListRepository().useRepository { it.searchMedia(term, manga) }
            CatalogueProvider.JIKAN -> jikanList(if (manga) "manga" else "anime", "q" to term.trim(), "limit" to "25")
            CatalogueProvider.KITSU -> kitsuList(
                if (manga) "manga" else "anime",
                "filter[text]" to term.trim(), "page[limit]" to "20", "include" to "genres"
            )
        }

    suspend fun trendingMedia(manga: Boolean = false): List<AniListMedia> =
        when (provider) {
            CatalogueProvider.ANILIST -> AniListRepository().useRepository { it.trendingMedia(manga) }
            CatalogueProvider.JIKAN -> jikanList(
                "top/${if (manga) "manga" else "anime"}", "filter" to "bypopularity", "limit" to "25"
            )
            CatalogueProvider.KITSU -> kitsuList(
                "trending/${if (manga) "manga" else "anime"}", "page[limit]" to "20", "include" to "genres"
            )
        }

    suspend fun popularRecommendations(manga: Boolean = false): List<AniListMedia> =
        when (provider) {
            CatalogueProvider.ANILIST -> AniListRepository().useRepository { it.popularRecommendations(manga) }
            CatalogueProvider.JIKAN -> jikanList(
                "top/${if (manga) "manga" else "anime"}", "limit" to "25"
            )
            CatalogueProvider.KITSU -> kitsuList(
                "trending/${if (manga) "manga" else "anime"}", "page[limit]" to "20", "include" to "genres"
            )
        }

    suspend fun getMedia(id: Int, manga: Boolean = false): AniListDetail? =
        when (provider) {
            CatalogueProvider.ANILIST -> AniListRepository().useRepository { it.getMedia(id) }
            CatalogueProvider.JIKAN -> {
                val root = getJson("https://api.tenrai.org/v1/${if (manga) "manga" else "anime"}/$id/full")
                root.obj("data")?.toJikanDetail()
            }
            CatalogueProvider.KITSU -> {
                val root = getJson(
                    "https://kitsu.io/api/edge/${if (manga) "manga" else "anime"}/$id",
                    arrayOf("include" to "genres")
                )
                root.obj("data")?.toKitsuDetail(root.includedGenres())
            }
        }

    private suspend fun jikanList(path: String, vararg params: Pair<String, String>): List<AniListMedia> {
        val root = getJson("https://api.tenrai.org/v1/$path", params)
        return root.array("data").mapNotNull { it.objOrNull()?.toJikanMedia() }
    }

    private suspend fun kitsuList(path: String, vararg params: Pair<String, String>): List<AniListMedia> {
        val root = getJson("https://kitsu.io/api/edge/$path", params)
        val genres = root.includedGenres()
        return root.array("data").mapNotNull { it.objOrNull()?.toKitsuMedia(genres) }
    }

    private suspend fun getJson(
        endpoint: String,
        params: Array<out Pair<String, String>> = emptyArray()
    ): JsonObject {
        val ttl = when {
            endpoint.contains("/full", true) || Regex("/(anime|manga)/\\d+$").containsMatchIn(endpoint) ->
                12 * 60 * 60 * 1000L
            endpoint.contains("/top/", true) || endpoint.contains("trending", true) ->
                15 * 60 * 1000L
            params.any { it.first.contains("q", true) || it.first.contains("text", true) } ->
                10 * 60 * 1000L
            else -> 10 * 60 * 1000L
        }
        val normalizedParams = params.sortedBy { it.first }.joinToString("&") { "${it.first}=${it.second}" }
        val cacheKey = AppDataCache.key("catalogue-${provider.name}", endpoint, normalizedParams)
        val raw = AppDataCache.getOrFetch(cacheKey, ttl) {
            var lastError: Throwable? = null
            repeat(4) { attempt ->
                if (provider == CatalogueProvider.JIKAN) awaitJikanRequestSlot()
                try {
                    val response = client.get(endpoint) {
                        params.forEach { (key, value) -> parameter(key, value) }
                        header(
                            HttpHeaders.Accept,
                            if (endpoint.contains("kitsu.io", true)) "application/vnd.api+json, application/json"
                            else "application/json"
                        )
                        header(HttpHeaders.UserAgent, "RykoCollection-Android/1.0")
                    }
                    val body = response.bodyAsText()
                    if (!response.status.isSuccess()) {
                        val detail = body.take(220).ifBlank { response.status.description }
                        val failure = IllegalStateException("${provider.label} API HTTP ${response.status.value}: $detail")
                        val retryable = response.status.value == 429 || response.status.value in 500..599
                        if (retryable && attempt < 3) {
                            val retryAfter = response.headers[HttpHeaders.RetryAfter]?.toLongOrNull()
                            delay((retryAfter?.times(1000L) ?: (900L shl attempt)).coerceAtMost(8_000L))
                            lastError = failure
                        } else {
                            throw failure
                        }
                    } else {
                        return@getOrFetch body
                    }
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    lastError = t
                    val retryable = t !is IllegalStateException || t.message?.contains("HTTP 4") != true
                    if (retryable && attempt < 3) {
                        delay(700L * (attempt + 1))
                    } else {
                        throw t
                    }
                }
            }
            throw lastError ?: IllegalStateException("${provider.label} request failed.")
        }
        return parser.parseToJsonElement(raw).jsonObject
    }

    private suspend fun awaitJikanRequestSlot() {
        jikanRequestMutex.withLock {
            val now = System.currentTimeMillis()
            val wait = JIKAN_MIN_INTERVAL_MS - (now - lastJikanRequestAt)
            if (wait > 0) delay(wait)
            lastJikanRequestAt = System.currentTimeMillis()
        }
    }

    private fun JsonObject.toJikanMedia(): AniListMedia {
        val title = str("title_english") ?: str("title") ?: str("title_japanese") ?: "Untitled"
        val images = obj("images")
        val image = images?.obj("webp")?.str("large_image_url")
            ?: images?.obj("jpg")?.str("large_image_url")
            ?: images?.obj("webp")?.str("image_url")
            ?: images?.obj("jpg")?.str("image_url")
        val year = parseDate(obj("aired")?.obj("prop")?.obj("from")?.str("year"))
            ?.year ?: parseDate(obj("aired")?.str("from"))?.year
            ?: parseDate(obj("published")?.str("from"))?.year
        return AniListMedia(
            id = intOrNull("mal_id") ?: 0,
            title = AniListTitle(english = title, romaji = str("title"), native = str("title_japanese")),
            coverImage = AniListCover(large = image),
            averageScore = double("score")?.let { (it * 10).toInt() },
            format = str("type")?.uppercase()?.replace(" ", "_"),
            seasonYear = year,
            description = str("synopsis"),
            episodes = intOrNull("episodes"),
            chapters = intOrNull("chapters"),
            status = normalizeStatus(str("status")),
            genres = array("genres").mapNotNull { it.objOrNull()?.str("name") }
        )
    }

    private fun JsonObject.toJikanDetail(): AniListDetail {
        val media = toJikanMedia()
        val aired = obj("aired")
        val published = obj("published")
        val studios = array("studios").mapNotNull { it.objOrNull()?.str("name")?.let(::AniListStudio) }
        val external = array("external").mapNotNull { item ->
            val link = item.objOrNull() ?: return@mapNotNull null
            val url = link.str("url") ?: return@mapNotNull null
            AniListExternalLink(site = link.str("name") ?: "External source", url = url)
        }
        val durationMinutes = Regex("""(\d+)\s*min""", RegexOption.IGNORE_CASE)
            .find(str("duration").orEmpty())?.groupValues?.getOrNull(1)?.toIntOrNull()
        return AniListDetail(
            id = media.id,
            idMal = media.id,
            title = media.title,
            coverImage = media.coverImage,
            averageScore = media.averageScore,
            popularity = intOrNull("popularity"),
            favourites = intOrNull("favorites"),
            format = media.format,
            seasonYear = media.seasonYear,
            description = media.description,
            episodes = intOrNull("episodes"),
            chapters = intOrNull("chapters"),
            volumes = intOrNull("volumes"),
            duration = durationMinutes,
            status = media.status,
            genres = media.genres,
            source = str("source"),
            studios = studios.takeIf { it.isNotEmpty() }?.let { AniListStudios(it) },
            externalLinks = external,
            synonyms = array("title_synonyms").mapNotNull { it.primitiveString() },
            startDate = parseDate(aired?.str("from") ?: published?.str("from")),
            endDate = parseDate(aired?.str("to") ?: published?.str("to"))
        )
    }

    private fun JsonObject.toKitsuMedia(includedGenres: Map<String, String> = emptyMap()): AniListMedia {
        val attrs = obj("attributes") ?: this
        val titles = attrs.obj("titles")
        val title = attrs.str("canonicalTitle") ?: titles?.str("en") ?: titles?.str("en_jp")
            ?: attrs.str("slug") ?: "Untitled"
        val poster = attrs.obj("posterImage")
        val cover = poster?.str("large") ?: poster?.str("original") ?: poster?.str("medium")
            ?: attrs.obj("coverImage")?.str("large")
        val banner = attrs.obj("coverImage")?.str("large") ?: attrs.obj("coverImage")?.str("original")
        val genres = genresFor(includedGenres)
        val isManga = attrs.intOrNull("chapterCount") != null || attrs.intOrNull("volumeCount") != null
        return AniListMedia(
            id = str("id")?.toIntOrNull() ?: attrs.str("id")?.toIntOrNull() ?: 0,
            title = AniListTitle(
                english = title,
                romaji = titles?.str("en_jp") ?: titles?.str("en_us"),
                native = titles?.str("ja_jp")
            ),
            coverImage = AniListCover(large = cover),
            bannerImage = banner,
            averageScore = attrs.double("averageRating")?.toInt(),
            format = attrs.str("subtype")?.uppercase() ?: if (isManga) "MANGA" else "TV",
            seasonYear = parseDate(attrs.str("startDate"))?.year,
            description = attrs.str("synopsis") ?: attrs.str("description"),
            episodes = attrs.intOrNull("episodeCount"),
            chapters = attrs.intOrNull("chapterCount"),
            status = normalizeKitsuStatus(attrs.str("status")),
            genres = genres
        )
    }

    private fun JsonObject.toKitsuDetail(includedGenres: Map<String, String>): AniListDetail {
        val media = toKitsuMedia(includedGenres)
        val attrs = obj("attributes") ?: this
        val titles = attrs.obj("titles")
        val synonyms = (
            titles?.values?.mapNotNull { it.primitiveString() }.orEmpty() +
                attrs.array("abbreviatedTitles").mapNotNull { it.primitiveString() }
            ).filter(String::isNotBlank).distinct()
        return AniListDetail(
            id = media.id,
            title = media.title,
            coverImage = media.coverImage,
            bannerImage = media.bannerImage,
            averageScore = media.averageScore,
            popularity = attrs.intOrNull("popularityRank"),
            format = media.format,
            seasonYear = media.seasonYear,
            description = media.description,
            episodes = media.episodes,
            chapters = media.chapters,
            volumes = attrs.intOrNull("volumeCount"),
            duration = attrs.intOrNull("episodeLength"),
            status = media.status,
            genres = media.genres,
            synonyms = synonyms,
            startDate = parseDate(attrs.str("startDate")),
            endDate = parseDate(attrs.str("endDate"))
        )
    }

    private fun JsonObject.genresFor(includedGenres: Map<String, String>): List<String> {
        val ids = obj("relationships")?.obj("genres")?.array("data")
            ?.mapNotNull { it.objOrNull()?.str("id") }.orEmpty()
        return ids.mapNotNull(includedGenres::get).distinct()
    }

    private fun JsonObject.includedGenres(): Map<String, String> =
        array("included").mapNotNull { item ->
            val resource = item.objOrNull() ?: return@mapNotNull null
            if (resource.str("type") != "genres") return@mapNotNull null
            val id = resource.str("id") ?: return@mapNotNull null
            val name = resource.obj("attributes")?.str("name") ?: return@mapNotNull null
            id to name
        }.toMap()

    private fun parseDate(value: String?): AniListFuzzyDate? {
        val clean = value?.take(10)?.takeIf { it.isNotBlank() } ?: return null
        val parts = clean.split("-")
        val year = parts.getOrNull(0)?.toIntOrNull() ?: return null
        return AniListFuzzyDate(
            year = year,
            month = parts.getOrNull(1)?.toIntOrNull(),
            day = parts.getOrNull(2)?.toIntOrNull()
        )
    }

    private fun normalizeStatus(value: String?): String? = when (value?.lowercase()) {
        "currently airing", "publishing" -> "RELEASING"
        "finished airing", "finished" -> "FINISHED"
        "not yet aired", "not yet published", "upcoming" -> "NOT_YET_RELEASED"
        "on hiatus" -> "HIATUS"
        else -> value?.uppercase()?.replace(" ", "_")
    }

    private fun normalizeKitsuStatus(value: String?): String? = when (value?.lowercase()) {
        "current", "ongoing" -> "RELEASING"
        "finished", "completed" -> "FINISHED"
        "upcoming", "tba" -> "NOT_YET_RELEASED"
        "unreleased" -> "NOT_YET_RELEASED"
        else -> value?.uppercase()?.replace(" ", "_")
    }

    private fun JsonObject.str(key: String): String? =
        this[key]?.takeUnless { it is JsonNull }?.primitiveString()

    private fun JsonObject.intOrNull(key: String): Int? =
        str(key)?.toDoubleOrNull()?.toInt()

    private fun JsonObject.double(key: String): Double? =
        str(key)?.toDoubleOrNull()

    private fun JsonObject.obj(key: String): JsonObject? =
        this[key]?.objOrNull()

    private fun JsonObject.array(key: String): List<JsonElement> =
        (this[key] as? JsonArray)?.toList().orEmpty()

    private fun JsonElement.objOrNull(): JsonObject? =
        runCatching { jsonObject }.getOrNull()

    private fun JsonElement.primitiveString(): String? =
        runCatching { jsonPrimitive.content }.getOrNull()

    fun close() = client.close()

    private companion object {
        val jikanRequestMutex = Mutex()
        var lastJikanRequestAt: Long = 0L
        const val JIKAN_MIN_INTERVAL_MS = 1_100L
    }
}

private suspend fun <T> AniListRepository.useRepository(block: suspend (AniListRepository) -> T): T =
    try { block(this) } finally { close() }
