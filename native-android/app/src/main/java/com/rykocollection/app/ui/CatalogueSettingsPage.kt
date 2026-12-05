package com.rykocollection.app.ui

import com.rykocollection.app.ui.theme.RykoBrand
import com.rykocollection.app.ui.theme.RykoAppearance

import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.imageLoader
import com.rykocollection.app.BuildConfig
import com.rykocollection.app.data.AppDataCache
import com.rykocollection.app.data.CatalogueProvider
import com.rykocollection.app.data.CatalogueProviderStore
import com.rykocollection.app.data.NotificationCenterStore
import com.rykocollection.app.data.AiringReminderScheduler
import kotlinx.coroutines.launch

private val SettingsAccent get() = RykoBrand.Primary
private val SettingsMuted get() = RykoBrand.TextSecondary

private fun appearanceAccentPreview(value: String): Color = when (value) {
    "Emerald" -> Color(0xFF00D69B)
    "Pink" -> Color(0xFFFF6FAE)
    "Red" -> Color(0xFFFF5A5F)
    "Orange" -> Color(0xFFFF9B42)
    "Purple" -> Color(0xFFAD82FF)
    else -> Color(0xFF00D9F5)
}

private fun appearanceThemePreview(value: String): Color = when (value) {
    "Pure Black" -> Color(0xFF000000)
    "White" -> Color(0xFFF5F7F8)
    "Fade Orange" -> Color(0xFF9B5B2D)
    "Fade Green" -> Color(0xFF3B8057)
    else -> Color(0xFF0B0F12)
}

@Composable
private fun AppearancePreview() {
    val accent by animateColorAsState(RykoBrand.Primary, animationSpec = tween(260), label = "appearance-accent")
    val surface by animateColorAsState(RykoBrand.Surface, animationSpec = tween(260), label = "appearance-surface")
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(surface).border(1.dp, RykoBrand.Border, RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(width = 5.dp, height = 42.dp).clip(RoundedCornerShape(50)).background(accent))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("LIVE APPEARANCE", color = RykoBrand.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(RykoAppearance.themeName + " · " + RykoAppearance.accentName, color = RykoBrand.TextSecondary, fontSize = 11.sp)
            }
            Box(Modifier.size(28.dp).clip(CircleShape).background(accent))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(RykoBrand.Background, RykoBrand.Surface, RykoBrand.SurfaceRaised).forEach { swatch ->
                Box(Modifier.weight(1f).height(22.dp).clip(RoundedCornerShape(7.dp))
                    .background(swatch).border(1.dp, RykoBrand.Border, RoundedCornerShape(7.dp)))
            }
        }
    }
}
private enum class SettingsLegalPage(val title: String) {
    ABOUT("About RykoCollection"),
    PROVIDERS("Data Sources & Credits"),
    TERMS("Terms & Policies"),
    PRIVACY("Privacy & Data"),
    LEGAL("Legal Notices"),
    OPEN_SOURCE("Open-source Licenses")
}

@Composable
fun CatalogueSettingsPage(
    onProviderChanged: (CatalogueProvider) -> Unit = {},
    onCatalogueCacheCleared: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(CatalogueProviderStore.get(context)) }
    var clearingCatalogue by remember { mutableStateOf(false) }
    var clearingImages by remember { mutableStateOf(false) }
    var airingEnabled by remember { mutableStateOf(NotificationCenterStore.airingEnabled(context)) }
    var leadMinutes by remember { mutableStateOf(NotificationCenterStore.leadMinutes(context)) }
    var notificationHistoryCount by remember { mutableStateOf(NotificationCenterStore.all(context).size) }
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var legalPage by remember { mutableStateOf<SettingsLegalPage?>(null) }

    fun openExternalLink(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            Toast.makeText(context, "Could not open this link", Toast.LENGTH_SHORT).show()
        }
    }

    fun openSystemSettings(intent: Intent, failureMessage: String) {
        runCatching {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.onFailure {
            Toast.makeText(context, failureMessage, Toast.LENGTH_SHORT).show()
        }
    }

    if (legalPage != null) {
        SettingsLegalDocumentPage(
            page = legalPage!!,
            onBack = { legalPage = null },
            onOpenLink = { openExternalLink(it) }
        )
        return
    }

    if (showClearHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showClearHistoryDialog = false },
            title = { Text("Clear notification history?") },
            text = { Text("This removes saved notification records from the in-app history. It does not delete your library or change scheduled reminders.") },
            confirmButton = {
                TextButton(onClick = {
                    NotificationCenterStore.clear(context)
                    notificationHistoryCount = 0
                    showClearHistoryDialog = false
                    Toast.makeText(context, "Notification history cleared", Toast.LENGTH_SHORT).show()
                }) { Text("Clear history") }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryDialog = false }) { Text("Cancel") }
            }
        )
    }

    Column(
        Modifier.fillMaxSize().background(RykoBrand.BackgroundBrush)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("APP CONTROL CENTER", color = SettingsAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.8.sp)
            Text("Settings", color = RykoBrand.TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
            Text("Manage your catalogue, storage and Android app permissions.", color = SettingsMuted, fontSize = 12.sp, lineHeight = 18.sp)
        }

        SettingsGroup(title = "APPEARANCE") {
            AppearancePreview()
            Text("ACCENT COLOUR", color = SettingsAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
            listOf("Cyan", "Emerald", "Pink", "Red", "Orange", "Purple").chunked(3).forEach { rowValues ->
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    rowValues.forEach { value ->
                        FilterChip(
                            selected = RykoAppearance.accentName == value,
                            onClick = { RykoAppearance.setAccent(context, value) },
                            label = { Text(value, fontSize = 11.sp) },
                            leadingIcon = { Box(Modifier.size(10.dp).clip(CircleShape).background(appearanceAccentPreview(value))) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = appearanceAccentPreview(value).copy(alpha = 0.20f), selectedLabelColor = RykoBrand.TextPrimary, containerColor = RykoBrand.Surface, labelColor = RykoBrand.TextSecondary)
                        )
                    }
                }
            }
            Text("APP THEME", color = SettingsAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
            listOf("Black", "Pure Black", "White", "Fade Orange", "Fade Green").chunked(3).forEach { rowValues ->
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    rowValues.forEach { value ->
                        FilterChip(
                            selected = RykoAppearance.themeName == value,
                            onClick = { RykoAppearance.setTheme(context, value) },
                            label = { Text(value, fontSize = 11.sp) },
                            leadingIcon = { Box(Modifier.size(10.dp).clip(CircleShape).background(appearanceThemePreview(value))) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = RykoBrand.Primary.copy(alpha = 0.18f), selectedLabelColor = RykoBrand.TextPrimary, containerColor = RykoBrand.Surface, labelColor = RykoBrand.TextSecondary)
                        )
                    }
                }
            }
            Text(
                "Your choices are saved on this device and applied across all app screens, including navigation and Admin.",
                color = SettingsMuted, fontSize = 10.sp, lineHeight = 15.sp
            )
        }

        SettingsGroup(title = "DISCOVERY") {
            Text("CATALOGUE PROVIDER", color = SettingsAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                CatalogueProvider.entries.forEach { provider ->
                    FilterChip(
                        selected = selected == provider,
                        onClick = {
                            if (selected != provider) {
                                selected = provider
                                CatalogueProviderStore.set(context, provider)
                                onProviderChanged(provider)
                            }
                        },
                        label = { Text(provider.label, fontSize = 11.sp) }
                    )
                }
            }
            Text(
                when (selected) {
                    CatalogueProvider.ANILIST -> "AniList is active. Existing AniList library entries keep their original IDs."
                    CatalogueProvider.JIKAN -> "Jikan is active for new searches. Saved entries retain their original provider."
                    CatalogueProvider.KITSU -> "Kitsu is active for new searches. Saved entries retain their original provider."
                },
                color = SettingsMuted, fontSize = 11.sp, lineHeight = 16.sp
            )
        }

        SettingsGroup(title = "LIBRARY & SYNC") {
            val connectedToAniList = !AniListAuthStore.token(context).isNullOrBlank()
            SettingsAction(
                icon = Icons.Outlined.Sync,
                title = "Sync AniList library now",
                subtitle = if (connectedToAniList) "Queue a two-way sync. It runs when a network connection is available." else "Connect AniList from the Account tab before syncing.",
                enabled = connectedToAniList
            ) {
                runCatching { AniListSyncScheduler.syncSoon(context) }
                    .onSuccess { Toast.makeText(context, "AniList sync queued", Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(context, "Could not queue AniList sync", Toast.LENGTH_SHORT).show() }
            }
            Text(
                "Your local library remains available offline. Sync sends AniList-owned changes only; entries from other catalogue providers are not uploaded.",
                color = SettingsMuted, fontSize = 10.sp, lineHeight = 15.sp
            )
        }

        SettingsGroup(title = "STORAGE & CACHE") {
            SettingsAction(
                icon = Icons.Outlined.Storage,
                title = if (clearingCatalogue) "Clearing catalogue cache…" else "Clear catalogue cache",
                subtitle = "Remove saved public discovery, ranking and newsroom responses. Your library is not deleted.",
                enabled = !clearingCatalogue
            ) {
                scope.launch {
                    clearingCatalogue = true
                    runCatching { AppDataCache.clearAll() }
                        .onSuccess {
                            onCatalogueCacheCleared()
                            Toast.makeText(context, "Catalogue cache cleared", Toast.LENGTH_SHORT).show()
                        }
                        .onFailure {
                            Toast.makeText(context, "Could not clear catalogue cache", Toast.LENGTH_SHORT).show()
                        }
                    clearingCatalogue = false
                }
            }
            SettingsAction(
                icon = Icons.Outlined.CleaningServices,
                title = if (clearingImages) "Clearing image cache…" else "Clear image cache",
                subtitle = "Remove cached posters, banners and thumbnails. Images reload when needed.",
                enabled = !clearingImages
            ) {
                scope.launch {
                    clearingImages = true
                    runCatching {
                        val loader = context.imageLoader
                        loader.memoryCache?.clear()
                        loader.diskCache?.clear()
                    }.onSuccess {
                        Toast.makeText(context, "Image cache cleared", Toast.LENGTH_SHORT).show()
                    }.onFailure {
                        Toast.makeText(context, "Could not clear image cache", Toast.LENGTH_SHORT).show()
                    }
                    clearingImages = false
                }
            }
        }

        SettingsGroup(title = "NOTIFICATIONS & REMINDERS") {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Anime airing reminders", color = RykoBrand.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (airingEnabled) "Reminders are enabled for followed anime." else "Reminders are paused. Existing scheduled reminders are cancelled.",
                        color = SettingsMuted, fontSize = 10.sp, lineHeight = 14.sp
                    )
                }
                Switch(
                    checked = airingEnabled,
                    onCheckedChange = { enabled ->
                        airingEnabled = enabled
                        NotificationCenterStore.setAiringEnabled(context, enabled)
                        if (!enabled) AiringReminderScheduler.cancelAll(context)
                        Toast.makeText(context, if (enabled) "Airing reminders enabled" else "Airing reminders paused", Toast.LENGTH_SHORT).show()
                    }
                )
            }
            Text("REMIND ME BEFORE AIRING", color = SettingsAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf(5, 15, 30, 60).forEach { minutes ->
                    FilterChip(
                        selected = leadMinutes == minutes,
                        onClick = {
                            leadMinutes = minutes
                            NotificationCenterStore.setLeadMinutes(context, minutes)
                        },
                        label = { Text("${minutes}m", fontSize = 11.sp) },
                        enabled = airingEnabled
                    )
                }
            }
            SettingsAction(
                icon = Icons.Outlined.DeleteSweep,
                title = "Clear notification history",
                subtitle = "$notificationHistoryCount saved notification records. This does not change scheduled reminders."
            ) {
                showClearHistoryDialog = true
            }
        }

        SettingsGroup(title = "ANDROID CONTROLS") {
            SettingsAction(
                icon = Icons.Outlined.Language,
                title = "App language",
                subtitle = "Open Android's per-app language settings when supported."
            ) {
                if (Build.VERSION.SDK_INT >= 33) {
                    openSystemSettings(
                        Intent("android.settings.APP_LOCALE_SETTINGS").setData(Uri.parse("package:${context.packageName}")),
                        "Per-app language settings are unavailable"
                    )
                } else {
                    Toast.makeText(context, "Per-app language settings require Android 13 or newer", Toast.LENGTH_SHORT).show()
                }
            }
            SettingsAction(
                icon = Icons.Outlined.Notifications,
                title = "Notification settings",
                subtitle = "Control RykoCollection notification permissions and alerts in Android."
            ) {
                openSystemSettings(
                    Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName),
                    "Notification settings are unavailable on this device"
                )
            }
            SettingsAction(
                icon = Icons.Outlined.Settings,
                title = "App permissions & storage",
                subtitle = "Open Android's app info page to manage permissions and storage."
            ) {
                openSystemSettings(
                    Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
                    "Android app settings could not be opened"
                )
            }
        }

        SettingsGroup(title = "ABOUT & LEGAL") {
            Text("RykoCollection", color = RykoBrand.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", color = SettingsMuted, fontSize = 11.sp)
            SettingsAction(
                icon = Icons.Outlined.Settings,
                title = "About RykoCollection",
                subtitle = "What the app does, who operates it and what it does not provide."
            ) { legalPage = SettingsLegalPage.ABOUT }
            SettingsAction(
                icon = Icons.Outlined.Language,
                title = "Data sources & credits",
                subtitle = "Official provider links, what data each service supplies and important usage conditions."
            ) { legalPage = SettingsLegalPage.PROVIDERS }
            SettingsAction(
                icon = Icons.Outlined.Settings,
                title = "Terms & policies",
                subtitle = "App use, third-party services, content ownership and service limitations."
            ) { legalPage = SettingsLegalPage.TERMS }
            SettingsAction(
                icon = Icons.Outlined.Storage,
                title = "Privacy & data",
                subtitle = "Local storage, account/profile data, AniList sync and external requests."
            ) { legalPage = SettingsLegalPage.PRIVACY }
            SettingsAction(
                icon = Icons.Outlined.Notifications,
                title = "Legal notices & copyright",
                subtitle = "Third-party rights, takedown/contact requests and unresolved provider restrictions."
            ) { legalPage = SettingsLegalPage.LEGAL }
            SettingsAction(
                icon = Icons.Outlined.Sync,
                title = "Open-source licenses",
                subtitle = "Notices for libraries used by the Android app, including NewPipe Extractor."
            ) { legalPage = SettingsLegalPage.OPEN_SOURCE }
            Text(
                "These in-app notices are a transparency summary, not a substitute for legal review or a complete published privacy policy.",
                color = SettingsMuted, fontSize = 10.sp, lineHeight = 15.sp
            )
        }
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().rykoGlass(20.dp, RykoBrand.Surface, 0.34f).border(1.dp, RykoBrand.Border, RoundedCornerShape(20.dp)).padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(title, color = RykoBrand.TextPrimary, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.2.sp)
        content()
    }
}

@Composable
private fun SettingsAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .background(RykoBrand.SurfaceRaised.copy(alpha = if (enabled) 0.72f else 0.35f), RoundedCornerShape(14.dp))
            .border(1.dp, RykoBrand.Border, RoundedCornerShape(14.dp))
            .then(if (enabled) Modifier.rykoPressable(onClick) else Modifier)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Icon(icon, contentDescription = null, tint = SettingsAccent, modifier = Modifier.size(21.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = RykoBrand.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = SettingsMuted, fontSize = 10.sp, lineHeight = 14.sp)
        }
        Text("›", color = SettingsAccent, fontSize = 21.sp, fontWeight = FontWeight.Light)
    }
}


@Composable
private fun SettingsLegalDocumentPage(
    page: SettingsLegalPage,
    onBack: () -> Unit,
    onOpenLink: (String) -> Unit
) {
    Column(
        Modifier.fillMaxSize()
            .background(RykoBrand.BackgroundBrush)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        TextButton(onClick = onBack) { Text("‹ Settings", color = SettingsAccent) }
        Text(page.title, color = RykoBrand.TextPrimary, fontSize = 25.sp, fontWeight = FontWeight.ExtraBold)
        when (page) {
            SettingsLegalPage.ABOUT -> {
                SettingsGroup("INDEPENDENT PROJECT") {
                    LegalText("RykoCollection is an independent anime and manga discovery, metadata and personal-library application. It is not owned by, operated by, sponsored by or endorsed by AniList, MyAnimeList, Jikan, Tenrai, Kitsu, MangaUpdates, MangaDex, YouTube, publishers, studios or other rights holders.")
                    LegalText("RykoCollection does not host or distribute anime episodes, manga pages, scanlations or downloadable entertainment files. The app displays catalogue information and chapter/episode metadata from third-party services. News stories open at their original publishers.")
                    LegalText("Names, logos, artwork, descriptions, ratings, videos and other third-party materials remain the property of their respective owners. Provider names are shown only to identify data sources.")
                }
                SettingsGroup("APP DETAILS") {
                    LegalText("Version \${BuildConfig.VERSION_NAME} (\${BuildConfig.VERSION_CODE})")
                    LegalText("Developer / contact: rykocollection@gmail.com")
                    LegalText("For corrections, accessibility issues, privacy requests or rights-holder notices, contact the developer using the address above and include the affected screen, title or URL.")
                }
            }
            SettingsLegalPage.PROVIDERS -> {
                SettingsGroup("ANILIST") {
                    LegalText("Used for catalogue metadata such as titles, descriptions, covers, banners, genres, tags, characters, staff, scores, recommendations, trailers and airing schedules. AniList OAuth is also used for optional account/list synchronization.")
                    LegalText("Important terms issue: AniList's current API terms restrict use inside competing, non-complementary anime/manga list or tracker services. RykoCollection includes library tracking and sync features. We have not verified written authorization or an applicable exception for this app. Do not treat this integration as confirmed compliant or make a public release relying on it until this restriction is resolved directly with AniList.")
                    LegalText("The app uses the public GraphQL API, request pacing and a local response cache; it is not intended as a bulk catalogue export or API backup. These technical measures do not override the tracker restriction.")
                    LegalLink("AniList website", "Official service", "https://anilist.co", onOpenLink)
                    LegalLink("AniList API documentation", "GraphQL API reference", "https://docs.anilist.co/", onOpenLink)
                    LegalLink("AniList API Terms of Use", "Read the current restrictions before distribution", "https://docs.anilist.co/guide/terms-of-use", onOpenLink)
                    LegalLink("AniList privacy / site terms", "Official AniList policy page", "https://anilist.co/terms", onOpenLink)
                }
                SettingsGroup("TENRAI & MYANIMELIST DATA") {
                    LegalText("The app's Jikan-compatible catalogue selector and ranking requests currently use Tenrai's public API. The chapter-count fallback also calls Jikan v4 directly. Tenrai is an unofficial MyAnimeList-catalogue API and is not affiliated with or endorsed by MyAnimeList. MyAnimeList data and marks remain with their respective owners.")
                    LegalText("The app does not embed a Tenrai private server key. Requests should remain within the provider's published public rate limits. Tenrai's terms permit mobile-app use but do not grant rights to third-party catalogue artwork or other underlying content.")
                    LegalLink("Tenrai API documentation", "Actual API used by the catalogue and rankings", "https://api.tenrai.org/documentation", onOpenLink)
                    LegalLink("Tenrai Terms of Service", "Usage, rate limits and third-party data", "https://tenrai.org/terms", onOpenLink)
                    LegalLink("Tenrai FAQ", "Affiliation and attribution notes", "https://api.tenrai.org/faq", onOpenLink)
                    LegalLink("Jikan website", "Unofficial MyAnimeList API project", "https://jikan.moe", onOpenLink)
                    LegalLink("Jikan API documentation", "Direct chapter-count fallback", "https://docs.api.jikan.moe/", onOpenLink)
                    LegalLink("Jikan Terms of Use", "Jikan usage policy", "https://jikan.moe/terms", onOpenLink)
                    LegalLink("MyAnimeList Terms", "Underlying catalogue site's terms", "https://myanimelist.net/about/terms_of_use", onOpenLink)
                }
                SettingsGroup("KITSU") {
                    LegalText("Kitsu supplies catalogue metadata through its public JSON:API endpoint and is also used as a metadata fallback for chapter counts. RykoCollection does not claim to be an official Kitsu client and does not upload a Kitsu list.")
                    LegalText("Use is subject to Kitsu's current policies and any applicable rights in the returned data. Review the provider's current terms before relying on this integration for a public or commercial release.")
                    LegalLink("Kitsu website", "Official service", "https://kitsu.app/", onOpenLink)
                    LegalLink("Kitsu API endpoint", "Public JSON:API used by the app", "https://kitsu.io/api/edge", onOpenLink)
                    LegalLink("Kitsu API documentation", "Community-maintained reference for the JSON:API", "https://hummingbird-me.github.io/api-docs/", onOpenLink)
                }
                SettingsGroup("MANGAUPDATES") {
                    LegalText("MangaUpdates supplies manga release/chapter metadata. Its API documentation explicitly requires credit, reasonable spacing between requests and caching. RykoCollection identifies MangaUpdates as the source in the chapter section and caches chapter metadata locally for six hours.")
                    LegalLink("MangaUpdates website", "Original database", "https://www.mangaupdates.com/", onOpenLink)
                    LegalLink("MangaUpdates API documentation & acceptable-use policy", "Includes mandatory credit and request/caching guidance", "https://mangaupdates.apidocumentation.com/", onOpenLink)
                }
                SettingsGroup("MANGADEX") {
                    LegalText("MangaDex is used as a secondary source for manga chapter metadata only. The current app does not host MangaDex chapter pages or distribute scanlation files. MangaDex's API policy requires credit and also says apps using its API cannot run ads or paid services. The current native build has no ad or paid-access feature. If chapter reading or distribution is ever added, scanlation-group credit and removal requests must also be handled.")
                    LegalLink("MangaDex website", "Official service", "https://mangadex.org/", onOpenLink)
                    LegalLink("MangaDex API documentation & acceptable-use policy", "Official project documentation", "https://gitlab.com/mangadex-pub/mangadex-api-docs/-/blob/main/index.md", onOpenLink)
                }
                SettingsGroup("ANI.ZIP") {
                    LegalText("ani.zip supplies episode-title and air-date metadata for anime entries. RykoCollection uses this endpoint for episode metadata only; it does not obtain or host episode video files from ani.zip.")
                    LegalLink("ani.zip episode metadata API", "Endpoint used by the app", "https://api.ani.zip/v1/episodes", onOpenLink)
                }
                SettingsGroup("NEWSROOM & VIDEO") {
                    LegalText("The Newsroom receives feed data through RykoCollection's feed service. Each story displays the publisher/source name supplied with the feed and opens the original article. Article text, publisher marks and images remain owned by their respective publishers and rights holders.")
                    LegalText("The video player uses YouTube as an external video platform and NewPipe Extractor as a software library. YouTube videos remain hosted and controlled by YouTube and their uploaders.")
                    LegalLink("RykoCollection news feed service", "Feed aggregation endpoint", "https://ryko-84zbxiwqx-z-hub.vercel.app/", onOpenLink)
                    LegalLink("YouTube Terms of Service", "Terms for YouTube-hosted videos", "https://www.youtube.com/t/terms", onOpenLink)
                }
                SettingsGroup("ACCOUNT BACKEND") {
                    LegalText("Optional RykoCollection account/profile features use the app's configured Supabase-compatible backend. Public profile fields and visibility are controlled by the profile settings. The backend operator must publish and maintain the actual server-side retention, deletion and contact policy before public release.")
                    LegalLink("Supabase Terms", "Backend service terms", "https://supabase.com/terms", onOpenLink)
                    LegalLink("Supabase Privacy Policy", "Backend service privacy information", "https://supabase.com/privacy", onOpenLink)
                }
            }
            SettingsLegalPage.TERMS -> {
                SettingsGroup("TERMS OF USE · APP SUMMARY") {
                    LegalText("RykoCollection is provided for personal discovery, catalogue browsing and library-management purposes. Use the app lawfully and respect the terms, rate limits, licences and content restrictions of every connected provider.")
                    LegalText("Do not use the app to scrape or overload services, bypass access controls, redistribute provider databases, upload infringing material, impersonate a provider or imply an official partnership. Do not use external links to access material unlawfully.")
                    LegalText("RykoCollection is an independent interface. It does not own third-party catalogues, artwork, videos, articles, trademarks or user contributions. Third-party services may change, restrict or remove data and features without notice.")
                    LegalText("Metadata can be incomplete, outdated or incorrect. Verify important information with the original provider or rights holder. The app and third-party services are provided subject to availability; no uninterrupted service or data accuracy is promised.")
                    LegalText("These are draft in-app terms and a plain-language summary. The operator's legal identity, governing law, formal liability wording and final acceptance process have not been supplied or legally reviewed. Do not present this page as a finalized legal contract.")
                }
                SettingsGroup("THIRD-PARTY POLICIES") {
                    LegalText("Using a provider through RykoCollection does not replace that provider's own terms or privacy policy. Provider terms may change. The provider links in Data Sources & Credits are the starting point for reviewing current requirements.")
                    LegalText("AniList's tracker restriction is unresolved for this app. MangaUpdates requires source credit, reasonable request spacing and caching. MangaDex requires API credit and has additional restrictions if chapter content is distributed.")
                }
                SettingsGroup("COPYRIGHT & REPORTS") {
                    LegalText("If you believe content shown in the app infringes your rights, contact rykocollection@gmail.com with the work/title, exact screen or URL, the material concerned, proof of your authority to act and the action requested. This is a contact route, not a promise that every request is valid or that removal is automatic.")
                }
            }
            SettingsLegalPage.PRIVACY -> {
                SettingsGroup("INFORMATION STORED ON YOUR DEVICE") {
                    LegalText("The app stores preferences such as the selected catalogue provider and reminder settings, local library state, notification history and cached catalogue/news responses. Poster and banner images may be cached by the image loader. You can clear catalogue and image caches from Settings; clearing cache does not delete your saved library.")
                    LegalText("When you connect AniList, the app stores an authentication token for API access and sends authenticated requests to AniList when you use list and sync features. AniList controls the information on its service under its own privacy policy.")
                }
                SettingsGroup("NETWORK & ACCOUNT DATA") {
                    LegalText("Browsing sends search terms, media IDs and ordinary network request information to the selected catalogue provider or the relevant metadata service. Newsroom requests go to the RykoCollection feed service; opening a story takes you to the publisher's website. Providers and hosting services may process request metadata such as IP address, timestamps and requested endpoints under their own policies.")
                    LegalText("If you create or use a RykoCollection account, profile features can send profile fields such as username, display name, bio, avatar URL and public/private visibility to the configured backend. A public profile and activity may be visible to other users. Sign-in credentials are handled by the configured authentication provider; they are not intended to be displayed on your public profile.")
                    LegalText("If you use AniList sync, list entries and changes you request may be sent to AniList. Review AniList's privacy and account settings for how that service stores and displays your list.")
                }
                SettingsGroup("CONTROL, RETENTION & REQUESTS") {
                    LegalText("Local preferences and caches remain on the device until cleared or app data is removed. Notification permissions can be changed in Android settings. Server-side account/profile retention and deletion depend on the configured RykoCollection backend; a complete retention schedule and self-service account-deletion flow have not been verified in this app build.")
                    LegalText("For a privacy question or a request about a RykoCollection profile, contact rykocollection@gmail.com and include the account username. Do not send passwords, access tokens or other secret credentials by email.")
                    LegalText("This is a current implementation summary, not a complete jurisdiction-specific privacy policy. The operator must confirm all backend logs, backups, processors, retention periods and deletion procedures before publishing a store-compliant privacy policy.")
                }
            }
            SettingsLegalPage.LEGAL -> {
                SettingsGroup("INDEPENDENCE & TRADEMARKS") {
                    LegalText("AniList, MyAnimeList, Jikan, Tenrai, Kitsu, MangaUpdates, MangaDex, YouTube and all publisher, studio, author and platform names/logos belong to their respective owners. Their appearance in RykoCollection identifies a source or destination only and does not imply affiliation, sponsorship or endorsement.")
                }
                SettingsGroup("RIGHTS-HOLDER CONTACT") {
                    LegalText("For a copyright, trademark, privacy or data-correction notice, email rykocollection@gmail.com. Include your name and contact details, the work or right involved, the exact title/screen/URL, the material you are reporting, your authority to act and the specific correction or removal requested. Please do not include passwords or access tokens.")
                }
                SettingsGroup("KNOWN COMPLIANCE ITEMS") {
                    LegalText("AniList: resolve the API terms restriction on competing tracker services before public distribution of the AniList-powered tracking/sync features.")
                    LegalText("MangaUpdates: keep its source credit visible and retain request spacing and caching. The current chapter metadata cache is six hours.")
                    LegalText("MangaDex: credit the API and keep the app free of ads and paid access while using it. The current integration is metadata-only; if chapter reading is introduced, also handle scanlation-group attribution and removal requests.")
                    LegalText("Tenrai/Jikan: respect published API limits, do not imply MyAnimeList affiliation, and remember that API access does not grant rights to third-party catalogue assets.")
                    LegalText("NewPipe Extractor: the app includes a GPL-3.0-or-later library. Review the corresponding-source and notice obligations before distributing the APK.")
                }
                SettingsGroup("IMPORTANT") {
                    LegalText("This page is a transparency notice, not legal advice or a legal opinion that every integration is authorized. Provider terms and rights can change. Obtain a qualified legal review and written permissions where required before commercial or public distribution.")
                }
            }
            SettingsLegalPage.OPEN_SOURCE -> {
                SettingsGroup("VIDEO EXTRACTION") {
                    LegalText("NewPipe Extractor v0.27.1 is included as a direct dependency. Its upstream project is licensed under GNU GPL version 3 or later. This is a copyleft licence; distributing an app that links it may create source-code, licence-copy and corresponding-source obligations. Have the exact distribution model reviewed and publish all required source and notices before release.")
                    LegalLink("NewPipe Extractor source repository", "TeamNewPipe / NewPipeExtractor", "https://github.com/TeamNewPipe/NewPipeExtractor", onOpenLink)
                    LegalLink("GNU GPL version 3", "Full licence text", "https://www.gnu.org/licenses/gpl-3.0.html", onOpenLink)
                }
                SettingsGroup("OTHER DIRECT LIBRARIES") {
                    LegalText("The Android app also uses AndroidX / Jetpack Compose, Kotlin and kotlinx.serialization, Ktor, Coil, Haze, Supabase Kotlin SDK, Room, WorkManager and Google Play Services. Review the licence and notice files distributed with each exact dependency version.")
                    LegalLink("Apache License 2.0", "Used by many Android and networking libraries; verify each dependency individually", "https://www.apache.org/licenses/LICENSE-2.0", onOpenLink)
                    LegalLink("AndroidX / Jetpack Compose", "Android developer documentation", "https://developer.android.com/jetpack/compose", onOpenLink)
                    LegalLink("Ktor", "Networking library", "https://ktor.io/", onOpenLink)
                    LegalLink("Coil", "Image loading library", "https://coil-kt.github.io/coil/", onOpenLink)
                    LegalLink("Supabase Kotlin", "Backend client SDK", "https://github.com/supabase-community/supabase-kt", onOpenLink)
                }
                SettingsGroup("RELEASE CHECKLIST") {
                    LegalText("This is not a complete software bill of materials. Before publishing, generate a licence report from the resolved Gradle dependency graph, include required copyright and licence texts in the APK or a linked notices page, and verify NewPipe Extractor's GPL obligations for the exact app distribution.")
                }
            }
        }
        Text(
            "RykoCollection · Third-party names and content remain with their respective owners.",
            color = SettingsMuted, fontSize = 10.sp, lineHeight = 15.sp,
            modifier = Modifier.padding(bottom = 18.dp)
        )
    }
}

@Composable
private fun LegalText(value: String) {
    Text(value, color = SettingsMuted, fontSize = 11.sp, lineHeight = 17.sp)
}

@Composable
private fun LegalLink(
    title: String,
    subtitle: String,
    url: String,
    onOpenLink: (String) -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .background(Color.White.copy(alpha = 0.035f), RoundedCornerShape(13.dp))
            .clickable { onOpenLink(url) }
            .padding(11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = RykoBrand.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = SettingsMuted, fontSize = 10.sp, lineHeight = 14.sp)
        }
        Text("↗", color = SettingsAccent, fontSize = 17.sp)
    }
}
