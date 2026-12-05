package com.rykocollection.app.ui

import com.rykocollection.app.data.AniListRequestGate
import com.rykocollection.app.ui.theme.RykoBrand

import android.content.Context
import com.rykocollection.app.data.AniListSyncConflictEntity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val AccountInk get() = RykoBrand.OnPrimary
private val AccountPanel get() = RykoBrand.Surface
private val AccountPanelAlt get() = RykoBrand.SurfaceRaised
private val AccountPaper get() = RykoBrand.TextPrimary
private val AccountSubtle get() = RykoBrand.TextSecondary
private val AccountAccent get() = RykoBrand.Primary
private val AccountMint get() = RykoBrand.Success

@Serializable
private data class AccountGraphRequest(val query: String)

@Serializable
private data class AccountGraphEnvelope(
    val data: AccountGraphData? = null,
    val errors: List<AccountGraphError> = emptyList()
)

@Serializable
private data class AccountGraphError(val message: String = "AniList request failed")

@Serializable
private data class AccountGraphData(
    val Viewer: AccountViewer? = null,
    val Page: AccountActivityPage? = null
)

@Serializable
private data class AccountActivityPage(val activities: List<AccountActivity> = emptyList())

@Serializable
private data class AccountViewer(
    val id: Int,
    val name: String,
    val siteUrl: String? = null,
    val avatar: AccountAvatar? = null,
    val bannerImage: String? = null,
    val statistics: AccountStatistics? = null,
    val favourites: AccountFavourites? = null,
    val activities: List<AccountActivity> = emptyList()
)

@Serializable
private data class AccountAvatar(val large: String? = null, val medium: String? = null)

@Serializable
private data class AccountStatistics(
    val anime: AccountAnimeStats? = null,
    val manga: AccountMangaStats? = null
)

@Serializable
private data class AccountAnimeStats(
    val count: Int = 0,
    val episodesWatched: Int = 0,
    val minutesWatched: Int = 0,
    val meanScore: Double = 0.0,
    val statuses: List<AccountStatusCount> = emptyList()
)

@Serializable
private data class AccountMangaStats(
    val count: Int = 0,
    val chaptersRead: Int = 0,
    val meanScore: Double = 0.0,
    val statuses: List<AccountStatusCount> = emptyList()
)

@Serializable
private data class AccountStatusCount(val status: String = "", val count: Int = 0)

@Serializable
private data class AccountFavourites(
    val anime: AccountFavoritePage? = null,
    val manga: AccountFavoritePage? = null,
    val characters: AccountCharacterPage? = null
)

@Serializable
private data class AccountFavoritePage(val nodes: List<AccountFavoriteMedia> = emptyList())

@Serializable
private data class AccountFavoriteMedia(
    val id: Int,
    val title: AccountMediaTitle? = null,
    val coverImage: AccountCover? = null
)

@Serializable
private data class AccountMediaTitle(val userPreferred: String? = null)

@Serializable
private data class AccountCover(val large: String? = null)

@Serializable
private data class AccountCharacterPage(val nodes: List<AccountFavoriteCharacter> = emptyList())

@Serializable
private data class AccountFavoriteCharacter(
    val id: Int,
    val name: AccountCharacterName? = null,
    val image: AccountCharacterImage? = null
)

@Serializable
private data class AccountCharacterName(val full: String? = null)

@Serializable
private data class AccountCharacterImage(val large: String? = null)

@Serializable
private data class AccountActivity(
    val id: Int = 0,
    val status: String? = null,
    val progress: String? = null,
    val createdAt: Long = 0,
    val media: AccountFavoriteMedia? = null
)

private suspend fun fetchAccountDashboard(token: String): AccountViewer = withContext(Dispatchers.IO) {
    val client = HttpClient(Android) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true })
        }
    }

    suspend fun request(query: String): AccountGraphEnvelope {
        AniListRequestGate.awaitTurn()
        val httpResponse = client.post("https://graphql.anilist.co") {
            contentType(ContentType.Application.Json)
            header("Authorization", "Bearer $token")
            setBody(AccountGraphRequest(query))
        }
        AniListRequestGate.check(httpResponse)
        return httpResponse.body()
    }

    val profileQuery = """
        query {
          Viewer {
            id
            name
            siteUrl
            avatar { large medium }
            bannerImage
            statistics {
              anime { count episodesWatched minutesWatched meanScore statuses { status count } }
              manga { count chaptersRead meanScore statuses { status count } }
            }
            favourites {
              anime { nodes { id title { userPreferred } coverImage { large } } }
              manga { nodes { id title { userPreferred } coverImage { large } } }
              characters { nodes { id name { full } image { large } } }
            }
          }
        }
    """.trimIndent()

    try {
        val profileResponse = request(profileQuery)
        profileResponse.errors.firstOrNull()?.let { throw IllegalStateException(it.message) }
        val profile = profileResponse.data?.Viewer
            ?: throw IllegalStateException("AniList did not return your profile.")

        // AniList exposes activities on the top-level Page query, not on User.
        // Keep profile loading independent so an activity-feed issue cannot hide the account.
        val activityQuery = """
            query {
              Page(page: 1, perPage: 30) {
                activities(userId: ${profile.id}, sort: ID_DESC) {
                  ... on ListActivity {
                    id
                    status
                    progress
                    createdAt
                    media { id title { userPreferred } coverImage { large } }
                  }
                }
              }
            }
        """.trimIndent()

        val activities = runCatching {
            val activityResponse = request(activityQuery)
            if (activityResponse.errors.isNotEmpty()) emptyList()
            else activityResponse.data?.Page?.activities.orEmpty()
        }.getOrDefault(emptyList())

        profile.copy(activities = activities)
    } finally {
        client.close()
    }
}

@Composable
fun AniListAccountDashboard(isActive: Boolean = true, onEntry: (Int, Boolean) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var token by remember { mutableStateOf(AniListAuthStore.token(context)) }
    var viewer by remember { mutableStateOf<AccountViewer?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var syncing by remember { mutableStateOf(false) }
    var syncMessage by remember { mutableStateOf<String?>(null) }
    var importMessage by remember { mutableStateOf<String?>(null) }
    var pendingConflicts by remember { mutableStateOf<List<AniListSyncConflictEntity>>(emptyList()) }
    val scope = rememberCoroutineScope()
    var showSettings by remember { mutableStateOf(false) }
    var showAnimeFavorites by remember { mutableStateOf(true) }
    var showMangaFavorites by remember { mutableStateOf(true) }
    var showActivity by remember { mutableStateOf(true) }
    var showCalendar by remember { mutableStateOf(true) }
    val prefs = remember(context) { context.getSharedPreferences("ryko_account_preferences", Context.MODE_PRIVATE) }

    LaunchedEffect(Unit) {
        showAnimeFavorites = prefs.getBoolean("show_anime_favorites", true)
        showMangaFavorites = prefs.getBoolean("show_manga_favorites", true)
        showActivity = prefs.getBoolean("show_activity", true)
        showCalendar = prefs.getBoolean("show_calendar", true)
    }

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
            viewer = fetchAccountDashboard(activeToken)
            // Import the signed-in user's AniList My List into the app Library.
            // Keep profile loading independent, but never hide an import failure:
            // a connected profile does not mean the user's list reached Room.
            try {
                val imported = AniListSyncRepository(context).importMyList()
                LibraryStore.awaitPendingWrites()
                importMessage = if (imported > 0) {
                    "AniList Library import complete · $imported entries added or updated."
                } else {
                    "AniList list checked · no new entries needed importing."
                }
            } catch (importError: Throwable) {
                if (importError is kotlinx.coroutines.CancellationException) throw importError
                importMessage = "AniList list import failed · ${importError.message ?: "Unknown error"}"
            }
            pendingConflicts = runCatching { AniListSyncRepository(context).pendingConflicts() }.getOrDefault(emptyList())
        } catch (t: Throwable) {
            error = t.message ?: "Couldn't load your AniList dashboard."
        } finally {
            loading = false
        }
    }

    if (token == null) {
        AniListAccountSection(isActive = isActive)
        return
    }

    if (showSettings) {
        AccountSettings(
            anime = showAnimeFavorites,
            manga = showMangaFavorites,
            activity = showActivity,
            calendar = showCalendar,
            onAnime = { showAnimeFavorites = it; prefs.edit().putBoolean("show_anime_favorites", it).apply() },
            onManga = { showMangaFavorites = it; prefs.edit().putBoolean("show_manga_favorites", it).apply() },
            onActivity = { showActivity = it; prefs.edit().putBoolean("show_activity", it).apply() },
            onCalendar = { showCalendar = it; prefs.edit().putBoolean("show_calendar", it).apply() },
            onBack = { showSettings = false }
        )
        return
    }

    if (loading && viewer == null) {
        Box(Modifier.fillMaxWidth().padding(44.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = AccountAccent)
        }
        return
    }

    if (error != null && viewer == null) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(AccountPanel).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("AniList connection needs attention", color = AccountPaper, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text(error.orEmpty(), color = AccountSubtle, fontSize = 12.sp, lineHeight = 18.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { refresh++ }, colors = ButtonDefaults.buttonColors(containerColor = AccountAccent, contentColor = RykoBrand.OnPrimary)) {
                    Text("Retry")
                }
                OutlinedButton(onClick = {
                    AniListAuthStore.disconnect(context)
                    token = null
                    viewer = null
                }) { Text("Disconnect") }
            }
        }
        return
    }

    val profile = viewer ?: return
    val anime = profile.statistics?.anime ?: AccountAnimeStats()
    val manga = profile.statistics?.manga ?: AccountMangaStats()
    val activities = profile.activities.filter { it.media != null && it.createdAt > 0 }
    val favorites = profile.favourites

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 130.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            AccountHero(
                profile = profile,
                onSettings = { showSettings = true },
                onRefresh = {
                    if (!syncing) scope.launch {
                        syncing = true
                        syncMessage = null
                        try {
                            val result = AniListSyncRepository(context).syncMyList()
                            syncMessage = "Sync complete · ${result.imported} imported · ${result.uploaded} uploaded"
                            if (result.conflicts > 0) syncMessage += " · ${result.conflicts} newer remote entries kept"
                            if (result.failedDeletions > 0) syncMessage += " · ${result.failedDeletions} deletions queued for retry"
                            pendingConflicts = AniListSyncRepository(context).pendingConflicts()
                            refresh++
                        } catch (t: Throwable) {
                            syncMessage = t.message ?: "AniList sync failed. Please try again."
                        } finally {
                            syncing = false
                        }
                    }
                },
                refreshing = loading || syncing
            )
        }
        if (importMessage != null) item {
            Text(importMessage.orEmpty(), color = if (importMessage!!.contains("failed", true)) Color(0xFFFFA6AE) else AccountSubtle, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 4.dp))
        }
        if (syncMessage != null) item {
            Text(syncMessage.orEmpty(), color = AccountSubtle, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 4.dp))
        }
        if (pendingConflicts.isNotEmpty()) item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(AccountPanel).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("SYNC CONFLICTS · ${pendingConflicts.size}", color = AccountAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                Text("Both this app and AniList changed these entries. Choose which version to keep.", color = AccountSubtle, fontSize = 11.sp, lineHeight = 16.sp)
                pendingConflicts.forEach { conflict ->
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            AsyncImage(model = conflict.cover, contentDescription = null, modifier = Modifier.size(42.dp).clip(RoundedCornerShape(8.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                            Column(Modifier.weight(1f)) {
                                Text(conflict.title, color = AccountPaper, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(conflict.mediaType, color = AccountSubtle, fontSize = 10.sp)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { scope.launch {
                                    runCatching { AniListSyncRepository(context).resolveConflict(conflict.id, true) }
                                        .onSuccess { pendingConflicts = AniListSyncRepository(context).pendingConflicts(); syncMessage = "Kept this app's version for ${conflict.title}." }
                                        .onFailure { syncMessage = it.message ?: "Couldn't resolve conflict." }
                                } }, modifier = Modifier.weight(1f)
                            ) { Text("Keep app version", fontSize = 10.sp) }
                            Button(
                                onClick = { scope.launch {
                                    runCatching { AniListSyncRepository(context).resolveConflict(conflict.id, false) }
                                        .onSuccess { pendingConflicts = AniListSyncRepository(context).pendingConflicts(); syncMessage = "Used AniList version for ${conflict.title}." }
                                        .onFailure { syncMessage = it.message ?: "Couldn't resolve conflict." }
                                } }, modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = AccountAccent, contentColor = RykoBrand.OnPrimary)
                            ) { Text("Use AniList version", fontSize = 10.sp) }
                        }
                    }
                }
            }
        }
        item { AccountStatsSection(anime, manga) }
        if (showAnimeFavorites) {
            item {
                FavoriteMediaSection(
                    title = "ANIME FAVORITES",
                    subtitle = "Your AniList picks",
                    media = favorites?.anime?.nodes.orEmpty(),
                    onMedia = { onEntry(it, false) }
                )
            }
        }
        if (showMangaFavorites) {
            item {
                FavoriteMediaSection(
                    title = "MANGA FAVORITES",
                    subtitle = "Stories you keep close",
                    media = favorites?.manga?.nodes.orEmpty(),
                    onMedia = { onEntry(it, true) }
                )
            }
        }
        item { FavoriteCharactersSection(favorites?.characters?.nodes.orEmpty()) }
        item { AccountCollectionsSection(anime.statuses, manga.statuses) }
        if (showActivity) item { AccountActivitySection(activities) }
        if (showCalendar) item { AccountCalendarSection(activities) }
        item { AccountAchievementsSection(anime, manga) }
        item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(AccountPanel).padding(17.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("ANILIST ACCOUNT", color = AccountAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                Text("Your profile is connected", color = AccountPaper, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("RykoCollection can sync your AniList anime and manga lists in both directions, keeping the newest saved version of each entry.", color = AccountSubtle, fontSize = 11.sp, lineHeight = 16.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = {
                        AniListAuthStore.disconnect(context)
                        token = null
                        viewer = null
                    }) { Text("Disconnect AniList", color = Color(0xFFFFA6AE)) }
                }
            }
        }
    }
}

@Composable
private fun AccountHero(
    profile: AccountViewer,
    onSettings: () -> Unit,
    onRefresh: () -> Unit,
    refreshing: Boolean
) {
    Box(
        Modifier.fillMaxWidth().height(218.dp).clip(RoundedCornerShape(26.dp))
            .background(AccountPanel)
    ) {
        if (!profile.bannerImage.isNullOrBlank()) {
            AsyncImage(
                model = profile.bannerImage,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(Color(0x330B111B), Color(0xF20B111B)),
                    startY = 0f,
                    endY = 900f
                )
            )
        )
        Row(
            Modifier.fillMaxWidth().align(Alignment.TopEnd).padding(12.dp),
            horizontalArrangement = Arrangement.End
        ) {
            IconButton(onClick = onRefresh, enabled = !refreshing) {
                Icon(Icons.Default.Refresh, contentDescription = "Sync AniList library", tint = RykoBrand.TextPrimary)
            }
            IconButton(onClick = onSettings) {
                Icon(Icons.Default.Settings, contentDescription = "Account page settings", tint = RykoBrand.TextPrimary)
            }
        }
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            val avatar = profile.avatar?.large ?: profile.avatar?.medium
            if (!avatar.isNullOrBlank()) {
                AsyncImage(
                    model = avatar,
                    contentDescription = "AniList avatar",
                    modifier = Modifier.size(76.dp).clip(CircleShape),
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop
                )
            } else {
                Box(Modifier.size(76.dp).clip(CircleShape).background(AccountPanelAlt), contentAlignment = Alignment.Center) {
                    Text(profile.name.take(1).uppercase(), color = AccountPaper, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("YOUR ANIME UNIVERSE", color = AccountAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                Text(profile.name, color = RykoBrand.TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("ANILIST MEMBER  #${profile.id}", color = RykoBrand.TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                if (!profile.siteUrl.isNullOrBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Connected profile", color = AccountMint, fontSize = 10.sp)
                        Icon(Icons.Default.OpenInNew, contentDescription = null, tint = AccountMint, modifier = Modifier.size(11.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountStatsSection(anime: AccountAnimeStats, manga: AccountMangaStats) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AccountSectionTitle("YOUR JOURNEY", "Numbers from your AniList profile")
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            AccountMetric("ANIME", anime.count.toString(), "titles", Modifier.weight(1f))
            AccountMetric("EPISODES", anime.episodesWatched.toString(), "watched", Modifier.weight(1f))
            AccountMetric("TIME", formatMinutes(anime.minutesWatched), "watched", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            AccountMetric("MANGA", manga.count.toString(), "titles", Modifier.weight(1f))
            AccountMetric("CHAPTERS", manga.chaptersRead.toString(), "read", Modifier.weight(1f))
            AccountMetric("MEAN SCORE", if (anime.meanScore > 0) "${anime.meanScore.toInt()}%" else "—", "anime", Modifier.weight(1f))
        }
    }
}

@Composable
private fun AccountMetric(label: String, value: String, hint: String, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(17.dp)).background(AccountPanel).padding(horizontal = 10.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(label, color = AccountAccent, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1)
        Text(value, color = AccountPaper, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        Text(hint, color = AccountSubtle, fontSize = 9.sp)
    }
}

@Composable
private fun FavoriteMediaSection(
    title: String,
    subtitle: String,
    media: List<AccountFavoriteMedia>,
    onMedia: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AccountSectionTitle(title, subtitle)
        if (media.isEmpty()) {
            AccountEmptyState("No favorites listed on AniList yet.")
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                items(media.take(10), key = { it.id }) { item ->
                    Column(
                        Modifier.width(112.dp).clickable { onMedia(item.id) },
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AsyncImage(
                            model = item.coverImage?.large,
                            contentDescription = item.title?.userPreferred ?: "Favorite title",
                            modifier = Modifier.fillMaxWidth().height(154.dp).clip(RoundedCornerShape(14.dp)),
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop
                        )
                        Text(item.title?.userPreferred ?: "Untitled", color = AccountPaper, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoriteCharactersSection(characters: List<AccountFavoriteCharacter>) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AccountSectionTitle("FAVORITE CHARACTERS", "Your most-loved characters")
        if (characters.isEmpty()) {
            AccountEmptyState("Your AniList character favorites will appear here.")
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(characters.take(12), key = { it.id }) { character ->
                    Column(Modifier.width(78.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AsyncImage(
                            model = character.image?.large,
                            contentDescription = character.name?.full,
                            modifier = Modifier.size(70.dp).clip(CircleShape),
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop
                        )
                        Text(character.name?.full ?: "Character", color = AccountPaper, fontSize = 10.sp, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountCollectionsSection(anime: List<AccountStatusCount>, manga: List<AccountStatusCount>) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AccountSectionTitle("MY COLLECTIONS", "Your AniList lists at a glance")
        AccountStatusGroup("ANIME LIST", anime)
        AccountStatusGroup("MANGA LIST", manga)
    }
}

@Composable
private fun AccountStatusGroup(title: String, statuses: List<AccountStatusCount>) {
    val names = listOf("CURRENT", "COMPLETED", "PLANNING", "PAUSED", "DROPPED", "REPEATING")
    val values = names.map { name -> name to (statuses.firstOrNull { it.status.equals(name, true) }?.count ?: 0) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(AccountPanel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text(title, color = AccountAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
        values.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                row.forEach { (label, count) ->
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(11.dp)).background(AccountPanelAlt).padding(9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(count.toString(), color = AccountPaper, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(label.replace("_", " "), color = AccountSubtle, fontSize = 8.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountActivitySection(activities: List<AccountActivity>) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AccountSectionTitle("RECENT ACTIVITY", "Your latest AniList list updates")
        if (activities.isEmpty()) {
            AccountEmptyState("No recent list activity was returned by AniList.")
        } else {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(AccountPanel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                activities.take(8).forEach { activity ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AsyncImage(
                            model = activity.media?.coverImage?.large,
                            contentDescription = null,
                            modifier = Modifier.size(42.dp, 56.dp).clip(RoundedCornerShape(8.dp)),
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(activity.media?.title?.userPreferred ?: "AniList update", color = AccountPaper, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(activityLabel(activity), color = AccountSubtle, fontSize = 10.sp)
                            Text(formatActivityDate(activity.createdAt), color = AccountAccent, fontSize = 9.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountCalendarSection(activities: List<AccountActivity>) {
    val today = LocalDate.now()
    val activityCounts = activities.mapNotNull { activity ->
        runCatching { Instant.ofEpochSecond(activity.createdAt).atZone(ZoneId.systemDefault()).toLocalDate() }.getOrNull()
    }.groupingBy { it }.eachCount()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AccountSectionTitle("ACTIVITY CALENDAR", "Recent AniList list activity")
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(AccountPanel).padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Icon(Icons.Default.CalendarMonth, contentDescription = null, tint = AccountAccent, modifier = Modifier.size(17.dp))
                Text(today.format(DateTimeFormatter.ofPattern("MMMM yyyy")), color = AccountPaper, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("M", "T", "W", "T", "F", "S", "S").forEach { Text(it, Modifier.weight(1f), color = AccountSubtle, fontSize = 9.sp) }
            }
            val first = today.withDayOfMonth(1)
            val offset = first.dayOfWeek.value - 1
            val cells = (0 until offset).map { null } + (1..today.lengthOfMonth()).map { first.withDayOfMonth(it) }
            cells.chunked(7).forEach { week ->
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    week.forEach { date ->
                        val count = date?.let { activityCounts[it] ?: 0 } ?: 0
                        val shade = when {
                            date == null -> Color.Transparent
                            count >= 4 -> Color(0xFF6F9D83)
                            count >= 2 -> Color(0xFF4E765F)
                            count == 1 -> Color(0xFF344F42)
                            else -> AccountPanelAlt
                        }
                        Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(5.dp)).background(shade), contentAlignment = Alignment.Center) {
                            if (date != null) Text(date.dayOfMonth.toString(), color = if (count > 0) Color.White else AccountSubtle, fontSize = 8.sp)
                        }
                    }
                    repeat(7 - week.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Text("Activity shown is based on the recent updates AniList returns, not a complete historical export.", color = AccountSubtle, fontSize = 9.sp, lineHeight = 13.sp)
        }
    }
}

private data class AccountAchievement(val name: String, val description: String, val current: Int, val target: Int)

@Composable
private fun AccountAchievementsSection(anime: AccountAnimeStats, manga: AccountMangaStats) {
    val completedAnime = anime.statuses.firstOrNull { it.status.equals("COMPLETED", true) }?.count ?: 0
    val achievements = listOf(
        AccountAchievement("First steps", "Watch 10 episodes", anime.episodesWatched, 10),
        AccountAchievement("Binge starter", "Watch 100 episodes", anime.episodesWatched, 100),
        AccountAchievement("Anime regular", "Complete 10 anime", completedAnime, 10),
        AccountAchievement("Page turner", "Read 100 chapters", manga.chaptersRead, 100)
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AccountSectionTitle("MILESTONES", "Achievements calculated from your AniList statistics")
        achievements.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                row.forEach { achievement ->
                    val name = achievement.name
                    val description = achievement.description
                    val current = achievement.current
                    val target = achievement.target
                    val progress = (current.toFloat() / target).coerceIn(0f, 1f)
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(17.dp)).background(AccountPanel).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.EmojiEvents, contentDescription = null, tint = if (current >= target) AccountMint else AccountAccent, modifier = Modifier.size(20.dp))
                        Text(name, color = AccountPaper, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text(description, color = AccountSubtle, fontSize = 9.sp, minLines = 2, lineHeight = 12.sp)
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape), color = if (current >= target) AccountMint else AccountAccent, trackColor = AccountPanelAlt)
                        Text("${current.coerceAtMost(target)} / $target", color = AccountSubtle, fontSize = 9.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountSettings(
    anime: Boolean,
    manga: Boolean,
    activity: Boolean,
    calendar: Boolean,
    onAnime: (Boolean) -> Unit,
    onManga: (Boolean) -> Unit,
    onActivity: (Boolean) -> Unit,
    onCalendar: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(AccountPanel).padding(17.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("ACCOUNT PAGE SETTINGS", color = AccountPaper, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("Done", color = AccountAccent) }
        }
        Text("Choose which dashboard sections appear on your profile. These preferences are saved on this device.", color = AccountSubtle, fontSize = 11.sp, lineHeight = 16.sp)
        AccountSettingSwitch("Anime favorites", anime, onAnime)
        AccountSettingSwitch("Manga favorites", manga, onManga)
        AccountSettingSwitch("Recent activity", activity, onActivity)
        AccountSettingSwitch("Activity calendar", calendar, onCalendar)
    }
}

@Composable
private fun AccountSettingSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = AccountPaper, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun AccountSectionTitle(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, color = AccountAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
        Text(subtitle, color = AccountSubtle, fontSize = 11.sp)
    }
}

@Composable
private fun AccountEmptyState(message: String) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(AccountPanel).padding(17.dp)) {
        Text(message, color = AccountSubtle, fontSize = 11.sp, lineHeight = 16.sp)
    }
}

private fun formatMinutes(minutes: Int): String {
    if (minutes <= 0) return "—"
    val hours = minutes / 60
    val days = hours / 24
    return if (days > 0) "${days}d ${hours % 24}h" else "${hours}h"
}

private fun activityLabel(activity: AccountActivity): String {
    val status = activity.status.orEmpty().replace('_', ' ').lowercase()
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    val progress = activity.progress?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
    return "$status$progress".trim().ifBlank { "List updated" }
}

private fun formatActivityDate(timestamp: Long): String =
    runCatching {
        Instant.ofEpochSecond(timestamp).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd MMM yyyy"))
    }.getOrDefault("Recent")

