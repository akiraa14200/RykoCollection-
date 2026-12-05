package com.rykocollection.app.data

import android.content.Context
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.doubleOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Stable cache identity for chapter pages. AniList IDs disambiguate series
 * with identical or near-identical titles; page and language isolate variants.
 */
internal fun mangaChapterCacheKey(mediaId: Int, page: Int, language: String = "en"): String {
    require(mediaId > 0) { "Media ID must be positive." }
    require(page >= 0) { "Chapter page must be zero or greater." }
    return "mangaChapters:anilist:$mediaId:${language.lowercase()}:$page"
}

data class EpisodeChapterItem(
    val number: String,
    val title: String,
    val language: String,
    val date: String = ""
)

data class EpisodeChapterPage(
    val items: List<EpisodeChapterItem>,
    val total: Int,
    val hasMore: Boolean,
    val source: String = "Unknown"
)

/**
 * Metadata adapters with resilient networking and title matching.
 *
 * Anime episode loading remains on its existing provider path.
 * Manga chapter lists prefer MangaUpdates release records and fall back to
 * MangaDex chapter metadata. Jikan and Kitsu are metadata/count fallbacks only:
 * neither exposes a dependable per-series chapter-list endpoint.
 */
class EpisodeChapterRepository(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("ryko_episode_metadata", Context.MODE_PRIVATE)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val memoryCache = ConcurrentHashMap<String, Pair<Long, EpisodeChapterPage>>()
        private val client by lazy {
            HttpClient(Android) {
                expectSuccess = true
                install(ContentNegotiation) { json(json) }
                install(HttpTimeout) {
                    connectTimeoutMillis = 8_000
                    requestTimeoutMillis = 14_000
                    socketTimeoutMillis = 12_000
                }
            }
        }
        private const val CACHE_TTL = 6 * 60 * 60 * 1000L
        private const val USER_AGENT = "RykoCollection-Android/1.0"
    }

    fun cachedPage(key: String): EpisodeChapterPage? {
        memoryCache[key]?.let { cached ->
            if (System.currentTimeMillis() - cached.first < CACHE_TTL) return cached.second
        }
        val raw = prefs.getString(key, null) ?: return null
        return runCatching {
            val root = JSONObject(raw)
            val array = root.optJSONArray("items") ?: JSONArray()
            val items = (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                EpisodeChapterItem(
                    number = item.optString("number"),
                    title = item.optString("title"),
                    language = item.optString("language"),
                    date = item.optString("date")
                )
            }
            val page = EpisodeChapterPage(
                items,
                root.optInt("total", items.size),
                root.optBoolean("hasMore"),
                root.optString("source", "Unknown")
            )
            val savedAt = root.optLong("savedAt", 0L)
            memoryCache[key] = savedAt to page
            page
        }.getOrNull()
    }

    private suspend fun save(key: String, page: EpisodeChapterPage) {
        val now = System.currentTimeMillis()
        memoryCache[key] = now to page
        withContext(Dispatchers.IO) {
            val array = JSONArray()
            page.items.forEach { item ->
                array.put(JSONObject().put("number", item.number).put("title", item.title)
                    .put("language", item.language).put("date", item.date))
            }
            prefs.edit().putString(key, JSONObject().put("savedAt", now).put("total", page.total)
                .put("hasMore", page.hasMore).put("source", page.source).put("items", array).toString()).apply()
        }
    }

    private fun isFresh(key: String): Boolean {
        val cached = memoryCache[key]
        if (cached != null) return System.currentTimeMillis() - cached.first < CACHE_TTL
        val raw = prefs.getString(key, null) ?: return false
        return runCatching {
            System.currentTimeMillis() - JSONObject(raw).optLong("savedAt", 0L) < CACHE_TTL
        }.getOrDefault(false)
    }

    private suspend fun <T> retryRequest(block: suspend () -> T): T {
        var last: Throwable? = null
        for (attempt in 0..1) {
            try {
                return block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Exception) {
                last = t
                if (attempt < 1) delay(500L)
            }
        }
        throw last ?: IllegalStateException("Request failed")
    }

    private fun requestHeaders(builder: io.ktor.client.request.HttpRequestBuilder) {
        builder.header("User-Agent", USER_AGENT)
        builder.header("Accept", "application/json")
    }

    suspend fun animeEpisodes(anilistId: Int, forceRefresh: Boolean = false): EpisodeChapterPage {
        val key = "animeEpisodes:$anilistId"
        cachedPage(key)?.let { if (!forceRefresh && isFresh(key)) return it }
        val root = retryRequest {
            client.get("https://api.ani.zip/v1/episodes") {
                requestHeaders(this)
                parameter("anilist_id", anilistId)
            }.body<JsonObject>()
        }
        val episodes = root["episodes"] as? JsonObject ?: JsonObject(emptyMap())
        val items = episodes.entries.mapNotNull { (keyNumber, raw) ->
            val obj = raw as? JsonObject ?: return@mapNotNull null
            val number = obj.string("episode") ?: keyNumber
            val titleObject = obj["title"] as? JsonObject
            val title = titleObject?.string("english")
                ?: titleObject?.string("en")
                ?: titleObject?.string("romaji")
                ?: titleObject?.string("native")
                ?: obj.string("title")
                ?: "Episode $number"
            EpisodeChapterItem(
                number = number,
                title = title,
                language = "Episode metadata",
                date = obj.string("airDate") ?: obj.string("airdate") ?: obj.string("airDateUtc").orEmpty()
            )
        }.sortedWith(compareBy<EpisodeChapterItem> { it.number.toDoubleOrNull() ?: Double.MAX_VALUE }.thenBy { it.number })
        val total = root.int("episodeCount")?.takeIf { it > 0 } ?: episodes.size
        return EpisodeChapterPage(items, total, false, "ani.zip").also { save(key, it) }
    }

    suspend fun mangaChapters(
        media: AniListDetail,
        page: Int = 0,
        forceRefresh: Boolean = false
    ): EpisodeChapterPage {
        require(page >= 0) { "Chapter page must be zero or greater." }
        val titles = titleCandidates(media)
        // A title is display/search data, not a stable identity. Different series
        // can share a normalized title, so key the cache by provider identity.
        val key = mangaChapterCacheKey(media.id, page)
        cachedPage(key)?.let { if (!forceRefresh && isFresh(key)) return it }

        var primaryError: Throwable? = null
        for (candidate in titles.take(3)) {
            try {
                val result = retryRequest { mangaUpdatesSearch(candidate, page, titles) }
                if (result.items.isNotEmpty()) {
                    val count = media.chapters?.takeIf { it > 0 }
                        ?: (if (page == 0) fallbackChapterCount(media, titles).first else null)
                        ?: result.items.size
                    return result.copy(total = count, source = "MangaUpdates").also { save(key, it) }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                primaryError = t
                break
            }
        }

        // Secondary chapter-list provider. Search every known AniList title,
        // but only accept a close title match to avoid mixing different series.
        for (candidate in titles.take(3)) {
            try {
                val result = retryRequest { mangaDexChapters(candidate, page, titles) }
                if (result.items.isNotEmpty()) {
                    return result.also { save(key, it) }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                if (primaryError == null) primaryError = t
                break
            }
        }

        // These are useful for validating the series and filling a missing
        // total count, but they do not contain individual chapter rows.
        val metadata = retryRequest { fallbackChapterCount(media, titles) }
        val result = EpisodeChapterPage(
            items = emptyList(),
            total = media.chapters?.takeIf { it > 0 } ?: metadata.first ?: 0,
            hasMore = false,
            source = metadata.second ?: if (primaryError != null) "Sources temporarily unavailable" else "No chapter list found"
        )
        save(key, result)
        return result
    }

    private suspend fun mangaUpdatesSearch(
        query: String,
        page: Int,
        allTitles: List<String>
    ): EpisodeChapterPage {
        val payload = buildJsonObject {
            put("search", query)
            put("search_type", "series")
            put("page", page)
            put("perpage", 100)
            put("orderby", "chap")
            put("asc", "desc")
        }
        val root = client.post("https://api.mangaupdates.com/v1/releases/search") {
            requestHeaders(this)
            contentType(ContentType.Application.Json)
            setBody(payload)
        }.body<JsonObject>()
        val results = root["results"] as? JsonArray ?: JsonArray(emptyList())
        val matching = results.mapNotNull { element ->
            val outer = element as? JsonObject ?: return@mapNotNull null
            val record = (outer["record"] as? JsonObject) ?: outer
            val seriesTitle = record.string("series_title") ?: record.string("manga_title")
                ?: record.string("series") ?: record.string("title")
            val score = seriesTitle?.let { bestTitleScore(it, allTitles) } ?: 0.65
            if (score < 0.48) return@mapNotNull null
            val chapter = record.string("chapter") ?: return@mapNotNull null
            val releaseName = record.string("release_title")
                ?: record.string("chapter_title")
                ?: "Chapter $chapter"
            EpisodeChapterItem(
                number = chapter,
                title = releaseName,
                language = record.string("language") ?: record.string("lang_name") ?: "Release",
                date = record.string("release_date") ?: record.string("date").orEmpty()
            )
        }.distinctBy { it.number to it.title }
        val totalReleases = root.int("total_hits") ?: matching.size
        val perPage = root.int("per_page") ?: 100
        val hasMore = (page + 1) * perPage < totalReleases
        // total_hits counts release records, not the series' chapter count.
        return EpisodeChapterPage(matching, 0, hasMore, "MangaUpdates")
    }

    private suspend fun mangaDexChapters(
        query: String,
        page: Int,
        allTitles: List<String>
    ): EpisodeChapterPage {
        val search = client.get("https://api.mangadex.org/manga") {
            requestHeaders(this)
            parameter("title", query)
            parameter("limit", 10)
            parameter("order[relevance]", "desc")
        }.body<JsonObject>()
        val candidates = search["data"] as? JsonArray ?: JsonArray(emptyList())
        val best = candidates.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val attributes = item["attributes"] as? JsonObject ?: return@mapNotNull null
            val names = mutableListOf<String>()
            (attributes["title"] as? JsonObject)?.values?.forEach { value ->
                (value as? JsonPrimitive)?.contentOrNull?.let(names::add)
            }
            (attributes["altTitles"] as? JsonArray)?.forEach { alt ->
                (alt as? JsonObject)?.values?.forEach { value ->
                    (value as? JsonPrimitive)?.contentOrNull?.let(names::add)
                }
            }
            val score = names.maxOfOrNull { bestTitleScore(it, allTitles) } ?: 0.0
            if (score < 0.55) null else Triple(item, attributes, score)
        }.maxByOrNull { it.third } ?: return EpisodeChapterPage(emptyList(), 0, false, "MangaDex")

        val mangaId = best.first.string("id") ?: return EpisodeChapterPage(emptyList(), 0, false, "MangaDex")
        val offset = page * 100
        val feed = client.get("https://api.mangadex.org/manga/$mangaId/feed") {
            requestHeaders(this)
            parameter("limit", 100)
            parameter("offset", offset)
            parameter("translatedLanguage[]", "en")
            parameter("order[chapter]", "desc")
        }.body<JsonObject>()
        val data = feed["data"] as? JsonArray ?: JsonArray(emptyList())
        val items = data.mapNotNull { element ->
            val chapter = element as? JsonObject ?: return@mapNotNull null
            val attributes = chapter["attributes"] as? JsonObject ?: return@mapNotNull null
            val number = attributes.string("chapter") ?: return@mapNotNull null
            EpisodeChapterItem(
                number = number,
                title = attributes.string("title")?.takeIf { it.isNotBlank() } ?: "Chapter $number",
                language = "EN · MangaDex",
                date = attributes.string("publishAt").orEmpty().take(10)
            )
        }.distinctBy { it.number to it.title }
        val total = feed.int("total") ?: items.size
        return EpisodeChapterPage(items, total, offset + items.size < total, "MangaDex")
    }

    private suspend fun fallbackChapterCount(
        media: AniListDetail,
        titles: List<String>
    ): Pair<Int?, String?> {
        var jikanCount: Int? = null
        var kitsuCount: Int? = null

        // Use the cross-reference ID first. If it is absent or fails, search
        // title aliases and rank candidates by normalized title similarity.
        if (media.idMal != null) {
            runCatching {
                val root = client.get("https://api.jikan.moe/v4/manga/${media.idMal}/full") {
                    requestHeaders(this)
                }.body<JsonObject>()
                val data = root["data"] as? JsonObject
                jikanCount = data?.int("chapters")
            }
        }
        if (jikanCount == null) {
            for (candidate in titles.take(4)) {
                val found = runCatching {
                    val root = client.get("https://api.jikan.moe/v4/manga") {
                        requestHeaders(this)
                        parameter("q", candidate)
                        parameter("limit", 10)
                        parameter("sfw", true)
                    }.body<JsonObject>()
                    val results = root["data"] as? JsonArray ?: JsonArray(emptyList())
                    results.mapNotNull { element ->
                        val obj = element as? JsonObject ?: return@mapNotNull null
                        val name = listOfNotNull(obj.string("title"), obj.string("title_english"), obj.string("title_japanese"))
                        val score = name.maxOfOrNull { bestTitleScore(it, titles) } ?: 0.0
                        val count = obj.int("chapters")
                        if (score >= 0.55 && count != null && count > 0) score to count else null
                    }.maxByOrNull { it.first }?.second
                }.getOrNull()
                if (found != null) { jikanCount = found; break }
            }
        }

        for (candidate in titles.take(4)) {
            val found = runCatching {
                val root = client.get("https://kitsu.io/api/edge/manga") {
                    requestHeaders(this)
                    parameter("filter[text]", candidate)
                    parameter("page[limit]", 10)
                }.body<JsonObject>()
                val results = root["data"] as? JsonArray ?: JsonArray(emptyList())
                results.mapNotNull { element ->
                    val obj = element as? JsonObject ?: return@mapNotNull null
                    val attrs = obj["attributes"] as? JsonObject ?: return@mapNotNull null
                    val names = listOfNotNull(attrs.string("canonicalTitle"), attrs.string("slug")) +
                        ((attrs["titles"] as? JsonObject)?.values?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty())
                    val score = names.maxOfOrNull { bestTitleScore(it, titles) } ?: 0.0
                    val count = attrs.int("chapterCount")
                    if (score >= 0.55 && count != null && count > 0) score to count else null
                }.maxByOrNull { it.first }?.second
            }.getOrNull()
            if (found != null) { kitsuCount = found; break }
        }

        val best = listOfNotNull(jikanCount, kitsuCount).maxOrNull()
        val source = when {
            jikanCount != null && kitsuCount != null -> "Jikan + Kitsu metadata"
            jikanCount != null -> "Jikan metadata"
            kitsuCount != null -> "Kitsu metadata"
            else -> null
        }
        return best to source
    }

    private fun titleCandidates(media: AniListDetail): List<String> =
        (listOfNotNull(media.title.english, media.title.romaji, media.title.native) + media.synonyms)
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinctBy { normalizeTitle(it) }
            .sortedByDescending { titleQuality(it, media) }
            .take(6)

    private fun titleQuality(value: String, media: AniListDetail): Int {
        var score = 0
        if (value.equals(media.title.english, true)) score += 4
        if (value.equals(media.title.romaji, true)) score += 3
        if (value.equals(media.title.native, true)) score += 2
        if (value.length in 4..70) score += 1
        return score
    }

    private fun normalizeTitle(value: String): String =
        value.lowercase(Locale.ROOT)
            .replace("&", " and ")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun bestTitleScore(candidate: String, targets: List<String>): Double {
        val left = normalizeTitle(candidate)
        if (left.isBlank()) return 0.0
        return targets.maxOfOrNull { target ->
            val right = normalizeTitle(target)
            when {
                right.isBlank() -> 0.0
                left == right -> 1.0
                left.contains(right) || right.contains(left) -> 0.88
                else -> {
                    val a = left.split(" ").filter { it.length > 1 }.toSet()
                    val b = right.split(" ").filter { it.length > 1 }.toSet()
                    if (a.isEmpty() || b.isEmpty()) 0.0
                    else a.intersect(b).size.toDouble() / a.union(b).size.toDouble()
                }
            }
        } ?: 0.0
    }

    fun close() {
        // The process-wide client is shared so connections can be reused.
    }
}

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.intOrNull

