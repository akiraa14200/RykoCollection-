package com.rykocollection.app.data

import io.ktor.client.statement.HttpResponse
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Process-wide AniList pacing. The server's response headers take precedence;
 * the conservative fallback remains safe when headers are absent.
 */
object AniListRequestGate {
    private const val FALLBACK_INTERVAL_MS = 2_100L
    private const val MIN_INTERVAL_MS = 1_000L
    private val mutex = Mutex()
    private var lastRequestAt = 0L
    private var blockedUntil = 0L
    private var requestIntervalMs = FALLBACK_INTERVAL_MS

    internal fun intervalForLimit(limit: Int?): Long {
        if (limit == null || limit <= 0) return FALLBACK_INTERVAL_MS
        return maxOf(MIN_INTERVAL_MS, 60_000L / limit + 100L)
    }

    suspend fun awaitTurn() {
        mutex.withLock {
            val now = System.currentTimeMillis()
            val nextAllowed = maxOf(lastRequestAt + requestIntervalMs, blockedUntil)
            val waitMs = (nextAllowed - now).coerceAtLeast(0L)
            if (waitMs > 0L) delay(waitMs)
            lastRequestAt = System.currentTimeMillis()
        }
    }

    suspend fun check(response: HttpResponse) {
        val status = response.status.value
        val limit = response.headers["X-RateLimit-Limit"]?.toIntOrNull()
        val remaining = response.headers["X-RateLimit-Remaining"]?.toIntOrNull()
        val retrySeconds = response.headers["Retry-After"]?.toLongOrNull()
        val resetSeconds = response.headers["X-RateLimit-Reset"]?.toLongOrNull()
        val resetMillis = resetSeconds?.let { if (it > 10_000_000_000L) it else it * 1_000L }
        val now = System.currentTimeMillis()
        val resetWait = resetMillis?.minus(now)?.coerceAtLeast(0L) ?: 0L
        val retryWait = retrySeconds?.times(1_000L)?.coerceAtLeast(0L) ?: 0L

        val waitSeconds = mutex.withLock {
            if (limit != null) requestIntervalMs = intervalForLimit(limit)
            if (remaining == 0 || status == 429) {
                val minimumWait = if (status == 429) 60_000L else 0L
                val waitMs = maxOf(retryWait, resetWait, minimumWait)
                if (waitMs > 0L) blockedUntil = maxOf(blockedUntil, now + waitMs)
            }
            ((blockedUntil - System.currentTimeMillis()).coerceAtLeast(1_000L) + 999L) / 1_000L
        }

        if (status == 429) {
            throw IllegalStateException(
                "AniList rate limit reached. RykoCollection has paused requests; try again in about $waitSeconds seconds."
            )
        }
    }
}
