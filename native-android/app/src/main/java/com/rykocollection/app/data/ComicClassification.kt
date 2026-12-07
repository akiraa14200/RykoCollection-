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

/** Public no-key classification API hosted by the existing Cloudflare Worker. */
class CloudflareComicClassificationProvider(
    private val workerUrl: String
) {
    private val client = HttpClient(Android) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 12_000
            connectTimeoutMillis = 3_000
            socketTimeoutMillis = 10_000
        }
    }

    suspend fun research(
        anilistId: Int,
        title: String,
        alternativeTitles: List<String>
    ): RemoteComicClassification {
        require(workerUrl.startsWith("https://")) { "Comic research Worker URL must use HTTPS." }
        val response: ResearchEnvelope = client.post(workerUrl.trimEnd('/') + "/comic/research") {
            contentType(ContentType.Application.Json)
            setBody(ResearchRequest(
                anilist_id = anilistId,
                title = title.take(180),
                alternative_titles = alternativeTitles.take(5)
            ))
        }.body()
        if (!response.error.isNullOrBlank()) throw IllegalStateException(response.error)
        return response.classification
            ?: throw IllegalStateException("Comic research returned no classification.")
    }

    fun close() = client.close()
}

@Serializable
private data class ResearchRequest(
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

class ComicClassificationRepository(context: Context) {
    private val dao = ComicClassificationDatabase.get(context).classifications()
    private val provider = CloudflareComicClassificationProvider(
        com.rykocollection.app.BuildConfig.RYKO_WORKER_URL
    )
    private val active = ConcurrentHashMap<Int, kotlinx.coroutines.Deferred<ComicClassificationEntity>>()
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    suspend fun cached(id: Int): ComicClassificationEntity? = dao.get(id)

    /** Pulls a shared administrator override without delaying the locally cached badge. */
    suspend fun refreshManualOverride(
        id: Int,
        title: String,
        alternativeTitles: List<String>
    ): ComicClassificationEntity? {
        val remote = runCatching { provider.research(id, title, alternativeTitles) }.getOrNull()
            ?: return null
        if (!remote.manually_corrected) return null
        val entity = ComicClassificationEntity(
            anilistId = id,
            title = title,
            alternativeTitlesJson = Json.encodeToString(alternativeTitles),
            comicType = runCatching { ComicType.valueOf(remote.type) }.getOrDefault(ComicType.UNKNOWN).name,
            confidence = remote.confidence.coerceIn(0, 100),
            reason = remote.reason.ifBlank { "Manually corrected by an administrator." },
            sourcesJson = Json.encodeToString(remote.sources),
            verified = remote.verified,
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
                val remote = provider.research(id, title, alternativeTitles)
                val type = runCatching { ComicType.valueOf(remote.type) }.getOrDefault(ComicType.UNKNOWN)
                val entity = ComicClassificationEntity(
                    anilistId = id,
                    title = title,
                    alternativeTitlesJson = Json.encodeToString(alternativeTitles),
                    comicType = type.name,
                    confidence = remote.confidence.coerceIn(0, 100),
                    reason = remote.reason,
                    sourcesJson = Json.encodeToString(remote.sources),
                    verified = remote.verified,
                    manuallyCorrected = remote.manually_corrected,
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

/** Admin-only KV operations. The Worker independently checks the signed-in user's admin_users membership. */
class CloudflareComicAdminProvider(
    private val workerUrl: String,
    private val publishableKey: String
) {
    private val client = HttpClient(Android) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 8_000
            connectTimeoutMillis = 2_500
            socketTimeoutMillis = 7_000
        }
    }

    private fun requireSession(token: String) {
        require(token.isNotBlank()) { "Sign in again to manage comic classifications." }
    }

    suspend fun list(accessToken: String): List<kotlinx.serialization.json.JsonObject> {
        requireSession(accessToken)
        val response: kotlinx.serialization.json.JsonObject = client.get(workerUrl.trimEnd('/') + "/comic/admin/list") {
            header("apikey", publishableKey)
            header("Authorization", "Bearer " + accessToken)
        }.body()
        return (response["records"] as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { it as? kotlinx.serialization.json.JsonObject }.orEmpty()
    }

    suspend fun override(accessToken: String, id: Int, title: String, type: ComicType) {
        requireSession(accessToken)
        val response: kotlinx.serialization.json.JsonObject = client.post(workerUrl.trimEnd('/') + "/comic/admin/override") {
            header("apikey", publishableKey)
            header("Authorization", "Bearer " + accessToken)
            contentType(ContentType.Application.Json)
            setBody(kotlinx.serialization.json.buildJsonObject {
                put("anilist_id", id)
                put("title", title)
                put("type", type.name)
            })
        }.body()
        if (response["ok"]?.jsonPrimitive?.booleanOrNull != true) {
            throw IllegalStateException("The Worker did not confirm the manual correction.")
        }
    }

    suspend fun reset(accessToken: String, id: Int) {
        requireSession(accessToken)
        val response: kotlinx.serialization.json.JsonObject = client.post(workerUrl.trimEnd('/') + "/comic/admin/reset") {
            header("apikey", publishableKey)
            header("Authorization", "Bearer " + accessToken)
            contentType(ContentType.Application.Json)
            setBody(kotlinx.serialization.json.buildJsonObject { put("anilist_id", id) })
        }.body()
        if (response["ok"]?.jsonPrimitive?.booleanOrNull != true) {
            throw IllegalStateException("The Worker did not confirm the reset.")
        }
    }

    fun close() = client.close()
}
