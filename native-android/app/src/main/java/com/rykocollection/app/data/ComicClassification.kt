package com.rykocollection.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

enum class ComicType { MANGA, MANHWA, MANHUA, UNKNOWN }

@Serializable
data class SearchResult(
    val title: String = "",
    val url: String = "",
    val snippet: String = ""
)

@Serializable
data class ComicSearchEnvelope(
    val results: List<SearchResult> = emptyList(),
    val error: String? = null
)

data class ComicEvidence(
    val title: String,
    val originalCountry: String?,
    val creator: String?,
    val publisher: String?,
    val officialPlatform: String?,
    val publicationDescription: String?,
    val sourceUrl: String,
    val sourceReliability: Int
)

data class ClassificationResult(
    val type: ComicType,
    val confidence: Int,
    val reason: String,
    val sources: List<String>,
    val verified: Boolean
)

@Entity(tableName = "comic_classifications")
data class ComicClassificationEntity(
    @PrimaryKey val anilistId: Int,
    val title: String,
    val alternativeTitlesJson: String = "[]",
    val comicType: String,
    val confidence: Int,
    val reason: String,
    val sourcesJson: String,
    val verified: Boolean,
    val manuallyCorrected: Boolean,
    val lastChecked: Long
)

@Dao
interface ComicClassificationDao {
    @Query("SELECT * FROM comic_classifications WHERE anilistId = :id LIMIT 1")
    suspend fun get(id: Int): ComicClassificationEntity?

    @Query("SELECT * FROM comic_classifications ORDER BY lastChecked DESC")
    suspend fun getAll(): List<ComicClassificationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(item: ComicClassificationEntity)

    @Query("DELETE FROM comic_classifications WHERE anilistId = :id")
    suspend fun delete(id: Int)
}

@Database(entities = [ComicClassificationEntity::class], version = 1, exportSchema = false)
abstract class ComicClassificationDatabase : RoomDatabase() {
    abstract fun classifications(): ComicClassificationDao

    companion object {
        @Volatile private var instance: ComicClassificationDatabase? = null

        fun get(context: Context): ComicClassificationDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    ComicClassificationDatabase::class.java,
                    "ryko-comic-classifications.db"
                ).build().also { instance = it }
            }
    }
}

interface ComicSearchProvider {
    suspend fun search(query: String, limit: Int = 5): List<SearchResult>
}

/** Calls the existing Supabase Edge Function; search credentials never enter the APK. */
class SupabaseComicSearchProvider(
    private val supabaseUrl: String,
    private val publishableKey: String
) : ComicSearchProvider {
    private val client = HttpClient(Android) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 4_500
            connectTimeoutMillis = 2_000
            socketTimeoutMillis = 4_000
        }
    }

    override suspend fun search(query: String, limit: Int): List<SearchResult> {
        require(supabaseUrl.startsWith("https://") && publishableKey.isNotBlank()) {
            "Comic research service is not configured."
        }
        val response: ComicSearchEnvelope = client.post(
            supabaseUrl.trimEnd('/') + "/functions/v1/comic-search"
        ) {
            header("apikey", publishableKey)
            header("Authorization", "Bearer $publishableKey")
            contentType(ContentType.Application.Json)
            setBody(SearchRequest(query.take(240), limit.coerceIn(1, 5)))
        }.body()
        if (!response.error.isNullOrBlank()) throw IllegalStateException(response.error)
        return response.results.take(limit.coerceIn(1, 5))
    }

    suspend fun research(
        anilistId: Int,
        title: String,
        alternativeTitles: List<String>
    ): RemoteComicClassification {
        val response: ResearchEnvelope = client.post(
            supabaseUrl.trimEnd('/') + "/functions/v1/comic-search"
        ) {
            header("apikey", publishableKey)
            header("Authorization", "Bearer $publishableKey")
            contentType(ContentType.Application.Json)
            setBody(ResearchRequest(
                anilist_id = anilistId,
                title = title.take(180),
                alternative_titles = alternativeTitles.take(5)
            ))
        }.body()
        if (!response.error.isNullOrBlank()) throw IllegalStateException(response.error)
        return response.classification ?: throw IllegalStateException("Comic research returned no classification.")
    }

    fun close() = client.close()
}

@Serializable
private data class SearchRequest(val query: String, val limit: Int)

@Serializable
private data class ResearchRequest(
    val action: String = "research",
    val anilist_id: Int,
    val title: String,
    val alternative_titles: List<String> = emptyList()
)

@Serializable
data class RemoteComicClassification(
    val type: String = "UNKNOWN",
    val confidence: Int = 0,
    val reason: String = "",
    val sources: List<String> = emptyList(),
    val verified: Boolean = false,
    val manually_corrected: Boolean = false
)

@Serializable
private data class ResearchEnvelope(
    val classification: RemoteComicClassification? = null,
    val error: String? = null
)

class ComicResearchEngine(
    private val searchProvider: ComicSearchProvider,
    private val deadlineMillis: Long = 6_500L
) {
    suspend fun research(title: String, alternativeTitles: List<String>): ClassificationResult =
        withTimeout(deadlineMillis) {
            val titleSet = (listOf(title) + alternativeTitles)
                .map(String::trim).filter(String::isNotBlank).distinct().take(5)
            require(titleSet.isNotEmpty()) { "No title was supplied for comic research." }
            val primary = titleSet.first()
            val alt = titleSet.drop(1).take(2).joinToString(" OR ")
            val querySuffix = if (alt.isBlank()) "" else " OR $alt"
            val queries = listOf(
                "\"$primary\"$querySuffix original publication country publisher",
                "\"$primary\"$querySuffix official webcomic platform original serialization",
                "\"$primary\"$querySuffix creator author originally published"
            )
            val results = coroutineScope {
                queries.map { query ->
                    async(Dispatchers.IO) {
                        try {
                            withTimeout(4_700L) { searchProvider.search(query, 5) }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Throwable) {
                            emptyList()
                        }
                    }
                }.awaitAll().flatten()
            }
            val normalizedTitles = titleSet.map(::normalizeTitle).filter { it.length >= 3 }
            val relevant = results
                .distinctBy { normalizeUrl(it.url) }
                .filter { result ->
                    val haystack = normalizeTitle(result.title + " " + result.snippet)
                    normalizedTitles.any { needle -> haystack.contains(needle) || needle.contains(haystack.take(40)) }
                }
                .take(8)
            val evidence = relevant.mapNotNull(::toEvidence)
            classify(evidence)
        }

    private fun toEvidence(result: SearchResult): ComicEvidence? {
        val url = result.url.takeIf { it.startsWith("https://") } ?: return null
        val host = runCatching { java.net.URI(url).host.orEmpty().lowercase().removePrefix("www.") }.getOrDefault("")
        if (host.isBlank()) return null
        val text = (result.title + " " + result.snippet).lowercase()
        val country = when {
            Regex("""\b(south korea|republic of korea|korean webtoon|korean manhwa|published in korea|serialized in korea|korea-based publisher)\b""").containsMatchIn(text) -> "KR"
            Regex("""\b(japan|japanese manga|published in japan|serialized in japan|japan-based publisher)\b""").containsMatchIn(text) -> "JP"
            Regex("""\b(china|chinese manhua|published in china|serialized in china|mainland china)\b""").containsMatchIn(text) -> "CN"
            Regex("""\b(taiwanese manhua|published in taiwan|hong kong comic)\b""").containsMatchIn(text) -> "TW"
            else -> null
        }
        val officialPlatform = officialPlatform(host)
        val reliability = when {
            officialPlatform != null -> 95
            host.endsWith(".go.jp") || host.endsWith(".gov.kr") || host.endsWith(".gov.cn") -> 95
            host.contains("worldcat.org") || host.contains("britannica.com") -> 75
            host.contains("myanimelist.net") || host.contains("anilist.co") -> 55
            else -> 35
        }
        val creator = Regex("""(?:by|creator|author|written by)\s+([A-Z][A-Za-z .'-]{2,50})""")
            .find(result.snippet)?.groupValues?.getOrNull(1)
        val publisher = Regex("""(?:publisher|published by)\s+([A-Z][A-Za-z &.'-]{2,60})""")
            .find(result.snippet)?.groupValues?.getOrNull(1)
        return ComicEvidence(
            title = result.title,
            originalCountry = country,
            creator = creator,
            publisher = publisher,
            officialPlatform = officialPlatform,
            publicationDescription = result.snippet,
            sourceUrl = url,
            sourceReliability = reliability
        )
    }

    private fun classify(evidence: List<ComicEvidence>): ClassificationResult {
        if (evidence.isEmpty()) return ClassificationResult(
            ComicType.UNKNOWN, 0,
            "No sufficiently relevant publication evidence was found.",
            emptyList(), false
        )
        val countryScores = mutableMapOf<String, Int>()
        val strongestByCountry = mutableMapOf<String, ComicEvidence>()
        evidence.forEach { item ->
            val country = item.originalCountry ?: return@forEach
            val explicit = Regex("""\b(originally|first|initially|debuted|serialized|published)\b""")
                .containsMatchIn(item.publicationDescription.orEmpty().lowercase())
            val points = item.sourceReliability + if (explicit) 15 else 0
            countryScores[country] = (countryScores[country] ?: 0) + points
            val old = strongestByCountry[country]
            if (old == null || item.sourceReliability > old.sourceReliability) strongestByCountry[country] = item
        }
        if (countryScores.isEmpty()) return ClassificationResult(
            ComicType.UNKNOWN, 0,
            "Search results did not establish the original publication country.",
            evidence.take(3).map { it.sourceUrl }, false
        )
        val ranked = countryScores.entries.sortedByDescending { it.value }
        val winner = ranked.first()
        val runnerUp = ranked.getOrNull(1)?.value ?: 0
        if (ranked.size > 1 && winner.value - runnerUp < 25) {
            return ClassificationResult(
                ComicType.UNKNOWN, 0,
                "Sources disagree about the comic's original publication country.",
                evidence.take(4).map { it.sourceUrl }, false
            )
        }
        val best = strongestByCountry[winner.key]
        val independentCount = evidence.filter { it.originalCountry == winner.key }
            .map { runCatching { java.net.URI(it.sourceUrl).host }.getOrNull() }
            .filterNotNull().distinct().size
        val officialVerified = best != null && best.sourceReliability >= 90 &&
            Regex("""\b(originally|first|initially|debuted|serialized|published)\b""")
                .containsMatchIn(best.publicationDescription.orEmpty().lowercase())
        val confidence = when {
            officialVerified -> 94
            independentCount >= 2 && winner.value >= 130 -> 82
            winner.value >= 90 -> 70
            else -> 0
        }.coerceIn(0, 100)
        val type = when {
            confidence < 70 -> ComicType.UNKNOWN
            winner.key == "JP" -> ComicType.MANGA
            winner.key == "KR" -> ComicType.MANHWA
            winner.key in setOf("CN", "TW") -> ComicType.MANHUA
            else -> ComicType.UNKNOWN
        }
        val label = when (winner.key) {
            "JP" -> "Japan"
            "KR" -> "South Korea"
            "CN" -> "China"
            "TW" -> "Taiwan"
            else -> "unknown"
        }
        val reason = if (type == ComicType.UNKNOWN) {
            "Evidence for $label is not strong enough for automatic classification."
        } else {
            "Original publication evidence points to $label."
        }
        return ClassificationResult(
            type, confidence, reason,
            evidence.sortedByDescending { it.sourceReliability }.take(4).map { it.sourceUrl },
            officialVerified && type != ComicType.UNKNOWN
        )
    }

    private fun officialPlatform(host: String): String? {
        val domains = mapOf(
            "webtoons.com" to "WEBTOONS",
            "comic.naver.com" to "NAVER WEBTOON",
            "page.kakao.com" to "KAKAO PAGE",
            "kakao.com" to "KAKAO",
            "lezhin.com" to "LEZHIN",
            "ridibooks.com" to "RIDI",
            "bomtoon.com" to "BOMTOON",
            "shueisha.co.jp" to "SHUEISHA",
            "shogakukan.co.jp" to "SHOGAKUKAN",
            "kodansha.co.jp" to "KODANSHA",
            "manga-plus.com" to "MANGA PLUS",
            "comic-walker.com" to "COMIC WALKER",
            "kadokawa.co.jp" to "KADOKAWA",
            "kuaikanmanhua.com" to "KUAiKAN",
            "ac.qq.com" to "TENCENT ANIMATION",
            "manhuagui.com" to "MANHUAGUI"
        )
        return domains.entries.firstOrNull { host == it.key || host.endsWith("." + it.key) }?.value
    }

    private fun normalizeTitle(value: String): String =
        value.lowercase().replace(Regex("""[^a-z0-9]+"""), " ").trim().replace(Regex("""\s+"""), " ")

    private fun normalizeUrl(value: String): String =
        value.lowercase().substringBefore('#').substringBefore('?').trimEnd('/')
}

class ComicClassificationRepository(context: Context) {
    private val dao = ComicClassificationDatabase.get(context).classifications()
    private val provider = SupabaseComicSearchProvider(
        com.rykocollection.app.BuildConfig.SUPABASE_URL,
        com.rykocollection.app.BuildConfig.SUPABASE_PUBLISHABLE_KEY
    )
    private val engine = ComicResearchEngine(provider)
    private val active = ConcurrentHashMap<Int, kotlinx.coroutines.Deferred<ClassificationResult>>()
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    suspend fun cached(id: Int): ComicClassificationEntity? = dao.get(id)

    /** Pulls a shared administrator override without delaying the locally cached badge. */
    suspend fun refreshManualOverride(id: Int): ComicClassificationEntity? {
        val remote = runCatching {
            SupabaseProvider.client.postgrest["comic_classifications"].select {
                filter { eq("anilist_id", id) }
                limit(1)
            }.decodeList<kotlinx.serialization.json.JsonObject>().firstOrNull()
        }.getOrNull() ?: return null
        val manual = remote["manually_corrected"]?.jsonPrimitive?.booleanOrNull == true
        if (!manual) return null
        val entity = ComicClassificationEntity(
            anilistId = id,
            title = remote["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            comicType = remote["comic_type"]?.jsonPrimitive?.contentOrNull ?: ComicType.UNKNOWN.name,
            confidence = remote["confidence"]?.jsonPrimitive?.intOrNull ?: 100,
            reason = remote["reason"]?.jsonPrimitive?.contentOrNull ?: "Manually corrected by an administrator.",
            sourcesJson = remote["sources"]?.toString() ?: "[]",
            verified = true,
            manuallyCorrected = true,
            lastChecked = System.currentTimeMillis()
        )
        dao.put(entity)
        return entity
    }

    suspend fun classify(
        id: Int,
        title: String,
        alternativeTitles: List<String>
    ): ComicClassificationEntity {
        val existing = dao.get(id)
        if (existing?.manuallyCorrected == true) return existing
        if (existing != null && existing.comicType != ComicType.UNKNOWN.name &&
            System.currentTimeMillis() - existing.lastChecked < CACHE_TTL_MILLIS
        ) return existing

        val task = active.computeIfAbsent(id) {
            scope.async {
                val remote = runCatching { provider.research(id, title, alternativeTitles) }.getOrNull()
                val result = if (remote != null) {
                    ClassificationResult(
                        type = runCatching { ComicType.valueOf(remote.type) }.getOrDefault(ComicType.UNKNOWN),
                        confidence = remote.confidence.coerceIn(0, 100),
                        reason = remote.reason,
                        sources = remote.sources,
                        verified = remote.verified
                    )
                } else engine.research(title, alternativeTitles)
                val entity = ComicClassificationEntity(
                    anilistId = id,
                    title = title,
                    alternativeTitlesJson = Json.encodeToString(alternativeTitles),
                    comicType = result.type.name,
                    confidence = result.confidence,
                    reason = result.reason,
                    sourcesJson = Json.encodeToString(result.sources),
                    verified = result.verified,
                    manuallyCorrected = remote?.manually_corrected == true,
                    lastChecked = System.currentTimeMillis()
                )
                dao.put(entity)
                entity
            }
        }
        return try { task.await() } finally { active.remove(id, task) }
    }

    suspend fun manualOverride(id: Int, title: String, type: ComicType) {
        val current = dao.get(id)
        dao.put(
            (current ?: ComicClassificationEntity(
                anilistId = id, title = title, comicType = ComicType.UNKNOWN.name,
                confidence = 0, reason = "Manually corrected by an administrator.",
                sourcesJson = "[]", verified = true, manuallyCorrected = true,
                lastChecked = System.currentTimeMillis()
            )).copy(
                title = title,
                comicType = type.name,
                confidence = 100,
                reason = "Manually corrected by an administrator.",
                verified = true,
                manuallyCorrected = true,
                lastChecked = System.currentTimeMillis()
            )
        )
    }

    suspend fun reset(id: Int) = dao.delete(id)

    fun close() = provider.close()

    companion object { const val CACHE_TTL_MILLIS = 1000L * 60 * 60 * 24 * 180 }
}
