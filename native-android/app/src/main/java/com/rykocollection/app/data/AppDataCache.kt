package com.rykocollection.app.data

import android.content.Context
import com.rykocollection.app.core.network.NetworkMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared response cache for public catalogue, discovery, ranking and newsroom data.
 * Room is durable storage; a bounded memory layer makes repeat reads inexpensive.
 * User-specific profile/account data and write operations must not use this cache.
 */
object AppDataCache {
    private data class Entry(val payload: String, val savedAt: Long)

    private const val MAX_MEMORY_ENTRIES = 180
    private const val MAX_DISK_ENTRIES = 420
    private const val MAX_DISK_BYTES = 24L * 1024 * 1024
    private const val MAX_STALE_AGE_MS = 30L * 24 * 60 * 60 * 1000

    private val memory = ConcurrentHashMap<String, Entry>()

    // A reference count keeps a keyed mutex alive while callers are waiting
    // for it, then removes it safely after the final caller has left.
    private class LockEntry(val mutex: Mutex = Mutex(), var users: Int = 0)
    private val lockRegistry = Any()
    private val locks = mutableMapOf<String, LockEntry>()

    private fun acquireLock(key: String): LockEntry = synchronized(lockRegistry) {
        val entry = locks.getOrPut(key) { LockEntry() }
        entry.users += 1
        entry
    }

    private fun releaseLock(key: String, entry: LockEntry) {
        synchronized(lockRegistry) {
            entry.users -= 1
            if (entry.users == 0 && locks[key] === entry) {
                locks.remove(key)
            }
        }
    }

    @Volatile private var dao: ApiResponseCacheDao? = null
    @Volatile private var appContext: Context? = null

    fun initialize(context: Context) {
        appContext = context.applicationContext
        dao = runCatching {
            LibraryDatabase.get(context.applicationContext).apiResponseCacheDao()
        }.getOrNull()
    }

    /** Clears only public API responses; user library and sync data are untouched. */
    suspend fun clearAll() {
        memory.clear()
        dao?.clearAll()
    }

    fun key(namespace: String, vararg parts: String): String {
        val raw = (listOf(namespace) + parts).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return namespace + ":" + digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    suspend fun getOrFetch(
        key: String,
        ttlMillis: Long,
        maxStaleAgeMillis: Long = MAX_STALE_AGE_MS,
        fetch: suspend () -> String
    ): String {
        val initial = read(key)
        if (initial != null && isFresh(initial, ttlMillis)) return initial.payload

        val lockEntry = acquireLock(key)
        return try {
            lockEntry.mutex.withLock {
                val cached = read(key)
                if (cached != null && isFresh(cached, ttlMillis)) return@withLock cached.payload

                val online = appContext?.let { NetworkMonitor.isOnline(it) } ?: true
                if (!online) {
                    if (cached != null && System.currentTimeMillis() - cached.savedAt <= maxStaleAgeMillis) {
                        return@withLock cached.payload
                    }
                    throw IOException("No internet connection and no saved copy is available.")
                }

                try {
                    val freshPayload = fetch()
                    write(key, freshPayload)
                    freshPayload
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (cached != null && System.currentTimeMillis() - cached.savedAt <= maxStaleAgeMillis) {
                        cached.payload
                    } else {
                        throw error
                    }
                }
            }
        } finally {
            releaseLock(key, lockEntry)
        }
    }

    private fun isFresh(entry: Entry, ttlMillis: Long): Boolean =
        System.currentTimeMillis() - entry.savedAt < ttlMillis

    private suspend fun read(key: String): Entry? {
        memory[key]?.let { return it }
        val stored = runCatching { dao?.get(key) }.getOrNull() ?: return null
        val entry = Entry(stored.payload, stored.savedAt)
        remember(key, entry)
        return entry
    }

    private suspend fun write(key: String, payload: String) {
        val now = System.currentTimeMillis()
        remember(key, Entry(payload, now))
        runCatching {
            val cacheDao = dao ?: return@runCatching
            cacheDao.put(ApiResponseCacheEntity(
                cacheKey = key,
                payload = payload,
                savedAt = now,
                payloadBytes = payload.toByteArray(Charsets.UTF_8).size
            ))
            cacheDao.deleteOlderThan(now - MAX_STALE_AGE_MS)
            val count = cacheDao.count()
            if (count > MAX_DISK_ENTRIES) cacheDao.deleteOldest(count - MAX_DISK_ENTRIES + 20)
            var totalBytes = cacheDao.totalBytes()
            while (totalBytes > MAX_DISK_BYTES && cacheDao.count() > 10) {
                val currentCount = cacheDao.count()
                cacheDao.deleteOldest((currentCount / 8).coerceAtLeast(1))
                totalBytes = cacheDao.totalBytes()
            }
        }
    }

    private fun remember(key: String, entry: Entry) {
        memory[key] = entry
        if (memory.size > MAX_MEMORY_ENTRIES) {
            val oldest = memory.entries.minByOrNull { it.value.savedAt }?.key
            if (oldest != null && oldest != key) memory.remove(oldest)
        }
    }
}