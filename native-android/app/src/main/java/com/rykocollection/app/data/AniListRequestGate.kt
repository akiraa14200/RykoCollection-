package com.rykocollection.app.data

import io.ktor.client.statement.HttpResponse
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Process-wide pacing for every authenticated AniList GraphQL request.
 * AniList currently documents a temporary 30 requests/minute ceiling and a
 * separate burst limiter, so we pace below that ceiling and honor 429 headers.
 */
object AniListRequestGate {
    private const val MIN_INTERVAL_MS = 2_100L
    private val mutex = Mutex()
    private var lastRequestAt = 0L
    private var blockedUntil = 0L

    suspend fun awaitTurn() {
        mutex.withLock {
            val now = System.currentTimeMillis()
            val nextAllowed = maxOf(lastRequestAt + MIN_INTERVAL_MS, blockedUntil)
            val waitMs = (nextAllowed - now).coerceAtLeast(0L)
            if (waitMs > 0L) delay(waitMs)
            lastRequestAt = System.currentTimeMillis()
        }
    }

    suspend fun check(response: HttpResponse) {
        if (response.status.value != 429) return
        mutex.withLock {
            val now = System.currentTimeMillis()
            val retrySeconds = response.headers["Retry-After"]?.toLongOrNull()
            val resetSeconds = response.headers["X-RateLimit-Reset"]?.toLongOrNull()
            val resetMs = resetSeconds?.let { if (it > 10_000_000_000L) it else it * 1_000L }
            val resetWait = resetMs?.minus(now)?.coerceAtLeast(0L) ?: 0L
            val retryWait = retrySeconds?.times(1_000L)?.coerceAtLeast(0L) ?: 0L
            val waitMs = maxOf(retryWait, resetWait, 60_000L)
            blockedUntil = maxOf(blockedUntil, now + waitMs)
        }
        val seconds = ((blockedUntil - System.currentTimeMillis()).coerceAtLeast(1_000L) + 999L) / 1_000L
        throw IllegalStateException("AniList rate limit reached. RykoCollection has paused requests; try again in about $seconds seconds.")
    }
}
