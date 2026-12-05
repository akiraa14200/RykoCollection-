package com.rykocollection.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class AppDataCacheConcurrencyTest {
    @Test
    fun concurrentMissesForSameKeyShareOneFetch() = runBlocking {
        val key = "test:single-flight:${UUID.randomUUID()}"
        val fetchCount = AtomicInteger(0)

        val results = (1..24).map {
            async(Dispatchers.Default) {
                AppDataCache.getOrFetch(key = key, ttlMillis = 60_000L) {
                    fetchCount.incrementAndGet()
                    delay(75L)
                    "shared-response"
                }
            }
        }.awaitAll()

        assertEquals(1, fetchCount.get())
        assertEquals(setOf("shared-response"), results.toSet())
    }
}
