package com.rykocollection.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

@Serializable
data class YouTubeSearchResult(
    val id: String,
    val title: String,
    val url: String,
    val thumbnail: String,
    val channel: String,
    val description: String,
    val durationSeconds: Long,
    val viewCount: Long
)

/**
 * YouTube search adapter backed by NewPipeExtractor.
 *
 * This is a metadata/search provider only. Playback remains on the app's existing
 * supported YouTube player path; no media streams are downloaded or redistributed.
 */
object NewPipeYouTubeSearch {
    @Volatile
    private var initialized = false

    @Synchronized
    private fun initializeIfNeeded() {
        if (initialized) return
        NewPipe.init(RykoExtractorDownloader(), Localization("en", "IN"))
        initialized = true
    }

    suspend fun search(query: String, limit: Int = 30): List<YouTubeSearchResult> =
        withContext(Dispatchers.IO) {
            val normalized = query.trim()
            if (normalized.length < 2) return@withContext emptyList()
            val safeLimit = limit.coerceIn(1, 50)
            val cacheKey = AppDataCache.key("youtube-search", normalized.lowercase(), safeLimit.toString())
            val json = Json { ignoreUnknownKeys = true; isLenient = true }
            val payload = AppDataCache.getOrFetch(cacheKey, 15 * 60 * 1000L) {
                initializeIfNeeded()
                val service = ServiceList.YouTube
                val handler = service.searchQHFactory.fromQuery(normalized)
                val info = SearchInfo.getInfo(service, handler)

                val results = info.relatedItems
                    .filterIsInstance<StreamInfoItem>()
                    .asSequence()
                    .filter { it.url.startsWith("https://www.youtube.com/") || it.url.startsWith("https://youtu.be/") }
                    .distinctBy { it.url }
                    .take(safeLimit)
                    .map { item ->
                        YouTubeSearchResult(
                            id = "newpipe-" + item.url.substringAfter("v=", item.url.substringAfterLast('/')),
                            title = item.name,
                            url = item.url,
                            thumbnail = item.thumbnails.firstOrNull()?.url.orEmpty(),
                            channel = item.uploaderName.orEmpty(),
                            description = item.shortDescription.orEmpty(),
                            durationSeconds = item.duration,
                            viewCount = item.viewCount
                        )
                    }
                    .toList()
                json.encodeToString(ListSerializer(YouTubeSearchResult.serializer()), results)
            }
            json.decodeFromString(ListSerializer(YouTubeSearchResult.serializer()), payload)
        }
}

private class RykoExtractorDownloader : Downloader() {
    override fun execute(request: Request): Response {
        val connection = (URL(request.url()).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15_000
            readTimeout = 20_000
            requestMethod = request.httpMethod()
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36")
            request.headers().forEach { (name, values) ->
                if (values.isNotEmpty()) setRequestProperty(name, values.joinToString(", "))
            }
        }

        try {
            val payload = request.dataToSend()
            if (payload != null && request.httpMethod() != "GET" && request.httpMethod() != "HEAD") {
                connection.doOutput = true
                connection.outputStream.use { it.write(payload) }
            }

            val code = connection.responseCode
            val message = connection.responseMessage.orEmpty()
            val responseHeaders = connection.headerFields
                .filterKeys { it != null }
                .mapKeys { it.key.orEmpty() }
                .mapValues { it.value.orEmpty() }
            val responseBody = if (request.httpMethod() == "HEAD" || code == HttpURLConnection.HTTP_NO_CONTENT) {
                ""
            } else {
                val stream = if (code >= 400) connection.errorStream else connection.inputStream
                stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            }
            return Response(code, message, responseHeaders, responseBody, connection.url.toString())
        } catch (error: IOException) {
            throw error
        } finally {
            connection.disconnect()
        }
    }
}
