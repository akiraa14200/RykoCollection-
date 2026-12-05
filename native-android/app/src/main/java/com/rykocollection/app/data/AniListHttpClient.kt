package com.rykocollection.app.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

/**
 * Process-scoped AniList transport. It owns the single HTTP engine and applies
 * request pacing/authentication consistently to catalogue, account and sync calls.
 */
internal object AniListHttpClient {
    private const val GRAPHQL_URL = "https://graphql.anilist.co"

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

    suspend fun postGraphQL(
        query: String,
        variables: JsonObject = buildJsonObject {},
        token: String? = null
    ): HttpResponse {
        AniListRequestGate.awaitTurn()
        val response = instance.post(GRAPHQL_URL) {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Accept, ContentType.Application.Json.toString())
            token?.takeIf { it.isNotBlank() }?.let {
                header(HttpHeaders.Authorization, "Bearer $it")
            }
            setBody(AniListGraphQLRequest(query, variables))
        }
        AniListRequestGate.check(response)
        return response
    }
}
