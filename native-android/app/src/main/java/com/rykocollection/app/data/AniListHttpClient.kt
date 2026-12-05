package com.rykocollection.app.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

/**
 * Process-scoped HTTP client for AniList GraphQL.
 *
 * Repositories are frequently created by individual Compose effects. Sharing
 * this client preserves Ktor's connection pool and avoids repeatedly creating
 * Android engines while keeping request/cache policy in the repository.
 */
internal object AniListHttpClient {
    val instance: HttpClient by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        HttpClient(Android) {
            expectSuccess = false
            install(ContentNegotiation) {
                json(Json {
                    ignoreUnknownKeys = true
                    isLenient = true
                })
            }
            install(HttpTimeout) {
                connectTimeoutMillis = 8_000
                requestTimeoutMillis = 20_000
                socketTimeoutMillis = 15_000
            }
        }
    }
}
