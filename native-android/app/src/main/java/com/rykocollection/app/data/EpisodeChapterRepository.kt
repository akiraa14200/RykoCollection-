package com.rykocollection.app.data

import android.content.Context
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

data class EpisodeChapterItem(
    val number: String,
    val title: String,
    val language: String,
    val date: String = ""
)

data class EpisodeChapterPage(
    val items: List<EpisodeChapterItem>,
    val total: Int,
    val hasMore: Boolean
)

/**
 * Fast metadata-only adapters.
 *
 * Anime: AniZip, keyed directly by AniList ID (no title search / second request).
 * Manga: MangaUpdates release tracker. This is release metadata, not a guaranteed
 * canonical chapter catalogue; AniList remains authoritative for total chapter count.
 *
 * Responses are cached in app-private SharedPreferences so previously opened entries
 * render immediately on subsequent visits and while offline.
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
                    connectTimeoutMillis = 7_000
                    requestTimeoutMillis = 12_000
                    socketTimeoutMillis = 10_000
                }
            }
        }
        private const val CACHE_TTL = 6 * 60 * 60 * 1000L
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
            val page = EpisodeChapterPage(items, root.optInt("total", items.size), root.optBoolean("hasMore"))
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
                .put("hasMore", page.hasMore).put("items", array).toString()).apply()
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

    suspend fun animeEpisodes(anilistId: Int, forceRefresh: Boolean = false): EpisodeChapterPage {
        val key = "anizip:$anilistId"
        cachedPage(key)?.let { if (!forceRefresh && isFresh(key)) return it }
        val root = client.get("https://api.ani.zip/v1/episodes") {
            parameter("anilist_id", anilistId)
        }.body<JsonObject>()
        val episodes = root["episodes"]?.jsonObject.orEmpty()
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
                language = "AniZip",
                date = obj.string("airDate") ?: obj.string("airdate") ?: obj.string("airDateUtc").orEmpty()
            )
        }.sortedWith(compareBy<EpisodeChapterItem> { it.number.toDoubleOrNull() ?: Double.MAX_VALUE }.thenBy { it.number })
        val total = root.int("episodeCount")?.takeIf { it > 0 } ?: episodes.size
        return EpisodeChapterPage(items, total, false).also { save(key, it) }
    }

    suspend fun mangaUpdatesReleases(title: String, page: Int = 0, forceRefresh: Boolean = false): EpisodeChapterPage {
        val normalized = title.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_").take(80)
        val key = "mangaupdates:$normalized:$page"
        cachedPage(key)?.let { if (!forceRefresh && isFresh(key)) return it }

        val payload = buildJsonObject {
            put("search", title)
            put("search_type", "series")
            put("page", page)
            put("perpage", 100)
            put("orderby", "chap")
            put("asc", "desc")
        }
        val root = client.post("https://api.mangaupdates.com/v1/releases/search") {
            contentType(ContentType.Application.Json)
            setBody(payload)
        }.body<JsonObject>()
        val results = root["results"] as? JsonArray ?: JsonArray(emptyList())
        val items = results.mapNotNull { element ->
            val outer = element as? JsonObject ?: return@mapNotNull null
            val record = (outer["record"] as? JsonObject) ?: outer
            val chapter = record.string("chapter") ?: record.string("volume") ?: return@mapNotNull null
            val releaseTitle = record.string("release_title")
                ?: record.string("title")
                ?: record.string("name")
                ?: "Chapter $chapter"
            EpisodeChapterItem(
                number = chapter,
                title = releaseTitle,
                language = record.string("language") ?: record.string("lang_name") ?: "Release",
                date = record.string("release_date") ?: record.string("date").orEmpty()
            )
        }.distinctBy { it.number to it.title }
        val total = root.int("total_hits") ?: items.size
        val perPage = root.int("per_page") ?: 100
        val hasMore = (page + 1) * perPage < total
        return EpisodeChapterPage(items, total, hasMore).also { save(key, it) }
    }

    fun close() {
        // Shared process-wide client is intentionally kept alive for connection reuse.
    }
}

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.intOrNull
