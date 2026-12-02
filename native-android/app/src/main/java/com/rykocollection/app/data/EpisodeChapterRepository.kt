package com.rykocollection.app.data

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.contentOrNull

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
 * Public metadata adapters. This repository only reads metadata; it does not
 * fetch or provide chapter/episode media files.
 */
class EpisodeChapterRepository {
    private val client = HttpClient(Android) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
    }

    suspend fun animeEpisodes(malId: Int, page: Int = 1): EpisodeChapterPage {
        val root = client.get("https://api.jikan.moe/v4/anime/$malId/episodes") {
            parameter("page", page)
        }.body<kotlinx.serialization.json.JsonObject>()
        val data = root["data"]?.jsonArray.orEmpty()
        val pagination = root["pagination"]?.jsonObject
        val items = data.mapNotNull { raw ->
            val obj = raw.jsonObject
            val number = obj["mal_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val title = obj["title"]?.jsonPrimitive?.contentOrNull
                ?: obj["title_japanese"]?.jsonPrimitive?.contentOrNull
                ?: obj["title_romanji"]?.jsonPrimitive?.contentOrNull
                ?: "Episode $number"
            EpisodeChapterItem(
                number = number,
                title = title,
                language = "English / Japanese",
                date = obj["aired"]?.jsonPrimitive?.contentOrNull.orEmpty()
            )
        }
        val total = pagination?.get("items")?.jsonObject?.get("total")?.jsonPrimitive?.intOrNull
            ?: pagination?.get("last_visible_page")?.jsonPrimitive?.intOrNull?.times(100)
            ?: items.size
        val hasMore = pagination?.get("has_next_page")?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: (items.size >= 100)
        return EpisodeChapterPage(items, total, hasMore)
    }


    suspend fun kitsuAnimeEpisodes(title: String, language: String = "en", offset: Int = 0): EpisodeChapterPage {
        val search = client.get("https://kitsu.io/api/edge/anime") {
            parameter("filter[text]", title)
            parameter("page[limit]", 5)
        }.body<kotlinx.serialization.json.JsonObject>()
        val anime = search["data"]?.jsonArray.orEmpty().firstOrNull()?.jsonObject
            ?: return EpisodeChapterPage(emptyList(), 0, false)
        val animeId = anime["id"]?.jsonPrimitive?.contentOrNull
            ?: return EpisodeChapterPage(emptyList(), 0, false)
        val count = anime["attributes"]?.jsonObject?.get("episodeCount")?.jsonPrimitive?.intOrNull ?: 0
        val root = client.get("https://kitsu.io/api/edge/anime/$animeId/episodes") {
            parameter("page[limit]", 20)
            parameter("page[offset]", offset)
        }.body<kotlinx.serialization.json.JsonObject>()
        val data = root["data"]?.jsonArray.orEmpty()
        val items = data.mapNotNull { raw ->
            val attrs = raw.jsonObject["attributes"]?.jsonObject ?: return@mapNotNull null
            val titles = attrs["titles"]?.jsonObject
            val localizedKey = when (language) {
                "ja" -> "ja_jp"
                "en" -> "en_us"
                "ko" -> "ko_kr"
                "zh" -> "zh_cn"
                "pt-br" -> "pt_br"
                "es" -> "es_es"
                "fr" -> "fr_fr"
                else -> "en_us"
            }
            val number = attrs["number"]?.jsonPrimitive?.contentOrNull ?: "?"
            val titleText = titles?.get(localizedKey)?.jsonPrimitive?.contentOrNull
                ?: attrs["canonicalTitle"]?.jsonPrimitive?.contentOrNull
                ?: "Episode $number"
            EpisodeChapterItem(number, titleText, language, attrs["airdate"]?.jsonPrimitive?.contentOrNull.orEmpty())
        }
        val total = root["meta"]?.jsonObject?.get("count")?.jsonPrimitive?.intOrNull ?: count
        return EpisodeChapterPage(items, total, offset + data.size < total)
    }

    suspend fun mangaChapters(
        title: String,
        language: String = "en",
        offset: Int = 0
    ): EpisodeChapterPage {
        val search = client.get("https://api.mangadex.org/manga") {
            parameter("title", title)
            parameter("limit", 5)
            parameter("order[relevance]", "desc")
        }.body<kotlinx.serialization.json.JsonObject>()
        val candidates = search["data"]?.jsonArray.orEmpty()
        val mangaId = candidates.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
            ?: return EpisodeChapterPage(emptyList(), 0, false)

        val root = client.get("https://api.mangadex.org/manga/$mangaId/feed") {
            parameter("translatedLanguage[]", language)
            parameter("order[chapter]", "asc")
            parameter("limit", 100)
            parameter("offset", offset)
            parameter("includeEmptyPages", 0)
        }.body<kotlinx.serialization.json.JsonObject>()
        val data = root["data"]?.jsonArray.orEmpty()
        val items = data.mapNotNull { raw ->
            val obj = raw.jsonObject
            val attrs = obj["attributes"]?.jsonObject ?: return@mapNotNull null
            val chapter = attrs["chapter"]?.jsonPrimitive?.contentOrNull ?: "?"
            val title = attrs["title"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: "Chapter $chapter"
            EpisodeChapterItem(
                number = chapter,
                title = title,
                language = attrs["translatedLanguage"]?.jsonPrimitive?.contentOrNull ?: language,
                date = attrs["publishAt"]?.jsonPrimitive?.contentOrNull.orEmpty()
            )
        }
        val total = root["total"]?.jsonPrimitive?.intOrNull ?: items.size
        return EpisodeChapterPage(items, total, offset + data.size < total)
    }

    fun close() = client.close()
}
