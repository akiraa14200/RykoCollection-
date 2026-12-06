package com.rykocollection.app.ui

import com.rykocollection.app.ui.theme.RykoBrand

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Divider
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import android.content.Intent
import android.content.Context
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.rykocollection.app.data.AppDataCache
import com.rykocollection.app.data.AniListAiring
import com.rykocollection.app.data.AiringFollowStore
import com.rykocollection.app.data.AiringReminderScheduler
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import android.net.Uri
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import com.rykocollection.app.data.AniListMedia
import com.rykocollection.app.data.AniListTitle
import com.rykocollection.app.data.AniListCover
import com.rykocollection.app.data.AniListDetail
import com.rykocollection.app.data.AniListRepository
import com.rykocollection.app.data.CatalogueProvider
import com.rykocollection.app.data.CatalogueProviderRepository
import com.rykocollection.app.data.CatalogueProviderStore
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.coroutineScope

private enum class MainTab(val label: String) { HOME("Home"), BROWSE("Browse"), VIDEO("Video"), LIBRARY("Library"), ACCOUNT("Account") }

private data class HomeSnapshot(
    val categories: Map<String, List<AniListMedia>>,
    val featured: List<AniListMedia>,
    val savedAt: Long
)

private object HomeMemoryCache {
    private val snapshots = mutableMapOf<String, HomeSnapshot>()
    private const val MAX_AGE_MS = 24 * 60 * 60 * 1000L

    @Synchronized
    fun get(key: String): HomeSnapshot? {
        val snapshot = snapshots[key] ?: return null
        return snapshot.takeIf { System.currentTimeMillis() - it.savedAt < MAX_AGE_MS }
    }

    @Synchronized
    fun put(key: String, categories: Map<String, List<AniListMedia>>, featured: List<AniListMedia>) {
        snapshots[key] = HomeSnapshot(categories, featured, System.currentTimeMillis())
    }

    @Synchronized
    fun clear() {
        snapshots.clear()
    }
}
private enum class ExtraPage(val label: String) { TRENDING("Ryko Top Trending"), NEWS("Newsroom"), SETTINGS("Settings"), NOTIFICATIONS("Notifications") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RykoApp(initialMediaId: Int? = null, onNotificationHandled: () -> Unit = {}) {
    val context = LocalContext.current
    val visitedTabs = remember { androidx.compose.runtime.mutableStateListOf(MainTab.HOME) }
    var tab by remember { mutableStateOf(MainTab.HOME) }
    var extraPage by remember { mutableStateOf<ExtraPage?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var mangaMode by remember { mutableStateOf(false) }
    var catalogueProvider by remember { mutableStateOf(CatalogueProviderStore.get(context)) }
    var selectedEntry by remember { mutableStateOf<Int?>(null) }
    var selectedEntryProvider by remember { mutableStateOf("AniList") }
    var showExitDialog by remember { mutableStateOf(false) }
    var libraryRefreshToken by remember { mutableStateOf(0) }
    var homeRefreshToken by remember { mutableStateOf(0) }

    LaunchedEffect(initialMediaId) {
        if (initialMediaId != null && initialMediaId > 0) {
            selectedEntry = initialMediaId
            extraPage = null
            selectedEntryProvider = "AniList"
            onNotificationHandled()
        }
    }

    val homeActive = tab == MainTab.HOME && selectedEntry == null && extraPage == null
    val browseActive = tab == MainTab.BROWSE && selectedEntry == null && extraPage == null
    val videoActive = tab == MainTab.VIDEO && selectedEntry == null && extraPage == null
    val libraryActive = tab == MainTab.LIBRARY && selectedEntry == null && extraPage == null
    val accountActive = tab == MainTab.ACCOUNT && selectedEntry == null && extraPage == null

    BackHandler {
        when {
            selectedEntry != null -> selectedEntry = null
            extraPage != null -> extraPage = null
            tab != MainTab.HOME -> tab = MainTab.HOME
            else -> showExitDialog = true
        }
    }

    val hazeState = rememberHazeState()
    val browseHazeState = rememberHazeState()
    val videoHazeState = rememberHazeState()
    CompositionLocalProvider(LocalRykoHazeState provides hazeState) {
    Scaffold(
        modifier = Modifier,
        contentWindowInsets = WindowInsets(0),
        topBar = {},
        containerColor = RykoBrand.Background
    ) { inner ->
        Box(Modifier.padding(inner).fillMaxSize().background(RykoBrand.BackgroundBrush)) {


            // Keep visited tabs composed while hidden so their data and scroll state survive tab changes.
            if (visitedTabs.contains(MainTab.HOME)) {
                Box(Modifier.fillMaxSize().rykoPageTransition(homeActive).zIndex(if (homeActive) 1f else -1f).then(if (homeActive) Modifier else Modifier.offset(x = 10000.dp))) {
                    CompositionLocalProvider(LocalRykoHazeState provides null) {
                        Box(Modifier.fillMaxSize()) { NativeHome(mangaMode, catalogueProvider, hazeState, isActive = homeActive, refreshToken = homeRefreshToken, onEntry = { id, provider -> selectedEntry = id; selectedEntryProvider = provider }, onDiscover = { tab = MainTab.BROWSE; if (!visitedTabs.contains(MainTab.BROWSE)) visitedTabs.add(MainTab.BROWSE) }, onLibrary = { tab = MainTab.LIBRARY; if (!visitedTabs.contains(MainTab.LIBRARY)) visitedTabs.add(MainTab.LIBRARY); libraryRefreshToken++ }) }
                    }
                }
            }
            if (visitedTabs.contains(MainTab.BROWSE)) {
                Box(Modifier.fillMaxSize().rykoPageTransition(browseActive).zIndex(if (browseActive) 1f else -1f).then(if (browseActive) Modifier else Modifier.offset(x = 10000.dp))) {
                    CompositionLocalProvider(LocalRykoHazeState provides if (browseActive) browseHazeState else null) {
                        Box(Modifier.fillMaxSize()) { BrowsePage(mangaMode, catalogueProvider, isActive = browseActive, onEntry = { id, provider -> selectedEntry = id; selectedEntryProvider = provider }) }
                    }
                }
            }
            if (visitedTabs.contains(MainTab.VIDEO)) {
                Box(Modifier.fillMaxSize().rykoPageTransition(videoActive).zIndex(if (videoActive) 1f else -1f).then(if (videoActive) Modifier else Modifier.offset(x = 10000.dp))) {
                    CompositionLocalProvider(LocalRykoHazeState provides if (videoActive) videoHazeState else null) {
                        NativeRykoTube(isActive = videoActive)
                    }
                }
            }
            if (visitedTabs.contains(MainTab.LIBRARY)) {
                Box(Modifier.fillMaxSize().rykoPageTransition(libraryActive).zIndex(if (libraryActive) 1f else -1f).then(if (libraryActive) Modifier else Modifier.offset(x = 10000.dp))) {
                    CompositionLocalProvider(LocalRykoHazeState provides if (libraryActive) hazeState else null) {
                    Column(Modifier.fillMaxSize()) { Spacer(Modifier.height(84.dp)); NativeLibraryPage(refreshToken = libraryRefreshToken, isActive = libraryActive, hazeState = if (libraryActive) hazeState else null, onOpenEntry = { entry -> selectedEntry = entry.id; selectedEntryProvider = entry.provider; mangaMode = entry.type == "Manga" }) }
                    }
                }
            }
            if (visitedTabs.contains(MainTab.ACCOUNT)) {
                Box(Modifier.fillMaxSize().then(if (accountActive) Modifier.hazeSource(hazeState) else Modifier).rykoPageTransition(accountActive).zIndex(if (accountActive) 1f else -1f).then(if (accountActive) Modifier else Modifier.offset(x = 10000.dp))) {
                    CompositionLocalProvider(LocalRykoHazeState provides if (accountActive) hazeState else null) {
                    Column(Modifier.fillMaxSize()) { Spacer(Modifier.height(109.dp)); NativeAccountPage(isActive = accountActive) { id, isManga -> selectedEntry = id; selectedEntryProvider = "AniList"; mangaMode = isManga } }
                    }
                }
            }

            androidx.compose.animation.AnimatedContent(
                targetState = selectedEntry to extraPage,
                transitionSpec = {
                    androidx.compose.animation.fadeIn(tween(240, easing = FastOutSlowInEasing)) +
                        androidx.compose.animation.slideInHorizontally(tween(240)) { it / 16 } togetherWith
                        androidx.compose.animation.fadeOut(tween(160))
                },
                label = "rykoPageNavigation"
            ) { state ->
                val (entryId, page) = state
                when {
                    entryId != null -> Box(Modifier.fillMaxSize().hazeSource(hazeState)) {
                        Column(Modifier.fillMaxSize()) {
                            Spacer(Modifier.height(109.dp))
                            EntryDetails(entryId, mangaMode, selectedEntryProvider) {
                                selectedEntry = null
                                tab = MainTab.ACCOUNT
                                if (!visitedTabs.contains(MainTab.ACCOUNT)) visitedTabs.add(MainTab.ACCOUNT)
                            }
                        }
                    }
                    page == ExtraPage.TRENDING -> Box(Modifier.fillMaxSize().hazeSource(hazeState)) {
                        Column(Modifier.fillMaxSize()) { Spacer(Modifier.height(109.dp)); NativeRankingPage() }
                    }
                    page == ExtraPage.NEWS -> Box(Modifier.fillMaxSize().hazeSource(hazeState)) {
                        Column(Modifier.fillMaxSize()) { Spacer(Modifier.height(109.dp)); NativeNewsroomPage() }
                    }
                    page == ExtraPage.SETTINGS -> Box(Modifier.fillMaxSize().hazeSource(hazeState)) {
                        Column(Modifier.fillMaxSize()) { Spacer(Modifier.height(109.dp)); CatalogueSettingsPage(onProviderChanged = { catalogueProvider = it }, onCatalogueCacheCleared = { HomeMemoryCache.clear(); homeRefreshToken++ }) }
                    }
                    page == ExtraPage.NOTIFICATIONS -> Box(Modifier.fillMaxSize().hazeSource(hazeState)) {
                        Column(Modifier.fillMaxSize()) {
                            Spacer(Modifier.height(109.dp))
                            NotificationCenterPage(onOpenAnime = { id ->
                                selectedEntryProvider = "AniList"
                                selectedEntry = id
                                extraPage = null
                            })
                        }
                    }
                    else -> Unit
                }
            }

            if (selectedEntry != null || (tab != MainTab.VIDEO && tab != MainTab.BROWSE)) {
                CompositionLocalProvider(LocalRykoHazeState provides hazeState) {
                Row(
                        modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                            .statusBarsPadding().padding(horizontal = 12.dp, vertical = 7.dp)
                            .rykoGlass(22.dp, RykoBrand.Surface, 0.42f, showBorder = false)
                            .zIndex(30f)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (selectedEntry != null) {
                            IconButton(onClick = { selectedEntry = null }) {
                                Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = RykoBrand.TextPrimary)
                            }
                        }
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            if (tab == MainTab.LIBRARY && selectedEntry == null && extraPage == null) {
                                Text("Library", color = RykoBrand.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            } else {
                                Box(Modifier.size(29.dp).clip(RoundedCornerShape(9.dp)).background(RykoBrand.Primary), contentAlignment = Alignment.Center) {
                                    Text("リ", color = RykoBrand.OnPrimary, fontWeight = FontWeight.Black, fontSize = 18.sp)
                                }
                                Spacer(Modifier.width(9.dp))
                                Text("RYKOCOLLECTION", color = RykoBrand.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.7.sp)
                            }
                        }
                        IconButton(onClick = { selectedEntry = null; extraPage = ExtraPage.NOTIFICATIONS }) {
                            Icon(Icons.Default.Notifications, contentDescription = "Notifications", tint = RykoBrand.TextPrimary)
                        }
                        if (tab != MainTab.LIBRARY) {
                            IconButton(onClick = { selectedEntry = null; tab = MainTab.BROWSE; extraPage = null }) {
                                Icon(Icons.Default.Search, contentDescription = "Search", tint = RykoBrand.TextPrimary)
                            }
                        }
                        Box {
                            IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.Menu, contentDescription = "Ryko menu", tint = RykoBrand.TextPrimary) }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, modifier = Modifier.rykoGlass(22.dp, RykoBrand.SurfaceRaised, 0.46f, 30.dp), shape = RoundedCornerShape(22.dp), containerColor = Color.Transparent, tonalElevation = 0.dp, shadowElevation = 0.dp) {
                                DropdownMenuItem(text = { Text(if (mangaMode) "Switch to Anime" else "Switch to Manga") }, onClick = { mangaMode = !mangaMode; menuOpen = false; selectedEntry = null })
                                DropdownMenuItem(text = { Text("Ryko Top Trending") }, onClick = { extraPage = ExtraPage.TRENDING; selectedEntry = null; menuOpen = false })
                                DropdownMenuItem(text = { Text("Newsroom") }, onClick = { extraPage = ExtraPage.NEWS; selectedEntry = null; menuOpen = false })
                                DropdownMenuItem(text = { Text("Notifications") }, onClick = { extraPage = ExtraPage.NOTIFICATIONS; selectedEntry = null; menuOpen = false })
                                DropdownMenuItem(text = { Text("Settings") }, onClick = { extraPage = ExtraPage.SETTINGS; selectedEntry = null; menuOpen = false })
                            }
                        }
                    }
                }
            }


            // Draw last so it floats above every page instead of being covered by page content.
            CompositionLocalProvider(LocalRykoHazeState provides when (tab) {
                    MainTab.BROWSE -> browseHazeState
                    MainTab.VIDEO -> videoHazeState
                    MainTab.HOME -> hazeState
                    else -> hazeState
                }) {
                RykoBottomNavigation(
                    selectedTab = tab,
                    visible = selectedEntry == null && extraPage == null,
                    onSelect = { item ->
                        tab = item
                        if (!visitedTabs.contains(item)) visitedTabs.add(item)
                        if (item == MainTab.LIBRARY) libraryRefreshToken++
                        extraPage = null
                        selectedEntry = null
                    },
                    modifier = Modifier.align(Alignment.BottomCenter).zIndex(20f)
                )
            }
        }
        if (showExitDialog) {
            AlertDialog(
                onDismissRequest = { showExitDialog = false },
                title = { Text("Exit RykoCollection?") },
                text = { Text("Are you sure you want to close the app?") },
                confirmButton = { TextButton(onClick = { showExitDialog = false; (context as? Activity)?.finish() }) { Text("Exit") } },
                dismissButton = { TextButton(onClick = { showExitDialog = false }) { Text("Stay") } }
            )
        }
    }
}
}


@Composable
private fun Modifier.rykoPageTransition(visible: Boolean): Modifier {
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "rykoPageAlpha"
    )
    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.985f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        label = "rykoPageScale"
    )
    val slide by animateFloatAsState(
        targetValue = if (visible) 0f else 14f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        label = "rykoPageSlide"
    )
    return this.graphicsLayer {
        this.alpha = alpha
        scaleX = scale
        scaleY = scale
        translationX = slide
    }
}

@Composable
private fun RykoBottomNavigation(
    selectedTab: MainTab,
    visible: Boolean,
    onSelect: (MainTab) -> Unit,
    modifier: Modifier = Modifier
) {
    if (!visible) return
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .navigationBarsPadding()
            // Match the character detail dialog's exact shared frosted-glass treatment.
            .rykoGlass(22.dp, Color(0xF01A1A1D), 0.42f, showBorder = false)
            .padding(horizontal = 7.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically
    ) {
        MainTab.entries.forEach { item ->
            val icon = when (item) {
                MainTab.HOME -> Icons.Default.Home
                MainTab.BROWSE -> Icons.Default.Explore
                MainTab.VIDEO -> Icons.Default.PlayCircle
                MainTab.LIBRARY -> Icons.Default.BookmarkBorder
                MainTab.ACCOUNT -> Icons.Default.Person
            }
            val selected = selectedTab == item
            val indicatorColor by animateColorAsState(
                targetValue = if (selected) RykoBrand.Primary.copy(alpha = 0.16f) else Color.Transparent,
                animationSpec = tween(190, easing = FastOutSlowInEasing),
                label = "tabIndicatorColor"
            )
            val iconScale by animateFloatAsState(
                targetValue = if (selected) 1f else 0.94f,
                animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
                label = "tabIconScale"
            )
            Column(
                Modifier.weight(1f)
                    .clip(RoundedCornerShape(22.dp))
                    .rykoPressable { onSelect(item) }
                    .padding(vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Box(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(indicatorColor)
                        .padding(horizontal = 16.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = item.label,
                        tint = if (selected) RykoBrand.TextPrimary else RykoBrand.TextSecondary,
                        modifier = Modifier.size(23.dp).graphicsLayer { scaleX = iconScale; scaleY = iconScale })
                }
                Text(item.label, color = if (selected) RykoBrand.TextPrimary else RykoBrand.TextSecondary,
                    fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun NativeHome(
    mangaMode: Boolean,
    catalogueProvider: CatalogueProvider,
    hazeState: HazeState,
    isActive: Boolean = true,
    refreshToken: Int = 0,
    onEntry: (Int, String) -> Unit,
    onDiscover: () -> Unit,
    onLibrary: () -> Unit
) {
    var categoryLists by remember(mangaMode, catalogueProvider) { mutableStateOf<Map<String, List<AniListMedia>>>(emptyMap()) }
    var featured by remember(mangaMode, catalogueProvider) { mutableStateOf<List<AniListMedia>>(emptyList()) }
    var videos by remember(mangaMode, catalogueProvider) { mutableStateOf<List<AniListMedia>>(emptyList()) }
    var loading by remember(mangaMode, catalogueProvider) { mutableStateOf(true) }
    var secondaryLoading by remember(mangaMode, catalogueProvider) { mutableStateOf(true) }
    var error by remember(mangaMode, catalogueProvider) { mutableStateOf<String?>(null) }
    var shownCounts by remember(mangaMode, catalogueProvider) { mutableStateOf(emptyMap<String, Int>()) }
    var refreshKey by remember(mangaMode, catalogueProvider) { mutableStateOf(0) }
    val context = LocalContext.current
    val categories = listOf("Trending", "Popular", "Weekly Releases", "New Releases", "Upcoming")
    var airingSchedule by remember(mangaMode, catalogueProvider) { mutableStateOf<List<AniListAiring>>(emptyList()) }
    var airingLoading by remember(mangaMode, catalogueProvider) { mutableStateOf(false) }
    var airingError by remember(mangaMode, catalogueProvider) { mutableStateOf<String?>(null) }
    var airingLoadedAt by remember(mangaMode, catalogueProvider) { mutableStateOf(0L) }
    var followedMediaIds by remember(context) { mutableStateOf(AiringFollowStore.followedIds(context)) }
    var reminderKeys by remember(context) { mutableStateOf(AiringReminderScheduler.scheduledKeys(context)) }
    var showHomeCustomize by remember { mutableStateOf(false) }
    val homeSectionOptions = listOf("Featured", "Continue", "Trending", "Popular", "Schedule", "Top 10", "New Releases", "Upcoming", "Trailers")
    val homeSectionPrefs = remember(context, mangaMode) {
        context.getSharedPreferences("ryko_home_dashboard_${if (mangaMode) "manga" else "anime"}", Context.MODE_PRIVATE)
    }
    val homeSections = remember(homeSectionPrefs) {
        androidx.compose.runtime.mutableStateMapOf<String, Boolean>().apply {
            homeSectionOptions.forEach { put(it, homeSectionPrefs.getBoolean(it, true)) }
        }
    }

    LaunchedEffect(isActive, mangaMode, catalogueProvider, airingLoadedAt) {
        if (!isActive || mangaMode || catalogueProvider != CatalogueProvider.ANILIST) return@LaunchedEffect
        if (airingLoadedAt > 0L) {
            val refreshIn = (5 * 60 * 1000L - (System.currentTimeMillis() - airingLoadedAt)).coerceAtLeast(0L)
            if (refreshIn > 0L) kotlinx.coroutines.delay(refreshIn)
            airingLoadedAt = 0L
            return@LaunchedEffect
        }
        airingLoading = true
        airingError = null
        val zone = ZoneId.systemDefault()
        val from = LocalDate.now(zone).atStartOfDay(zone).toEpochSecond()
        val until = LocalDate.now(zone).plusDays(7).atStartOfDay(zone).toEpochSecond()
        val repository = AniListRepository()
        try {
            val fetched = buildList {
                for (page in 1..5) {
                    val batch = repository.airingSchedule(from, until, page)
                    addAll(batch)
                    if (batch.size < 50) break
                }
            }
            airingSchedule = fetched.distinctBy { "${it.media.id}:${it.episode}:${it.airingAt}" }
                .sortedBy { it.airingAt }
            airingLoadedAt = System.currentTimeMillis()
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            airingError = t.message ?: "The airing schedule couldn't be loaded."
        } finally {
            repository.close()
            airingLoading = false
        }
    }

    val homeCacheKey = "${catalogueProvider.name}_${if (mangaMode) "manga" else "anime"}"
    LaunchedEffect(mangaMode, catalogueProvider, refreshKey, refreshToken) {
        val cached = HomeMemoryCache.get(homeCacheKey)
        if (cached != null) {
            // Stale-while-revalidate: keep the last page visible while refreshing.
            categoryLists = cached.categories
            featured = cached.featured
            shownCounts = categories.associateWith { 6 }
            loading = false
            secondaryLoading = cached.categories.containsKey("New Releases").not()
        } else {
            categoryLists = emptyMap()
            featured = emptyList()
            loading = true
            secondaryLoading = true
        }
        error = null

        // First request is intentionally small: paint the visible rows and metadata first.
        val catalogue = if (catalogueProvider == CatalogueProvider.ANILIST) null
            else CatalogueProviderRepository(catalogueProvider)
        val extras = if (catalogueProvider == CatalogueProvider.ANILIST) AniListRepository() else null
        try {
            if (extras != null) {
                val primary = extras.homeDiscoveryPrimary(mangaMode)
                categoryLists = categoryLists + primary
                featured = primary["Trending"].orEmpty().take(5)
                shownCounts = categories.associateWith { 6 }
                loading = false
                if (cached == null) HomeMemoryCache.put(homeCacheKey, primary, featured)

                // Secondary rows are fetched only after the first visible cards are ready.
                try {
                    val secondary = extras.homeDiscoverySecondary(mangaMode)
                    categoryLists = categoryLists + secondary
                    secondaryLoading = false
                    HomeMemoryCache.put(homeCacheKey, categoryLists, featured)
                } catch (secondaryError: Throwable) {
                    if (secondaryError is kotlinx.coroutines.CancellationException) throw secondaryError
                    secondaryLoading = false
                    error = secondaryError.message ?: "Some Home sections could not be refreshed."
                }
            } else {
                val primary = coroutineScope {
                    val trendingTask = async { catalogue!!.trendingMedia(mangaMode) }
                    val popularTask = async { catalogue!!.popularRecommendations(mangaMode) }
                    trendingTask.await() to popularTask.await()
                }
                val trending = primary.first
                val popular = primary.second
                val firstSections = mapOf(
                    "Trending" to trending.distinctBy { it.id },
                    "Popular" to popular.distinctBy { it.id }
                )
                categoryLists = categoryLists + firstSections
                featured = trending.take(5)
                shownCounts = categories.associateWith { 6 }
                loading = false
                if (cached == null) HomeMemoryCache.put(homeCacheKey, firstSections, featured)

                val combined = (trending + popular).distinctBy { it.id }
                val weekly = combined.filter {
                    it.status.equals("RELEASING", true) || it.status.equals("PUBLISHING", true)
                }
                val newReleases = combined.filter {
                    it.status.equals("RELEASING", true) || it.status.equals("FINISHED", true)
                }.sortedByDescending { it.seasonYear ?: 0 }
                val topRated = AniListRepository().let { rankingRepository ->
                    try { rankingRepository.topRated(mangaMode).take(10) }
                    finally { rankingRepository.close() }
                }
                val upcoming = combined.filter {
                    it.status.equals("NOT_YET_RELEASED", true) || it.status.equals("UPCOMING", true)
                }
                categoryLists = firstSections + mapOf(
                    "Weekly Releases" to weekly.distinctBy { it.id },
                    "New Releases" to newReleases.distinctBy { it.id },
                    "Top Rated" to topRated.distinctBy { it.id },
                    "Upcoming" to upcoming.distinctBy { it.id }
                )
                secondaryLoading = false
                HomeMemoryCache.put(homeCacheKey, categoryLists, featured)
            }

            if (categoryLists.values.all { it.isEmpty() }) {
                error = "The catalogue returned no titles. Check your connection or catalogue provider."
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            error = t.message ?: "Discovery catalogue could not be loaded."
            secondaryLoading = false
        } finally {
            loading = false
            catalogue?.close()
            extras?.close()
        }
    }

    val homeListState = rememberLazyListState()
    val topTenBringIntoViewRequester = remember { BringIntoViewRequester() }
    var videosRequested by remember(mangaMode, catalogueProvider) { mutableStateOf(false) }
    LaunchedEffect(homeListState, mangaMode, catalogueProvider, isActive) {
        if (!isActive || mangaMode || catalogueProvider != CatalogueProvider.ANILIST) return@LaunchedEffect
        if (!mangaMode && catalogueProvider == CatalogueProvider.ANILIST) {
            snapshotFlow {
                val layout = homeListState.layoutInfo
                layout.visibleItemsInfo.lastOrNull()?.index to layout.totalItemsCount
            }.collect { (lastVisible, totalItems) ->
                if (!videosRequested && lastVisible != null && totalItems > 0 && lastVisible >= totalItems - 2) {
                    videosRequested = true
                    val trailerRepository = AniListRepository()
                    try {
                        videos = trailerRepository.popularVideoTrailers()
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) {
                            videosRequested = false
                            throw t
                        }
                    } finally {
                        trailerRepository.close()
                    }
                }
            }
        }
    }

    // Observe Room-backed Library changes so Home reflects progress edits immediately.
    val libraryRevision = LibraryStore.revision.intValue
    val continueEntries = remember(libraryRevision, mangaMode) {
        val type = if (mangaMode) "Manga" else "Anime"
        val activeStatus = if (mangaMode) "Reading" else "Watching"
        LibraryStore.entries(context, type)
            .filter { it.provider.equals("AniList", true) && it.status.equals(activeStatus, true) && it.progress > 0 }
            .sortedByDescending { it.lastReadAt ?: it.updatedAt }
            .take(10)
    }
    val topTen = remember(categoryLists) {
        categoryLists["Top Rated"].orEmpty().asSequence()
            .filter { (it.averageScore ?: 0) > 0 }
            .take(10).toList()
    }
    val slides = featured.take(5)
    val homeScope = rememberCoroutineScope()
    val initialHomeLoading = loading && categoryLists.isEmpty() && featured.isEmpty()
    val homeShimmerProgress = rememberHomeShimmerProgress(initialHomeLoading || secondaryLoading)
    LazyColumn(
        state = homeListState,
        modifier = Modifier.fillMaxSize().then(if (isActive) Modifier.hazeSource(hazeState) else Modifier).background(
            RykoBrand.BackgroundBrush
        ),
        contentPadding = PaddingValues(top = 109.dp, bottom = 144.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        if (initialHomeLoading) {
            item(key = "home_initial_skeleton", contentType = "home-initial-skeleton") {
                HomeInitialSkeleton(homeShimmerProgress)
            }
        } else {
        if (homeSections["Featured"] != false && slides.isNotEmpty()) {
            item(key = "home_featured_carousel", contentType = "home-featured") {
                val pagerState = rememberPagerState(pageCount = { slides.size })
                LaunchedEffect(slides.size, mangaMode, catalogueProvider, isActive) {
                    if (!isActive || slides.size <= 1) return@LaunchedEffect
                    while (isActive) {
                        kotlinx.coroutines.delay(5200)
                        if (isActive) pagerState.animateScrollToPage((pagerState.currentPage + 1) % slides.size)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HorizontalPager(state = pagerState, contentPadding = PaddingValues(horizontal = 14.dp), pageSpacing = 12.dp, modifier = Modifier.fillMaxWidth()) { page ->
                        val media = slides[page]
                        Card(
                            Modifier.fillMaxWidth().height(286.dp).rykoGlass(24.dp, Color(0xD91B2228), 0.38f)
                                .clip(RoundedCornerShape(24.dp)).clickable { onEntry(media.id, catalogueProvider.label) },
                            shape = RoundedCornerShape(24.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xB31B2228))
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                AsyncImage(media.bannerImage ?: media.coverImage?.imageUrl, media.title.display, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x10060A0E), Color(0x2A060A0E), Color(0xF5080B10)))))
                                Row(Modifier.align(Alignment.TopStart).padding(13.dp).clip(RoundedCornerShape(30.dp)).background(Color(0xD9142025))
                                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(30.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(6.dp).clip(CircleShape).background(RykoBrand.Primary))
                                    Spacer(Modifier.width(6.dp))
                                    Text("RYKO SPOTLIGHT", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.1.sp)
                                }
                                Text("${(page + 1).toString().padStart(2, '0')} / ${slides.size.toString().padStart(2, '0')}",
                                    Modifier.align(Alignment.TopEnd).padding(14.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xB910151B)).padding(horizontal = 9.dp, vertical = 6.dp),
                                    color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 17.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(listOfNotNull(media.format?.replace("_", " "), media.seasonYear?.toString(), media.averageScore?.let { "★ ${"%.1f".format(it / 10.0)}" }).joinToString("  ·  "),
                                        color = RykoBrand.Primary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    Text(media.title.display, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 27.sp)
                                    Text(media.description?.replace(Regex("<[^>]*>"), "")?.replace("&mdash;", "—").orEmpty().ifBlank { "A standout story selected for your next watch or read." },
                                        color = RykoBrand.TextPrimary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp)
                                    Text("EXPLORE TITLE  →", color = RykoBrand.Primary, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.1.sp)
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        repeat(slides.size) { index ->
                            Box(Modifier.padding(horizontal = 3.dp).size(if (pagerState.currentPage == index) 20.dp else 6.dp, 6.dp)
                                .clip(RoundedCornerShape(50)).background(if (pagerState.currentPage == index) RykoBrand.Primary else RykoBrand.Border))
                        }
                    }
                }
            }
        }

        item(key = "home_quick_actions", contentType = "home-quick-actions") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                item(key = "quick_continue", contentType = "home-quick-action") {
                    HomeQuickAction("Continue", Icons.Default.PlayCircle) { onLibrary() }
                }
                item(key = "quick_schedule", contentType = "home-quick-action") {
                    HomeQuickAction("Schedule", Icons.Default.Tune) {
                        homeScope.launch { homeListState.animateScrollToItem(4 + (if (slides.isNotEmpty() || loading) 1 else 0) + (if (continueEntries.isNotEmpty()) 1 else 0)) }
                    }
                }
                item(key = "quick_top_ten", contentType = "home-quick-action") {
                    HomeQuickAction("Top 10", Icons.Default.EmojiEvents) {
                        homeScope.launch { topTenBringIntoViewRequester.bringIntoView() }
                    }
                }
                item(key = "quick_random", contentType = "home-quick-action") {
                    HomeQuickAction("Random", Icons.Default.Explore) {
                        val pool = categoryLists.values.flatten().distinctBy { it.id }
                        pool.randomOrNull()?.let { onEntry(it.id, catalogueProvider.label) }
                    }
                }
                item(key = "quick_customize", contentType = "home-quick-action") {
                    HomeQuickAction("Customize", Icons.Default.Tune) { showHomeCustomize = true }
                }
            }
        }

        if (homeSections["Continue"] != false && continueEntries.isNotEmpty()) {
            item(key = "home_continue_header", contentType = "home-section-header") {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    HomeSectionTitle(if (mangaMode) "Continue Reading" else "Continue Watching", "YOUR ANILIST PROGRESS")
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(continueEntries, key = { "home-continue-${it.type}-${it.providerId}" }, contentType = { "home-continue-card" }) { entry ->
                            HomeContinueCard(entry) { onEntry(entry.providerId.toIntOrNull() ?: entry.id, entry.provider) }
                        }
                    }
                }
            }
        }

        categories.filter { (it == "Trending" || it == "Popular") && homeSections[it] != false }.forEach { category ->
            val genreItems = categoryLists[category].orEmpty()
            val shown = genreItems.take(shownCounts[category] ?: 6)
            item(key = "section_${category}_header", contentType = "home-section-header") {
                Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    HomeSectionTitle(category, "${genreItems.size} TITLES")
                    if (category == "New Releases") {
                        val featuredRelease = shown.firstOrNull()
                        if (featuredRelease != null) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                                HomePortraitCard(featuredRelease, Modifier.weight(1.08f)) { onEntry(featuredRelease.id, catalogueProvider.label) }
                                Column(Modifier.weight(0.92f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    val next = categoryLists["Weekly Releases"].orEmpty().firstOrNull()
                                    HomeInfoTile("COUNTDOWN", next?.title?.display ?: "Weekly schedule", "Check upcoming episodes", Icons.Default.Tune, Modifier.weight(1f))
                                    HomeInfoTile("DISCOVER", "Explore catalogue", "Find your next series", Icons.Default.Explore, Modifier.weight(1f), onDiscover)
                                }
                            }
                        }
                    }
                }
            }
            val gridItems = if (category == "New Releases" && shown.isNotEmpty()) shown.drop(1) else shown
            // A single horizontal rail keeps each category compact and avoids
            // composing two tall nested lists for every Home section.
            if (gridItems.isNotEmpty()) {
                item(key = "section_${category}_horizontal_rail", contentType = "home-category-rail") {
                    val railState = rememberLazyListState()
                    LaunchedEffect(railState, gridItems.size, genreItems.size, shownCounts[category]) {
                        if (shown.size < genreItems.size) {
                            snapshotFlow {
                                val layout = railState.layoutInfo
                                val sentinel = layout.visibleItemsInfo.firstOrNull { it.index == gridItems.size }
                                val userScrolled = railState.firstVisibleItemIndex > 0 ||
                                    railState.firstVisibleItemScrollOffset > 0
                                userScrolled && sentinel != null &&
                                    sentinel.offset + sentinel.size <= layout.viewportEndOffset
                            }.collect { reachedEnd ->
                                if (reachedEnd) {
                                    val current = shownCounts[category] ?: 6
                                    if (current < genreItems.size) {
                                        shownCounts = shownCounts + (category to (current + 6).coerceAtMost(genreItems.size))
                                    }
                                }
                            }
                        }
                    }
                    LazyRow(
                        state = railState,
                        modifier = Modifier.fillMaxWidth().height(252.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        items(gridItems, key = { media -> "${category}_rail_${media.id}" }, contentType = { "home-media-card" }) { media ->
                            HomePortraitCard(media, Modifier.width(142.dp)) {
                                onEntry(media.id, catalogueProvider.label)
                            }
                        }
                        if (shown.size < genreItems.size) {
                            item(key = "section_${category}_horizontal_load_more", contentType = "home-load-more") {
                                Box(Modifier.width(72.dp).height(220.dp))
                            }
                        }
                    }
                }
            }
            if (genreItems.isEmpty()) {
                if (secondaryLoading) {
                    item(key = "section_${category}_skeletons", contentType = "home-skeleton-row") {
                        HomeSkeletonRows(homeShimmerProgress)
                    }
                } else {
                    item(key = "section_${category}_empty", contentType = "home-empty-state") {
                        Text("No titles are available in this category.",
                            color = RykoBrand.TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 18.dp).fillMaxWidth()
                                .background(RykoBrand.Card, RoundedCornerShape(16.dp)).padding(16.dp))
                    }
                }
            }
        }

        if (homeSections["Schedule"] != false) item(key = "home_weekly_airing_schedule", contentType = "home-airing-schedule") {
            AiringScheduleSection(
                schedule = airingSchedule,
                loading = airingLoading,
                error = airingError,
                mangaMode = mangaMode,
                provider = catalogueProvider,
                followedIds = followedMediaIds,
                reminderKeys = reminderKeys,
                onRefresh = {
                    airingLoadedAt = 0L
                    airingError = null
                },
                onFollow = { mediaId ->
                    AiringFollowStore.toggleFollow(context, mediaId)
                    followedMediaIds = AiringFollowStore.followedIds(context)
                },
                onReminder = { airing, enable ->
                    if (enable) AiringReminderScheduler.schedule(context, airing)
                    else AiringReminderScheduler.cancel(context, airing)
                    reminderKeys = AiringReminderScheduler.scheduledKeys(context)
                },
                onEntry = { id -> onEntry(id, "AniList") }
            )
        }

        if (homeSections["Top 10"] != false) item(key = "home_top_ten", contentType = "home-top-ten") {
            Column(
                modifier = Modifier.bringIntoViewRequester(topTenBringIntoViewRequester),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HomeSectionTitle("Top 10", "ANILIST COMMUNITY SCORES")
                if (topTen.isEmpty()) {
                    Text(
                        if (secondaryLoading) "Loading AniList rankings…" else "Rankings are unavailable right now.",
                        color = RykoBrand.TextSecondary, fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 18.dp)
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        topTen.forEachIndexed { index, media ->
                            HomeRankingRow(index + 1, media) {
                                onEntry(media.id, "AniList")
                            }
                        }
                    }
                }
            }
        }

        categories.filter { (it == "New Releases" || it == "Upcoming") && homeSections[it] != false }.forEach { category ->
            val genreItems = categoryLists[category].orEmpty()
            val shown = genreItems.take(shownCounts[category] ?: 6)
            item(key = "section_${category}_header", contentType = "home-section-header") {
                Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    HomeSectionTitle(category, "${genreItems.size} TITLES")
                    if (category == "New Releases") {
                        val featuredRelease = shown.firstOrNull()
                        if (featuredRelease != null) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                                HomePortraitCard(featuredRelease, Modifier.weight(1.08f)) { onEntry(featuredRelease.id, catalogueProvider.label) }
                                Column(Modifier.weight(0.92f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    val next = categoryLists["Weekly Releases"].orEmpty().firstOrNull()
                                    HomeInfoTile("COUNTDOWN", next?.title?.display ?: "Weekly schedule", "Check upcoming episodes", Icons.Default.Tune, Modifier.weight(1f))
                                    HomeInfoTile("DISCOVER", "Explore catalogue", "Find your next series", Icons.Default.Explore, Modifier.weight(1f), onDiscover)
                                }
                            }
                        }
                    }
                }
            }
            val gridItems = if (category == "New Releases" && shown.isNotEmpty()) shown.drop(1) else shown
            // A single horizontal rail keeps each category compact and avoids
            // composing two tall nested lists for every Home section.
            if (gridItems.isNotEmpty()) {
                item(key = "section_${category}_horizontal_rail", contentType = "home-category-rail") {
                    val railState = rememberLazyListState()
                    LaunchedEffect(railState, gridItems.size, genreItems.size, shownCounts[category]) {
                        if (shown.size < genreItems.size) {
                            snapshotFlow {
                                val layout = railState.layoutInfo
                                val sentinel = layout.visibleItemsInfo.firstOrNull { it.index == gridItems.size }
                                val userScrolled = railState.firstVisibleItemIndex > 0 ||
                                    railState.firstVisibleItemScrollOffset > 0
                                userScrolled && sentinel != null &&
                                    sentinel.offset + sentinel.size <= layout.viewportEndOffset
                            }.collect { reachedEnd ->
                                if (reachedEnd) {
                                    val current = shownCounts[category] ?: 6
                                    if (current < genreItems.size) {
                                        shownCounts = shownCounts + (category to (current + 6).coerceAtMost(genreItems.size))
                                    }
                                }
                            }
                        }
                    }
                    LazyRow(
                        state = railState,
                        modifier = Modifier.fillMaxWidth().height(252.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        items(gridItems, key = { media -> "${category}_rail_${media.id}" }, contentType = { "home-media-card" }) { media ->
                            HomePortraitCard(media, Modifier.width(142.dp)) {
                                onEntry(media.id, catalogueProvider.label)
                            }
                        }
                        if (shown.size < genreItems.size) {
                            item(key = "section_${category}_horizontal_load_more", contentType = "home-load-more") {
                                Box(Modifier.width(72.dp).height(220.dp))
                            }
                        }
                    }
                }
            }
            if (genreItems.isEmpty()) {
                if (loading) {
                    item(key = "section_${category}_skeletons", contentType = "home-skeleton-row") {
                        HomeSkeletonRows(homeShimmerProgress)
                    }
                } else {
                    item(key = "section_${category}_empty", contentType = "home-empty-state") {
                        Text("No titles are available in this category.",
                            color = RykoBrand.TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 18.dp).fillMaxWidth()
                                .background(RykoBrand.Card, RoundedCornerShape(16.dp)).padding(16.dp))
                    }
                }
            }
        }

        if (homeSections["Trailers"] != false && !mangaMode && videos.isNotEmpty()) {
            item(key = "home_trailers", contentType = "home-trailer-section") {
                Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    HomeSectionTitle("Watch trailers", "OFFICIAL YOUTUBE VIDEOS")
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(videos, key = { it.id }, contentType = { "home-trailer" }) { media ->
                            Column(Modifier.width(292.dp).clip(RoundedCornerShape(17.dp)).rykoGlass(17.dp, Color(0xFF182027), 0.3f)
                                .clickable {
                                    val trailerId = media.trailer?.id ?: return@clickable
                                    val intent = Intent(context, TubePlayerActivity::class.java).apply {
                                        putExtra(TubePlayerActivity.EXTRA_VIDEO_ID, trailerId)
                                        putExtra(TubePlayerActivity.EXTRA_TITLE, media.title.display + " — Official Trailer")
                                        putExtra(TubePlayerActivity.EXTRA_CREATOR, "Official trailer")
                                        putExtra(TubePlayerActivity.EXTRA_THUMB, media.trailer?.thumbnail ?: media.coverImage?.imageUrl.orEmpty())
                                    }
                                    context.startActivity(intent)
                                }.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp))) {
                                    AsyncImage(media.trailer?.thumbnail ?: media.bannerImage ?: media.coverImage?.imageUrl, media.title.display, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.12f)))
                                    Icon(Icons.Default.PlayCircle, contentDescription = "Play trailer", tint = Color.White, modifier = Modifier.align(Alignment.Center).size(48.dp))
                                }
                                Text(media.title.display, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("Official YouTube trailer", color = RykoBrand.Primary, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
        }

        error?.let { message -> item(key = "home_error", contentType = "home-error") { Text(message, color = Color(0xFFFF9C9C), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 18.dp)) } }
    }
    if (showHomeCustomize) {
        AlertDialog(
            onDismissRequest = { showHomeCustomize = false },
            title = { Text("Customize Home") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Choose which sections appear on this Home tab.", color = RykoBrand.TextSecondary, fontSize = 12.sp)
                    homeSectionOptions.forEach { section ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(section, modifier = Modifier.weight(1f), color = RykoBrand.TextPrimary, fontSize = 14.sp)
                            Checkbox(
                                checked = homeSections[section] != false,
                                onCheckedChange = { enabled ->
                                    homeSections[section] = enabled
                                    homeSectionPrefs.edit().putBoolean(section, enabled).apply()
                                }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showHomeCustomize = false }) { Text("Done", color = RykoBrand.Primary) }
            },
            containerColor = RykoBrand.Surface,
            titleContentColor = RykoBrand.TextPrimary,
            textContentColor = RykoBrand.TextPrimary
        )
    }
}

@Composable
private fun AiringScheduleSection(
    schedule: List<AniListAiring>,
    loading: Boolean,
    error: String?,
    mangaMode: Boolean,
    provider: CatalogueProvider,
    followedIds: Set<Int>,
    reminderKeys: Set<String>,
    onRefresh: () -> Unit,
    onFollow: (Int) -> Unit,
    onReminder: (AniListAiring, Boolean) -> Unit,
    onEntry: (Int) -> Unit
) {
    val context = LocalContext.current
    val zone = remember { ZoneId.systemDefault() }
    var today by remember { mutableStateOf(LocalDate.now(zone)) }
    var selectedDate by remember(today) { mutableStateOf(today) }
    var filter by remember { mutableStateOf("All") }
    var expandedPeriods by remember { mutableStateOf(setOf("Morning")) }
    var showAllPeriods by remember { mutableStateOf(emptySet<String>()) }
    var now by remember { mutableStateOf(System.currentTimeMillis() / 1000L) }
    var pendingReminder by remember { mutableStateOf<AniListAiring?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pending = pendingReminder
        if (granted && pending != null) onReminder(pending, true)
        pendingReminder = null
    }

    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(60_000L)
            now = System.currentTimeMillis() / 1000L
            val currentDate = LocalDate.now(zone)
            if (currentDate != today) {
                today = currentDate
                selectedDate = currentDate
            }
        }
    }

    val days = (0..6).map { today.plusDays(it.toLong()) }
    val dayEpisodes = remember(schedule, selectedDate, zone) {
        schedule.filter { Instant.ofEpochSecond(it.airingAt).atZone(zone).toLocalDate() == selectedDate }
            .sortedBy { it.airingAt }
    }
    val visibleEpisodes = remember(dayEpisodes, filter, followedIds, now) {
        when (filter) {
            "Following" -> dayEpisodes.filter { it.media.id in followedIds }
            "Airing soon" -> dayEpisodes.filter { it.airingAt >= now && it.airingAt <= now + 24 * 60 * 60 }
            else -> dayEpisodes
        }
    }
    val nextAiring = dayEpisodes.firstOrNull { it.airingAt > now }
    val dateFormatter = remember { DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Weekly Releases", color = RykoBrand.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("7-DAY ANIME AIRING SCHEDULE", color = RykoBrand.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            }
            if (selectedDate != today) {
                TextButton(onClick = { selectedDate = today }, contentPadding = PaddingValues(horizontal = 7.dp, vertical = 4.dp)) {
                    Text("Today", color = RykoBrand.Primary, fontSize = 12.sp)
                }
            }
            IconButton(onClick = onRefresh, enabled = !loading) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh airing schedule", tint = RykoBrand.Primary)
            }
        }

        if (mangaMode || provider != CatalogueProvider.ANILIST) {
            Text(
                if (mangaMode) "AniList doesn't provide reliable chapter airing times. Manga updates remain available in the manga catalogue."
                else "Live episode schedules currently use AniList. Switch the catalogue provider to AniList to view this calendar.",
                color = RykoBrand.TextSecondary, fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp)).background(RykoBrand.Card).padding(14.dp)
            )
            return@Column
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            days.forEach { date ->
                val selected = date == selectedDate
                val count = schedule.count { Instant.ofEpochSecond(it.airingAt).atZone(zone).toLocalDate() == date }
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(13.dp))
                        .background(if (selected) RykoBrand.Primary else RykoBrand.Card)
                        .clickable { selectedDate = date }
                        .padding(vertical = 9.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        if (date == today) "TODAY" else date.dayOfWeek.name.take(3),
                        color = if (selected) RykoBrand.OnPrimary else RykoBrand.TextSecondary,
                        fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1
                    )
                    Text(
                        date.dayOfMonth.toString(),
                        color = if (selected) Color(0xFF0B1518) else Color.White,
                        fontSize = 17.sp, fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        count.toString(),
                        color = if (selected) Color(0xFF0B1518) else RykoBrand.Primary,
                        fontSize = 12.sp, fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    when (selectedDate) {
                        today -> "Today's Episodes"
                        today.plusDays(1) -> "Tomorrow's Episodes"
                        else -> selectedDate.format(DateTimeFormatter.ofPattern("EEEE, d MMM", Locale.getDefault()))
                    },
                    color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold
                )
                Text("${dayEpisodes.size} scheduled ${if (dayEpisodes.size == 1) "episode" else "episodes"}",
                    color = RykoBrand.TextSecondary, fontSize = 12.sp)
            }
            if (nextAiring != null) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("NEXT EPISODE", color = RykoBrand.Primary, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    Text(countdownLabel(nextAiring.airingAt - now), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            listOf("All", "Following", "Airing soon").forEach { option ->
                FilterChip(
                    selected = filter == option,
                    onClick = { filter = option },
                    label = { Text(option, fontSize = 12.sp) },
                    colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
                        selectedContainerColor = RykoBrand.Primary,
                        selectedLabelColor = Color(0xFF0B1518),
                        containerColor = RykoBrand.Card,
                        labelColor = RykoBrand.TextSecondary
                    )
                )
            }
        }

        if (loading && schedule.isEmpty()) {
            Row(Modifier.fillMaxWidth().padding(22.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = RykoBrand.Primary, strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Loading this week's airing schedule…", color = RykoBrand.TextSecondary, fontSize = 12.sp)
            }
        } else if (error != null && schedule.isEmpty()) {
            Text(error, color = Color(0xFFFFA1A1), fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp)).background(Color(0xFF211719)).padding(13.dp))
        } else if (visibleEpisodes.isEmpty()) {
            val message = when {
                filter == "Following" -> "Follow anime to see their episodes here."
                filter == "Airing soon" -> "No episodes are scheduled in the next 24 hours for this day."
                else -> "No episodes are scheduled for this day."
            }
            Text(message, color = RykoBrand.TextSecondary, fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp)).background(RykoBrand.Card).padding(16.dp))
        } else {
            androidx.compose.animation.AnimatedContent(
                targetState = selectedDate to filter,
                label = "airingDayContent"
            ) { _ ->
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val grouped = visibleEpisodes.groupBy { airing ->
                        val hour = Instant.ofEpochSecond(airing.airingAt).atZone(zone).hour
                        when { hour < 12 -> "Morning"; hour < 17 -> "Afternoon"; hour < 21 -> "Evening"; else -> "Night" }
                    }
                    listOf("Morning", "Afternoon", "Evening", "Night").forEach { period ->
                        val itemsForPeriod = grouped[period].orEmpty()
                        if (itemsForPeriod.isNotEmpty()) {
                            val expanded = period in expandedPeriods
                            val showAll = period in showAllPeriods
                            val displayedItems = if (showAll) itemsForPeriod else itemsForPeriod.take(3)
                            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 17.dp).clip(RoundedCornerShape(9.dp))
                                        .clickable { expandedPeriods = if (expanded) expandedPeriods - period else expandedPeriods + period }
                                        .padding(vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(period.uppercase(), color = RykoBrand.Primary, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                                    Spacer(Modifier.width(7.dp))
                                    Text("${itemsForPeriod.size} episodes", color = RykoBrand.TextSecondary, fontSize = 12.sp)
                                    Spacer(Modifier.weight(1f))
                                    Text(if (expanded) "−" else "+", color = RykoBrand.TextSecondary, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                                }
                                if (expanded) {
                                    displayedItems.forEach { airing ->
                                        val key = AiringReminderScheduler.key(airing)
                                        HomeAiringCard(
                                            airing = airing, now = now, timeFormatter = dateFormatter,
                                            followed = airing.media.id in followedIds, reminderSet = key in reminderKeys,
                                            onOpen = { onEntry(airing.media.id) }, onFollow = { onFollow(airing.media.id) },
                                            onReminder = {
                                                val enable = key !in reminderKeys
                                                if (enable && Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                                                    pendingReminder = airing
                                                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                                } else onReminder(airing, enable)
                                            }
                                        )
                                    }
                                    if (itemsForPeriod.size > 3) {
                                        TextButton(onClick = { showAllPeriods = if (showAll) showAllPeriods - period else showAllPeriods + period },
                                            modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 3.dp)) {
                                            Text(if (showAll) "Show less" else "Show all ${itemsForPeriod.size} episodes", color = RykoBrand.Primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun countdownLabel(seconds: Long): String {
    if (seconds <= 0L) return "Aired"
    val days = seconds / 86_400
    val hours = (seconds % 86_400) / 3_600
    val minutes = (seconds % 3_600) / 60
    return when {
        days > 0 -> "${days}d ${hours}h"
        hours > 0 -> "${hours}h ${minutes}m"
        else -> "${minutes}m"
    }
}

@Composable
private fun HomeAiringCard(
    airing: AniListAiring,
    now: Long,
    timeFormatter: DateTimeFormatter,
    followed: Boolean,
    reminderSet: Boolean,
    onOpen: () -> Unit,
    onFollow: () -> Unit,
    onReminder: () -> Unit
) {
    val localTime = Instant.ofEpochSecond(airing.airingAt).atZone(ZoneId.systemDefault()).format(timeFormatter)
    val timeUntil = airing.airingAt - now
    val status = when {
        timeUntil <= 0 -> "AIRED"
        timeUntil <= 15 * 60 -> "STARTING SOON"
        else -> "IN ${countdownLabel(timeUntil)}"
    }
    val cardShape = RoundedCornerShape(19.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .clip(cardShape)
            .background(RykoBrand.Card)
            .border(1.dp, Color(0xFF293342), cardShape)
            .clickable(onClick = onOpen)
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(72.dp).height(96.dp).clip(RoundedCornerShape(12.dp)).background(RykoBrand.Card)) {
            AsyncImage(
                model = airing.media.coverImage?.imageUrl,
                contentDescription = airing.media.title.display,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
            Box(
                Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xDD080B10))))
                    .padding(horizontal = 6.dp, vertical = 5.dp)
            ) {
                Text("EP ${airing.episode}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                airing.media.title.display,
                color = Color(0xFFF7F7FB), fontSize = 14.sp,
                fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.clip(RoundedCornerShape(7.dp)).background(RykoBrand.Primary.copy(alpha = 0.18f)).padding(horizontal = 6.dp, vertical = 4.dp)) {
                    Text("EP ${airing.episode}", color = RykoBrand.Primary, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                }
                Box(Modifier.clip(RoundedCornerShape(7.dp)).background(if (timeUntil <= 0) Color(0xFF29313A) else Color(0xFF26351F)).padding(horizontal = 6.dp, vertical = 4.dp)) {
                    Text(status, color = if (timeUntil <= 0) Color(0xFFB3BEC8) else RykoBrand.Primary, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("◷", color = RykoBrand.Primary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(localTime, color = Color(0xFFD5DCE5), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                if (timeUntil > 0) {
                    Text("· ${countdownLabel(timeUntil)}", color = RykoBrand.TextSecondary, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
        Column(Modifier.width(94.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(
                Modifier.fillMaxWidth().height(41.dp).clip(RoundedCornerShape(11.dp))
                    .background(if (followed) RykoBrand.Primary.copy(alpha = 0.18f) else RykoBrand.Primary)
                    .border(1.dp, if (followed) RykoBrand.Primary else RykoBrand.Primary, RoundedCornerShape(11.dp))
                    .clickable(onClick = onFollow),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (followed) "✓ FOLLOWING" else "+ FOLLOW",
                    color = if (followed) RykoBrand.Primary else RykoBrand.OnPrimary,
                    fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.1.sp, maxLines = 1
                )
            }
            Box(
                Modifier.fillMaxWidth().height(41.dp).clip(RoundedCornerShape(11.dp))
                    .background(
                        when {
                            timeUntil <= 0 -> Color(0xFF252D35)
                            reminderSet -> Color(0xFF26391F)
                            else -> RykoBrand.Primary
                        }
                    )
                    .border(
                        1.dp,
                        when {
                            timeUntil <= 0 -> Color(0xFF39434E)
                            reminderSet -> Color(0xFF8DBB50)
                            else -> RykoBrand.Primary
                        },
                        RoundedCornerShape(11.dp)
                    )
                    .clickable(enabled = timeUntil > 0, onClick = onReminder),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(
                        imageVector = Icons.Default.Notifications,
                        contentDescription = null,
                        tint = when {
                            timeUntil <= 0 -> Color(0xFF8995A1)
                            reminderSet -> Color(0xFFD9F5B2)
                            else -> Color(0xFF18220D)
                        },
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        when {
                            timeUntil <= 0 -> "AIRED"
                            reminderSet -> "ON"
                            else -> "REMIND"
                        },
                        color = when {
                            timeUntil <= 0 -> Color(0xFF8995A1)
                            reminderSet -> Color(0xFFD9F5B2)
                            else -> Color(0xFF18220D)
                        },
                        fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.1.sp, maxLines = 1
                    )
                }
            }
        }
    }
}
@Composable
private fun HomeQuickAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Card(
        modifier = Modifier.width(104.dp).height(72.dp).border(1.dp, RykoBrand.Border, RoundedCornerShape(16.dp)).rykoPressable(onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = RykoBrand.Card)
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Icon(icon, contentDescription = null, tint = RykoBrand.Primary, modifier = Modifier.size(20.dp))
            Text(label, color = RykoBrand.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun HomeContinueCard(entry: LibraryEntry, onClick: () -> Unit) {
    val fraction = if (entry.total > 0) (entry.progress.toFloat() / entry.total).coerceIn(0f, 1f) else 0f
    Column(Modifier.width(116.dp).rykoPressable(onClick), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box {
            AsyncImage(model = entry.cover.takeIf { it.isNotBlank() }, contentDescription = entry.title,
                modifier = Modifier.fillMaxWidth().height(148.dp).clip(RoundedCornerShape(13.dp)).background(RykoBrand.Card).border(1.dp, RykoBrand.Border, RoundedCornerShape(13.dp)),
                contentScale = ContentScale.Crop)
            Text(if (entry.total > 0) "${entry.progress}/${entry.total}" else "${entry.progress}",
                Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(6.dp))
                    .background(Color(0xD9000000)).padding(horizontal = 6.dp, vertical = 3.dp),
                color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Text(entry.title, color = RykoBrand.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
        Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(50)).background(Color(0xFF343E46))) {
            Box(Modifier.fillMaxWidth(fraction).height(3.dp).clip(RoundedCornerShape(50)).background(RykoBrand.Primary))
        }
        Text(if (entry.type == "Manga") "Chapter ${entry.progress}" else "Episode ${entry.progress}",
            color = RykoBrand.TextSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun HomeRankingRow(rank: Int, media: AniListMedia, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(14.dp))
            .background(RykoBrand.Card).border(1.dp, RykoBrand.Border, RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Text(rank.toString().padStart(2, '0'), color = RykoBrand.Primary, fontSize = 17.sp, fontWeight = FontWeight.Black)
        AsyncImage(
            model = media.coverImage?.imageUrl,
            contentDescription = media.title.display,
            modifier = Modifier.size(width = 43.dp, height = 58.dp).clip(RoundedCornerShape(8.dp)),
            contentScale = ContentScale.Crop
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(media.title.display, color = RykoBrand.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(media.format?.replace("_", " "), media.seasonYear?.toString()).joinToString(" · ").ifBlank { "Anime / Manga" }, color = RykoBrand.TextSecondary, fontSize = 12.sp, maxLines = 1)
        }
        Text("★ ${"%.1f".format((media.averageScore ?: 0) / 10.0)}", color = Color(0xFFFFD36B), fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun HomePortraitCard(media: AniListMedia, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val imageUrl = media.coverImage?.imageUrl ?: media.bannerImage
    var imageFailed by remember(media.id, imageUrl) { mutableStateOf(imageUrl.isNullOrBlank()) }
    var imageLoading by remember(media.id, imageUrl) { mutableStateOf(!imageUrl.isNullOrBlank()) }
    val cardShape = RoundedCornerShape(16.dp)
    Column(
        modifier.clip(cardShape)
            .background(RykoBrand.Card)
            .border(1.dp, RykoBrand.Border, cardShape)
            .clickable(onClick = onClick)
            .padding(7.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(3f / 4f)
                .clip(RoundedCornerShape(11.dp))
                .background(RykoBrand.Card),
            contentAlignment = Alignment.Center
        ) {
            if (!imageUrl.isNullOrBlank()) {
                AsyncImage(
                    model = imageUrl,
                    contentDescription = media.title.display,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    onState = { state ->
                        imageLoading = state is AsyncImagePainter.State.Loading
                        imageFailed = state is AsyncImagePainter.State.Error
                    }
                )
            }
            if (imageLoading && !imageFailed) {
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.linearGradient(listOf(Color(0xFF1B2832), Color(0xFF263844), Color(0xFF1B2832)))
                    )
                )
            }
            if (imageFailed) {
                Text("NO COVER", color = RykoBrand.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Box(
                Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC05080B))))
                    .padding(horizontal = 7.dp, vertical = 7.dp)
            ) {
                Text(
                    media.format?.replace("_", " ") ?: "TITLE",
                    color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            media.averageScore?.let { score ->
                Text(
                    "★ ${"%.1f".format(score / 10.0)}",
                    Modifier.align(Alignment.TopEnd).padding(6.dp)
                        .clip(RoundedCornerShape(7.dp)).background(Color(0xD910151B))
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    color = Color(0xFFFFD36B), fontSize = 12.sp, fontWeight = FontWeight.Bold
                )
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 1.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                media.title.display,
                color = RykoBrand.TextPrimary, fontSize = 13.sp, lineHeight = 17.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 2, minLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                listOfNotNull(media.format?.replace("_", " "), media.seasonYear?.toString())
                    .joinToString(" · ").ifBlank { "Details unavailable" },
                color = RykoBrand.TextSecondary, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun rememberHomeShimmerProgress(enabled: Boolean): State<Float> {
    val transition = rememberInfiniteTransition(label = "home-skeleton-shimmer")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = if (enabled) 1f else 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1350, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "home-skeleton-progress"
    )
}

@Composable
private fun HomeSkeletonBlock(
    modifier: Modifier,
    progress: State<Float>,
    radius: androidx.compose.ui.unit.Dp = 10.dp
) {
    Box(
        modifier.drawBehind {
            val phase = progress.value
            val startX = (phase * 2.2f - 0.9f) * size.width
            val shimmer = Brush.linearGradient(
                colors = listOf(
                    Color(0xFF17232C),
                    Color(0xFF344550),
                    Color(0xFF17232C)
                ),
                start = Offset(startX, 0f),
                end = Offset(startX + size.width * 0.72f, size.height)
            )
            drawRoundRect(
                brush = shimmer,
                size = size,
                cornerRadius = CornerRadius(radius.toPx(), radius.toPx())
            )
        }
    )
}

@Composable
private fun HomeInitialSkeleton(progress: State<Float>) {
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        // Featured hero placeholder.
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(Modifier.fillMaxWidth().height(286.dp).clip(RoundedCornerShape(24.dp))) {
                HomeSkeletonBlock(Modifier.fillMaxSize(), progress, 24.dp)
                Column(
                    Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    HomeSkeletonBlock(Modifier.width(92.dp).height(10.dp), progress, 5.dp)
                    HomeSkeletonBlock(Modifier.fillMaxWidth(0.72f).height(20.dp), progress, 6.dp)
                    HomeSkeletonBlock(Modifier.fillMaxWidth(0.48f).height(11.dp), progress, 5.dp)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                repeat(5) { index ->
                    HomeSkeletonBlock(
                        Modifier.padding(horizontal = 3.dp).size(if (index == 0) 20.dp else 6.dp, 6.dp),
                        progress,
                        8.dp
                    )
                }
            }
        }

        // Quick-action placeholders.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            repeat(4) {
                HomeSkeletonBlock(Modifier.weight(1f).height(72.dp), progress, 16.dp)
            }
        }

        listOf("Trending", "Popular", "Weekly Releases", "New Releases", "Upcoming").forEach { section ->
            Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HomeSkeletonBlock(Modifier.width(104.dp).height(8.dp), progress, 4.dp)
                    HomeSkeletonBlock(Modifier.width(142.dp).height(20.dp), progress, 6.dp)
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    repeat(3) { HomeSkeletonCard(progress) }
                }
            }
        }
    }
}

@Composable
private fun HomeSkeletonCard(progress: State<Float>) {
    Column(
        Modifier.width(142.dp).height(244.dp).clip(RoundedCornerShape(16.dp))
            .background(RykoBrand.Card).padding(7.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        HomeSkeletonBlock(
            Modifier.fillMaxWidth().aspectRatio(3f / 4f),
            progress,
            11.dp
        )
        HomeSkeletonBlock(Modifier.fillMaxWidth(0.88f).height(11.dp), progress, 5.dp)
        HomeSkeletonBlock(Modifier.fillMaxWidth(0.58f).height(8.dp), progress, 5.dp)
    }
}

@Composable
private fun HomeSkeletonRows(progress: State<Float>) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        repeat(3) { HomeSkeletonCard(progress) }
    }
}


@Composable
private fun HomeInfoTile(
    eyebrow: String,
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).rykoGlass(16.dp, Color(0xFF182027), 0.38f)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Icon(icon, contentDescription = null, tint = RykoBrand.Primary, modifier = Modifier.size(19.dp))
        Text(eyebrow, color = RykoBrand.Primary, fontSize = 8.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
        Text(title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(subtitle, color = RykoBrand.TextSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun HomeSectionTitle(title: String, eyebrow: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(eyebrow, color = RykoBrand.Primary, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.5.sp)
        Text(title, color = RykoBrand.TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.35).sp)
    }
}

@Composable
private fun SkeletonBlock(modifier: Modifier = Modifier) {
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.32f,
        targetValue = 0.72f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = androidx.compose.animation.core.tween(850),
            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
        ),
        label = "skeletonAlpha"
    )
    Box(modifier.background(Color.White.copy(alpha = alpha), RoundedCornerShape(9.dp)))
}

@Composable
private fun FeaturedSkeleton() {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SkeletonBlock(Modifier.fillMaxWidth().height(224.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            repeat(5) { SkeletonBlock(Modifier.padding(horizontal = 3.dp).size(6.dp)) }
        }
    }
}

@Composable
private fun HomeLoading() {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(3) {
            Column(
                Modifier.width(132.dp).height(270.dp).clip(RoundedCornerShape(13.dp))
                    .background(Surface).padding(0.dp)
            ) {
                SkeletonBlock(Modifier.fillMaxWidth().height(188.dp))
                Column(Modifier.fillMaxWidth().padding(9.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    SkeletonBlock(Modifier.fillMaxWidth(0.88f).height(11.dp))
                    SkeletonBlock(Modifier.fillMaxWidth(0.58f).height(8.dp))
                }
            }
        }
    }
}


private data class SavedBrowseFilter(
    val name: String, val manga: Boolean, val catalogueMode: Boolean, val search: String,
    val format: String, val status: String, val genre: String, val sort: String,
    val seasonYear: String, val minimumScore: String
)

private fun readSavedBrowseFilters(context: Context, manga: Boolean): List<SavedBrowseFilter> {
    val raw = context.getSharedPreferences("ryko_saved_browse_filters", Context.MODE_PRIVATE)
        .getString(if (manga) "manga" else "anime", null) ?: return emptyList()
    return runCatching {
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            SavedBrowseFilter(
                item.optString("name"), item.optBoolean("manga", manga),
                item.optBoolean("catalogueMode", true), item.optString("search"),
                item.optString("format", "All"), item.optString("status", "All"),
                item.optString("genre", "All"), item.optString("sort", "Popular"),
                item.optString("seasonYear", "All"), item.optString("minimumScore", "Any")
            ).takeIf { it.name.isNotBlank() }
        }
    }.getOrDefault(emptyList())
}

private fun writeSavedBrowseFilters(context: Context, manga: Boolean, filters: List<SavedBrowseFilter>) {
    val array = JSONArray()
    filters.take(20).forEach { filter ->
        array.put(JSONObject().apply {
            put("name", filter.name); put("manga", filter.manga); put("catalogueMode", filter.catalogueMode)
            put("search", filter.search); put("format", filter.format); put("status", filter.status)
            put("genre", filter.genre); put("sort", filter.sort); put("seasonYear", filter.seasonYear)
            put("minimumScore", filter.minimumScore)
        })
    }
    context.getSharedPreferences("ryko_saved_browse_filters", Context.MODE_PRIVATE)
        .edit().putString(if (manga) "manga" else "anime", array.toString()).apply()
}

private fun readSearchHistory(context: Context, key: String): List<String> =
    context.getSharedPreferences("ryko_search", Context.MODE_PRIVATE)
        .getString(key, "").orEmpty().split("¦").filter { it.isNotBlank() }

private fun saveSearchHistory(context: Context, key: String, value: String) {
    val clean = value.trim()
    if (clean.length < 2) return
    val history = (listOf(clean) + readSearchHistory(context, key).filterNot { it.equals(clean, true) }).take(8)
    context.getSharedPreferences("ryko_search", Context.MODE_PRIVATE)
        .edit().putString(key, history.joinToString("¦")).apply()
}

@Composable
private fun BrowsePage(mangaMode: Boolean, catalogueProvider: CatalogueProvider, isActive: Boolean = true, onEntry: (Int, String) -> Unit) {
    val context = LocalContext.current
    val historyKey = if (mangaMode) "browse_manga" else "browse_anime"
    var search by remember(mangaMode) { mutableStateOf("") }
    var catalogue by remember(mangaMode) { mutableStateOf<List<AniListMedia>>(emptyList()) }
    var loading by remember(mangaMode) { mutableStateOf(true) }
    var error by remember(mangaMode) { mutableStateOf<String?>(null) }
    var filtersExpanded by remember { mutableStateOf(false) }
    var catalogueMode by remember(mangaMode) { mutableStateOf(true) }
    var format by remember(mangaMode) { mutableStateOf("All") }
    var status by remember(mangaMode) { mutableStateOf("All") }
    var genre by remember(mangaMode) { mutableStateOf("All") }
    var sort by remember(mangaMode) { mutableStateOf("Popular") }
    var seasonYear by remember(mangaMode) { mutableStateOf("All") }
    var minimumScore by remember(mangaMode) { mutableStateOf("Any") }
    val history = remember(mangaMode) { readSearchHistory(context, historyKey) }
    val savedFilters = remember(mangaMode) {
        androidx.compose.runtime.mutableStateListOf<SavedBrowseFilter>().apply { addAll(readSavedBrowseFilters(context, mangaMode)) }
    }
    var showSaveFilterDialog by remember(mangaMode) { mutableStateOf(false) }
    var newFilterName by remember(mangaMode) { mutableStateOf("") }
    val genres = listOf("All", "Action", "Adventure", "Comedy", "Drama", "Fantasy", "Romance", "Sci-Fi", "Slice of Life", "Sports", "Supernatural")
    val filterKey = listOf(mangaMode, catalogueMode, search.trim(), format, status, genre, sort, seasonYear, minimumScore).joinToString("|")
    var page by remember(filterKey) { mutableStateOf(1) }
    var hasMore by remember(mangaMode) { mutableStateOf(false) }

    LaunchedEffect(filterKey, page, isActive) {
        if (!isActive) return@LaunchedEffect
        val term = search.trim()
        loading = true
        error = null
        if (page == 1) catalogue = emptyList()
        if (term.length >= 2) kotlinx.coroutines.delay(350)
        try {
            if (!catalogueMode) {
                val local = LibraryStore.entries(context, if (mangaMode) "Manga" else "Anime")
                    .filter { it.provider.equals("AniList", true) }
                    .filter { term.isBlank() || it.title.contains(term, true) }
                    .filter { format == "All" || it.format.equals(format, true) }
                    .filter { status == "All" || it.status.equals(status, true) }
                    .filter { genre == "All" || it.genres.any { value -> value.equals(genre, true) } }
                    .filter { minimumScore == "Any" || (it.score ?: 0.0) >= minimumScore.toDouble() * 10.0 }
                    .let { entries ->
                        when (sort) {
                            "Score" -> entries.sortedByDescending { it.score ?: 0.0 }
                            "Title" -> entries.sortedBy { it.title.lowercase() }
                            "Newest" -> entries.sortedByDescending { it.updatedAt }
                            else -> entries.sortedByDescending { it.savedAt }
                        }
                    }
                    .map { entry ->
                        AniListMedia(
                            id = entry.providerId.toIntOrNull() ?: entry.id,
                            title = AniListTitle(english = entry.title),
                            coverImage = AniListCover(large = entry.cover),
                            averageScore = entry.score?.toInt(),
                            format = entry.format,
                            episodes = if (mangaMode) null else entry.total.takeIf { it > 0 },
                            chapters = if (mangaMode) entry.total.takeIf { it > 0 } else null,
                            status = entry.status,
                            genres = entry.genres
                        )
                    }
                catalogue = local
                hasMore = false
            } else {
                val repository = AniListRepository()
                try {
                    val results = repository.searchMediaAdvanced(
                        term = term,
                        manga = mangaMode,
                        page = page,
                        format = format.takeIf { it != "All" },
                        status = status.takeIf { it != "All" },
                        genre = genre.takeIf { it != "All" },
                        seasonYear = seasonYear.toIntOrNull(),
                        minimumScore = minimumScore.toIntOrNull()?.times(10),
                        sort = when (sort) {
                            "Score" -> "SCORE_DESC"
                            "Newest" -> "START_DATE_DESC"
                            "Title" -> "TITLE_ROMAJI"
                            else -> "POPULARITY_DESC"
                        }
                    )
                    catalogue = if (page == 1) results else catalogue + results
                    hasMore = results.size == 30
                    if (term.length >= 2) saveSearchHistory(context, historyKey, term)
                } finally {
                    repository.close()
                }
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            error = t.message ?: "Could not load titles. Please try again."
        } finally {
            loading = false
        }
    }

    val visible = remember(catalogue, sort) {
        when (sort) {
            "Score" -> catalogue.sortedByDescending { it.averageScore ?: 0 }
            "Newest" -> catalogue.sortedByDescending { it.seasonYear ?: 0 }
            "Title" -> catalogue.sortedBy { it.title.display.lowercase() }
            else -> catalogue
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().then(LocalRykoHazeState.current?.takeIf { isActive }?.let { Modifier.hazeSource(it) } ?: Modifier).background(RykoBrand.BackgroundBrush)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 84.dp, bottom = 144.dp)
        ) {
            item {
                Text(if (mangaMode) "Explore Manga" else "Explore Anime", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(bottom = 12.dp))
            }
            item {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = catalogueMode, onClick = { catalogueMode = true }, label = { Text("AniList Catalogue") })
                    FilterChip(selected = !catalogueMode, onClick = { catalogueMode = false }, label = { Text("My Library") })
                }
            }
            if (search.isBlank() && history.isNotEmpty() && catalogueMode) item {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    history.take(3).forEach { term -> FilterChip(selected = false, onClick = { search = term }, label = { Text(term, maxLines = 1) }) }
                }
            }
            if (savedFilters.isNotEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("SAVED FILTERS", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        savedFilters.forEach { saved ->
                            FilterChip(selected = false, onClick = {
                                catalogueMode = saved.catalogueMode; search = saved.search; format = saved.format
                                status = saved.status; genre = saved.genre; sort = saved.sort
                                seasonYear = saved.seasonYear; minimumScore = saved.minimumScore; filtersExpanded = true
                            }, label = { Text(saved.name, maxLines = 1) })
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${visible.size} ${if (catalogueMode) "AniList" else "library"} titles", color = Muted, fontSize = 12.sp)
                        if (loading) Text("Updating catalogue…", color = Violet, fontSize = 12.sp)
                    }
                    androidx.compose.material3.OutlinedButton(onClick = { filtersExpanded = !filtersExpanded }) {
                        Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp)); Text("Filters"); Icon(Icons.Default.KeyboardArrowDown, contentDescription = null)
                    }
                }
            }
            if (filtersExpanded) item {
                Column(Modifier.fillMaxWidth().rykoGlass(16.dp, Color(0xE018181B), 0.22f).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("GENRE", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        genres.forEach { value -> FilterChip(selected = genre == value, onClick = { genre = value }, label = { Text(value) }) }
                    }
                    Text("STATUS", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("All", "RELEASING", "FINISHED", "NOT_YET_RELEASED", "CANCELLED").forEach { value ->
                            FilterChip(selected = status == value, onClick = { status = value }, label = { Text(value.replace("_", " ")) })
                        }
                    }
                    Text("FORMAT", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("All", "TV", "TV_SHORT", "MOVIE", "OVA", "ONA", "SPECIAL", "MANGA", "NOVEL", "ONE_SHOT").forEach { value ->
                            FilterChip(selected = format == value, onClick = { format = value }, label = { Text(value.replace("_", " ")) })
                        }
                    }
                    Text("YEAR", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (listOf("All") + (java.time.Year.now().value downTo java.time.Year.now().value - 9).map { it.toString() }).forEach { value ->
                            FilterChip(selected = seasonYear == value, onClick = { seasonYear = value }, label = { Text(value) })
                        }
                    }
                    Text("MINIMUM SCORE", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Any", "5", "6", "7", "8", "9").forEach { value ->
                            FilterChip(selected = minimumScore == value, onClick = { minimumScore = value }, label = { Text(if (value == "Any") value else "$value+") })
                        }
                    }
                    Text("SORT", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Popular", "Score", "Newest", "Title").forEach { value ->
                            FilterChip(selected = sort == value, onClick = { sort = value }, label = { Text(value) })
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.TextButton(onClick = {
                            format = "All"; status = "All"; genre = "All"; sort = "Popular"; seasonYear = "All"; minimumScore = "Any"
                        }) { Text("Clear filters") }
                        androidx.compose.material3.TextButton(onClick = { newFilterName = ""; showSaveFilterDialog = true }) { Text("Save filter") }
                    }
                }
            }
            error?.let { message -> item { Text(message, color = Color(0xFFFF9C9C), fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp)) } }
            if (visible.isEmpty() && !loading) item {
                Text(if (catalogueMode) "No titles match these filters." else "No matching titles in your AniList library.", color = Muted, modifier = Modifier.padding(20.dp).fillMaxWidth().rykoGlass(16.dp).padding(16.dp))
            }
            visible.chunked(3).forEachIndexed { rowIndex, row ->
                item(key = "catalogue-row-$rowIndex") {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { media ->
                            Column(Modifier.weight(1f).clickable { onEntry(media.id, "AniList") }) {
                                Box(Modifier.fillMaxWidth().height(190.dp).rykoGlass(16.dp).clip(RoundedCornerShape(16.dp))) {
                                    AsyncImage(media.coverImage?.imageUrl, media.title.display, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                    Text(media.format?.replace("_", " ") ?: "TITLE", Modifier.align(Alignment.TopStart).padding(7.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xE6101012)).padding(horizontal = 8.dp, vertical = 5.dp), color = RykoBrand.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                    if (media.averageScore != null) Row(Modifier.align(Alignment.TopEnd).padding(7.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xE6101012)).padding(horizontal = 7.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.Star, null, tint = Color(0xFFFFD36B), modifier = Modifier.size(12.dp))
                                        Text(" ${media.averageScore / 10.0}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Text(media.title.display, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                                Text(listOfNotNull(media.seasonYear?.toString(), media.episodes?.let { "$it eps" }, media.chapters?.let { "$it ch" }).joinToString("  ·  "), color = Muted, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(top = 3.dp))
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            if (catalogueMode && hasMore) item {
                androidx.compose.material3.OutlinedButton(
                    onClick = { page += 1 },
                    enabled = !loading,
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
                ) { Text(if (loading) "Loading…" else "Load more") }
            }
        }

        Row(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .statusBarsPadding().padding(horizontal = 12.dp, vertical = 7.dp)
                .rykoGlass(22.dp, Color(0xF01A1A1D), 0.42f)
                .zIndex(30f)
                .padding(horizontal = 7.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Search, contentDescription = "Search anime", tint = Violet, modifier = Modifier.size(21.dp))
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (search.isEmpty()) Text("Search anime, manga, titles...", color = Muted, fontSize = 14.sp)
                BasicTextField(
                    value = search,
                    onValueChange = { search = it },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 14.sp),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(Violet),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (search.isNotBlank()) {
                IconButton(onClick = { search = "" }, modifier = Modifier.size(28.dp)) {
                    Text("×", color = Color.White, fontSize = 21.sp)
                }
            }
        }
    }
    if (showSaveFilterDialog) {
        AlertDialog(
            onDismissRequest = { showSaveFilterDialog = false },
            title = { Text("Save search filter") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Save this search and its selected filters for quick access later.")
                    OutlinedTextField(
                        value = newFilterName, onValueChange = { newFilterName = it.take(32) },
                        singleLine = true, label = { Text("Filter name") },
                        placeholder = { Text("e.g. High-rated fantasy") }
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = newFilterName.isNotBlank(), onClick = {
                    val saved = SavedBrowseFilter(
                        newFilterName.trim(), mangaMode, catalogueMode, search.trim(), format, status,
                        genre, sort, seasonYear, minimumScore
                    )
                    val existing = savedFilters.indexOfFirst { it.name.equals(saved.name, true) }
                    if (existing >= 0) savedFilters[existing] = saved else savedFilters.add(0, saved)
                    while (savedFilters.size > 20) savedFilters.removeAt(savedFilters.lastIndex)
                    writeSavedBrowseFilters(context, mangaMode, savedFilters.toList())
                    showSaveFilterDialog = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showSaveFilterDialog = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun EntryDetails(id: Int, mangaMode: Boolean, provider: String, onSignIn: () -> Unit = {}) {
    NativeEntryPage(id, mangaMode, provider, onSignIn)
}

@Composable
private fun DetailLine(label: String, value: String?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Muted, fontSize = 12.sp)
        Text(value ?: "—", color = RykoBrand.TextPrimary, fontSize = 12.sp)
    }
}

@Composable
private fun NativeMediaCard(media: AniListMedia, onClick: () -> Unit) {
    Card(
        Modifier.width(132.dp).height(270.dp).rykoGlass(16.dp).rykoPressable(onClick),
        shape = RoundedCornerShape(13.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    ) {
        Column(Modifier.fillMaxSize()) {
            AsyncImage(
                media.coverImage?.imageUrl,
                media.title.display,
                Modifier.fillMaxWidth().height(188.dp).clip(RoundedCornerShape(topStart = 13.dp, topEnd = 13.dp)),
                contentScale = ContentScale.Crop
            )
            Column(
                Modifier.fillMaxWidth().weight(1f).padding(9.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    media.title.display,
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    minLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    listOfNotNull(media.format, media.seasonYear?.toString()).joinToString(" · ").ifBlank { " " },
                    color = Muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun NativePlaceholder(title: String, subtitle: String) {
    var profileName by remember { mutableStateOf("Ryko User") }
    var libraryCategory by remember { mutableStateOf("Watching") }
    var appearance by remember { mutableStateOf("Dark") }
    var language by remember { mutableStateOf("English") }
    var notifications by remember { mutableStateOf(true) }
    var autoPlay by remember { mutableStateOf(false) }
    val icon = when (title) {
        "My Library" -> Icons.Default.BookmarkBorder
        "Account" -> Icons.Default.Person
        "Settings" -> Icons.Default.Menu
        "Ryko Newsroom" -> Icons.Default.Explore
        else -> Icons.Default.EmojiEvents
    }
    val eyebrow = when (title) {
        "My Library" -> "YOUR COLLECTION"
        "Account" -> "RYKO PROFILE"
        "Settings" -> "PREFERENCES"
        "Ryko Newsroom" -> "THE LATEST"
        else -> "COMMUNITY RANKING"
    }
    Column(Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 20.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(eyebrow, color = Violet, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Text(title, color = RykoBrand.TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.7).sp)
            Text(subtitle, color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
        }
        when (title) {
            "My Library" -> Column(Modifier.fillMaxWidth().rykoGlass(22.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Watching", "Plan to watch", "Completed", "On hold").forEach { value ->
                        FilterChip(selected = libraryCategory == value, onClick = { libraryCategory = value }, label = { Text(value, fontSize = 12.sp) })
                    }
                }
                Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.BookmarkBorder, contentDescription = null, tint = Violet, modifier = Modifier.size(32.dp))
                        Text("Your library is empty", color = RykoBrand.TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text("Save anime and manga to see them here.", color = Muted, fontSize = 12.sp)
                    }
                }
            }
            "Account" -> Column(Modifier.fillMaxWidth().rykoGlass(22.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(64.dp).clip(CircleShape).background(RykoBrand.Primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Person, contentDescription = null, tint = Violet, modifier = Modifier.size(30.dp))
                }
                Text("PROFILE NAME", color = Violet, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                BasicTextField(value = profileName, onValueChange = { profileName = it }, singleLine = true, textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 16.sp), modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0x221FFFFFFF)).padding(13.dp))
                Text("Guest profile · Changes are temporary in this starter build. Sign-in and cloud sync are not connected yet.", color = Muted, fontSize = 12.sp, lineHeight = 16.sp)
            }
            "Settings" -> Column(Modifier.fillMaxWidth().rykoGlass(22.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("APPEARANCE", color = Violet, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("Dark", "Light", "System").forEach { value -> FilterChip(selected = appearance == value, onClick = { appearance = value }, label = { Text(value) }) } }
                Divider(color = Color.White.copy(alpha = 0.10f))
                Text("LANGUAGE", color = Violet, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("English", "Hindi", "Japanese").forEach { value -> FilterChip(selected = language == value, onClick = { language = value }, label = { Text(value) }) } }
                Divider(color = Color.White.copy(alpha = 0.10f))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) { Text("Notifications", color = RykoBrand.TextPrimary); Switch(checked = notifications, onCheckedChange = { notifications = it }) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) { Text("Autoplay videos", color = RykoBrand.TextPrimary); Switch(checked = autoPlay, onCheckedChange = { autoPlay = it }) }
                Text("Preferences are session-only and do not yet control system services or app-wide theme.", color = Muted, fontSize = 12.sp, lineHeight = 15.sp)
            }
            else -> Box(Modifier.fillMaxWidth().rykoGlass(22.dp).padding(22.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(icon, contentDescription = null, tint = Violet, modifier = Modifier.size(32.dp))
                    Text(title, color = RykoBrand.TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text("This area is being prepared for RykoCollection.", color = Muted, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Text("COMING SOON", color = Violet, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                }
            }
        }
    }
}
private val Violet get() = RykoBrand.Primary
private val Muted get() = RykoBrand.TextSecondary
private val Surface get() = RykoBrand.Surface
