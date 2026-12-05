package com.rykocollection.app.ui

import com.rykocollection.app.data.AniListRequestGate
import com.rykocollection.app.ui.theme.RykoBrand

import com.rykocollection.app.BuildConfig

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val AniAccent get() = RykoBrand.Primary
private val AniMuted get() = RykoBrand.TextSecondary
private const val ANI_CALLBACK = "ryko://anilist-callback"

object AniListAuthStore {
    private fun prefs(context: Context) = EncryptedSharedPreferences.create(
        context,
        "anilist_auth",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    fun token(context: Context): String? = runCatching {
        prefs(context).getString("access_token", null)
    }.getOrNull()

    fun saveToken(context: Context, token: String) {
        prefs(context).edit().putString("access_token", token).apply()
    }

    fun disconnect(context: Context) {
        prefs(context).edit().remove("access_token").apply()
    }

    fun consumeCallback(context: Context, intent: Intent?): String? {
        val uri = intent?.data ?: return null
        if (uri.scheme != "ryko" || uri.host != "anilist-callback") return null

        // AniList's Implicit Grant returns its response in the URL fragment.
        // Accept query parameters too for defensive compatibility, but never
        // exchange this token at /oauth/token.
        val fragment = uri.encodedFragment.orEmpty()
        val fragmentUri = Uri.parse("https://callback.invalid/?$fragment")
        val accessToken = fragmentUri.getQueryParameter("access_token")
            ?: uri.getQueryParameter("access_token")
        val error = fragmentUri.getQueryParameter("error")
            ?: uri.getQueryParameter("error")
        val errorDescription = fragmentUri.getQueryParameter("error_description")
            ?: uri.getQueryParameter("error_description")

        if (!error.isNullOrBlank()) {
            disconnect(context)
            return errorDescription?.takeIf { it.isNotBlank() } ?: "AniList authorization failed: $error"
        }
        val token = accessToken?.takeIf { it.isNotBlank() }
            ?: return "AniList returned to RykoCollection without an access token. Please try connecting again."
        saveToken(context, token)
        return null
    }
}

@Serializable
private data class AniAccountRequest(val query: String, val variables: JsonObject = buildJsonObject {})

@Serializable
private data class AniAccountEnvelope(val data: AniAccountData? = null, val errors: List<AniAccountError> = emptyList())

@Serializable
private data class AniAccountError(val message: String = "AniList request failed")

@Serializable
private data class AniAccountData(val Viewer: AniAccountViewer? = null)

@Serializable
private data class AniAccountViewer(
    val id: Int,
    val name: String,
    val avatar: AniAccountAvatar? = null,
    val siteUrl: String? = null
)

@Serializable
private data class AniAccountAvatar(val large: String? = null, val medium: String? = null)

private suspend fun loadAniListViewer(token: String): AniAccountViewer = withContext(Dispatchers.IO) {
    val client = HttpClient(Android) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
    }
    try {
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post("https://graphql.anilist.co") {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(AniAccountRequest("query { Viewer { id name siteUrl avatar { large medium } } }"))
        }
        AniListRequestGate.check(httpResponse)
        val response: AniAccountEnvelope = httpResponse.body()
        response.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        response.data?.Viewer ?: throw IllegalStateException("AniList did not return a user profile.")
    } finally {
        client.close()
    }
}

@Composable
fun AniListAccountSection(isActive: Boolean = true) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var refresh by remember { mutableIntStateOf(0) }
    var token by remember { mutableStateOf(AniListAuthStore.token(context)) }
    var viewer by remember { mutableStateOf<AniAccountViewer?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    DisposableEffect(lifecycleOwner, isActive) {
        val observer = if (isActive) LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                token = AniListAuthStore.token(context)
                refresh++
            }
        } else null
        observer?.let(lifecycleOwner.lifecycle::addObserver)
        onDispose { observer?.let(lifecycleOwner.lifecycle::removeObserver) }
    }

    LaunchedEffect(token, refresh) {
        viewer = null
        error = null
        val activeToken = token ?: return@LaunchedEffect
        loading = true
        try {
            viewer = loadAniListViewer(activeToken)
            loading = false
        } catch (t: Throwable) {
            error = t.message ?: "Could not load your AniList profile."
        } finally {
            loading = false
        }
    }

    Column(
        Modifier.fillMaxWidth().rykoGlass(20.dp, Color(0xC51B1925), 0.38f).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("ANILIST CONNECTION", color = AniAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text("Connect your AniList profile", color = RykoBrand.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            Text("AniList", color = RykoBrand.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
        }

        when {
            loading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp), color = AniAccent, strokeWidth = 2.dp)
                Text("Checking AniList connection…", color = AniMuted, fontSize = 11.sp)
            }
            viewer != null -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                    val avatar = viewer?.avatar?.large ?: viewer?.avatar?.medium
                    if (!avatar.isNullOrBlank()) {
                        AsyncImage(model = avatar, contentDescription = "AniList avatar", modifier = Modifier.size(46.dp).clip(CircleShape))
                    } else {
                        Box(Modifier.size(46.dp).clip(CircleShape).background(RykoBrand.SurfaceRaised), contentAlignment = Alignment.Center) {
                            Text(viewer?.name?.take(1).orEmpty(), color = RykoBrand.TextPrimary, fontWeight = FontWeight.Bold)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(viewer?.name.orEmpty(), color = RykoBrand.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("AniList account connected", color = Color(0xFF8DDBA4), fontSize = 10.sp)
                    }
                    TextButton(onClick = {
                        AniListAuthStore.disconnect(context)
                        token = null
                        viewer = null
                        error = null
                                    }) { Text("Disconnect", color = Color(0xFFFFA6AE), fontSize = 11.sp) }
                }
                Text("Your AniList account is connected. List changes are sent to AniList and confirmed before they appear as saved.", color = AniMuted, fontSize = 10.sp, lineHeight = 15.sp)
            }
            else -> {
                Text("Connect your AniList account to link your profile with RykoCollection. No separate Ryko login is required.", color = AniMuted, fontSize = 11.sp, lineHeight = 16.sp)
                if (BuildConfig.ANILIST_CLIENT_ID.isBlank()) {
                    Text("AniList app registration is required before connecting. Add ANILIST_CLIENT_ID to the Android build configuration.", color = Color(0xFFFFD18A), fontSize = 10.sp, lineHeight = 15.sp)
                    Button(onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://anilist.co/settings/developer")))
                    }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = AniAccent, contentColor = RykoBrand.OnPrimary)) {
                        Text("Register AniList app", fontWeight = FontWeight.Bold)
                    }
                } else {
                    Button(onClick = {
                        // AniList Implicit Grant: the redirect URI is read from the
                        // registered developer application; do not send a token-exchange request.
                        val url = "https://anilist.co/api/v2/oauth/authorize?client_id=${Uri.encode(BuildConfig.ANILIST_CLIENT_ID)}&response_type=token"
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = AniAccent, contentColor = RykoBrand.OnPrimary)) {
                        Text("Connect AniList", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        error?.let {
            Text(it, color = Color(0xFFFFA6AE), fontSize = 10.sp, lineHeight = 15.sp)
            if (token != null) {
                TextButton(onClick = {
                    AniListAuthStore.disconnect(context)
                    token = null
                    viewer = null
                }) { Text("Disconnect expired or invalid token", color = AniMuted, fontSize = 10.sp) }
            }
        }
    }
}
