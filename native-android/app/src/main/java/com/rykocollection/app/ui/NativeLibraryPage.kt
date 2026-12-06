package com.rykocollection.app.ui

import com.rykocollection.app.ui.theme.RykoBrand

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.launch

private val LibraryBg get() = RykoBrand.Background
private val LibraryAccent get() = RykoBrand.Primary
private val LibraryMuted get() = RykoBrand.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NativeLibraryPage(refreshToken: Int = 0, isActive: Boolean = true, hazeState: HazeState? = null, onOpenEntry: (LibraryEntry) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val storeRevision = LibraryStore.revision.intValue
    var aniListImportNotice by remember { mutableStateOf<String?>(null) }
    var undoProgressEntry by remember { mutableStateOf<LibraryEntry?>(null) }
    var pendingOutboxCount by remember { mutableIntStateOf(0) }
    var backupNotice by remember { mutableStateOf<String?>(null) }

    // Also import when the user opens Library, so list hydration does not depend
    // on visiting the account dashboard after OAuth returns.
    LaunchedEffect(isActive, refreshToken) {
        if (isActive) {
            val token = AniListAuthStore.token(context)
            if (!token.isNullOrBlank()) {
                val prefs = context.getSharedPreferences("ryko_anilist_sync", android.content.Context.MODE_PRIVATE)
                val lastPull = prefs.getLong("last_library_pull_at", 0L)
                if (System.currentTimeMillis() - lastPull >= 15 * 60 * 1000L) {
                    try {
                        val imported = AniListSyncRepository(context).importMyList()
                        LibraryStore.awaitPendingWrites()
                        prefs.edit().putLong("last_library_pull_at", System.currentTimeMillis()).apply()
                        aniListImportNotice = if (imported > 0) {
                            "AniList sync · $imported entries added or updated"
                        } else {
                            "AniList checked · your Library is already up to date"
                        }
                    } catch (error: Throwable) {
                        if (error is kotlinx.coroutines.CancellationException) throw error
                        aniListImportNotice = "AniList import failed · ${error.message ?: "Unknown error"}"
                    }
                }
            }
        }
    }
    var selectedType by remember { mutableIntStateOf(0) }
    var selectedStatus by remember { mutableStateOf("All") }
    var search by remember { mutableStateOf("") }
    val displayPrefs = remember { context.getSharedPreferences("ryko_library_display", android.content.Context.MODE_PRIVATE) }
    var sortMode by remember {
        mutableStateOf(displayPrefs.getString("sort_Anime", null)
            ?: if (LibraryStore.hasCustomOrder(context, "Anime")) "Custom order" else "Recently updated")
    }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var reorderMode by remember { mutableStateOf(false) }
    var viewMode by remember {
        val layoutVersion = displayPrefs.getInt("library_layout_default_version", 0)
        mutableStateOf(
            if (layoutVersion < 2) "Grid"
            else displayPrefs.getString("view_mode", "Grid") ?: "Grid"
        )
    }
    var showContinueSection by remember { mutableStateOf(displayPrefs.getBoolean("show_continue_section", true)) }
    var showFilters by remember { mutableStateOf(false) }
    var showDisplaySettings by remember { mutableStateOf(false) }
    var favouritesOnly by remember { mutableStateOf(false) }
    var selectedGenre by remember { mutableStateOf("All genres") }
    var minimumScore by remember { mutableFloatStateOf(0f) }
    var smartCollection by remember { mutableStateOf("All") }
    var refreshKey by remember { mutableIntStateOf(0) }
    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val backup = LibraryStore.exportBackup(context)
                val output = context.contentResolver.openOutputStream(uri) ?: error("Could not open the selected file.")
                output.bufferedWriter().use { it.write(backup) }
            }.onSuccess { backupNotice = "Library backup exported successfully." }
                .onFailure { backupNotice = "Backup export failed: ${it.message ?: "Unknown error"}" }
        }
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("Could not read the selected backup.")
                LibraryStore.restoreBackup(context, raw)
            }.onSuccess { count ->
                refreshKey++
                backupNotice = "Restored $count library entries. Existing entries with matching IDs were updated."
            }.onFailure { backupNotice = "Restore failed: ${it.message ?: "Unknown error"}" }
        }
    }

    LaunchedEffect(refreshKey, storeRevision) {
        LibraryStore.awaitPendingWrites()
        pendingOutboxCount = runCatching { LibraryStore.pendingOutboxCount(context) }
            .getOrDefault(pendingOutboxCount)
    }

    fun persistEntry(entry: LibraryEntry) {
        if (!entry.provider.equals("AniList", ignoreCase = true)) {
            aniListImportNotice = "Only AniList catalogue entries can be queued for AniList sync."
            return
        }
        // Room + SyncOutbox are written atomically. Offline edits stay visible
        // immediately and are pushed after the next successful account sync.
        LibraryStore.update(context, entry)
        if (AniListAuthStore.token(context).isNullOrBlank()) {
            aniListImportNotice = "Saved on this device · connect AniList to sync your pending changes."
        } else {
            aniListImportNotice = "Saved locally · syncing with AniList…"
            AniListSyncScheduler.syncSoon(context)
        }
        refreshKey++
    }

    fun applyProgress(entry: LibraryEntry, delta: Int) {
        val updated = LibraryProgressCalculator.apply(
            entry = entry,
            requestedProgress = entry.progress + delta,
            nowMillis = System.currentTimeMillis()
        )
        if (updated == entry) return
        if (updated.status == "Completed" && entry.status != "Completed") {
            undoProgressEntry = entry
            aniListImportNotice = "Marked completed · progress saved"
        } else {
            undoProgressEntry = null
        }
        persistEntry(updated)
    }
    val types = listOf("Anime", "Manga", "Videos")
    val mediaType = types[selectedType]
    LaunchedEffect(viewMode) {
        displayPrefs.edit().putString("view_mode", viewMode)
            .putInt("library_layout_default_version", 2).apply()
    }
    LaunchedEffect(showContinueSection) { displayPrefs.edit().putBoolean("show_continue_section", showContinueSection).apply() }
    LaunchedEffect(sortMode, mediaType) {
        if (mediaType != "Videos") displayPrefs.edit().putString("sort_$mediaType", sortMode).apply()
    }
    val statusOptions = when (mediaType) {
        "Anime" -> listOf("All", "Watching", "Plan to Watch", "Completed", "On Hold", "Dropped", "Repeating")
        "Manga" -> listOf("All", "Reading", "Plan to Read", "Completed", "On Hold", "Dropped", "Repeating")
        else -> listOf("All", "Videos", "Shorts")
    }
    val allEntries = remember(refreshKey, selectedType, refreshToken, storeRevision) {
        if (mediaType == "Videos") {
            emptyList()
        } else {
            // Room remains visible while offline or logged out; sync is paused,
            // not the user's access to their cached library.
            LibraryStore.entries(context, mediaType).filter { it.provider.equals("AniList", ignoreCase = true) }
        }
    }
    val counts = remember(allEntries) { allEntries.groupingBy(LibraryEntry::status).eachCount() }
    val hasCustomOrder = mediaType != "Videos" && LibraryStore.hasCustomOrder(context, mediaType)
    val sortOptions = listOf("Recently updated", "Recently added", "Title A–Z", "Highest score", "Most progress", "Custom order")
    val filtered = remember(allEntries, selectedStatus, search, hasCustomOrder, reorderMode, sortMode, favouritesOnly, selectedGenre, minimumScore, smartCollection) {
        val matching = allEntries
            .filter { selectedStatus == "All" || it.status == selectedStatus }
            .filter { !favouritesOnly || it.customLists.any { (name, enabled) -> enabled && name.equals("Favourites", true) } }
            .filter { selectedGenre == "All genres" || it.genres.any { genre -> genre.equals(selectedGenre, true) } }
            .filter { (it.score ?: 0.0) >= minimumScore.toDouble() }
            .filter { entry ->
                when (smartCollection) {
                    "In progress" -> entry.status == "Watching" || entry.status == "Reading" || entry.status == "Repeating"
                    "Completed" -> entry.status == "Completed"
                    "High rated" -> (entry.score ?: 0.0) >= 80.0
                    "Backlog" -> entry.status == "Plan to Watch" || entry.status == "Plan to Read"
                    "Recently added" -> System.currentTimeMillis() - entry.savedAt <= 30L * 24L * 60L * 60L * 1000L
                    else -> true
                }
            }
            .filter {
                search.isBlank() || it.title.contains(search, ignoreCase = true) ||
                    it.format.contains(search, ignoreCase = true) ||
                    it.genres.any { genre -> genre.contains(search, ignoreCase = true) }
            }
        when {
            sortMode == "Custom order" -> matching
            reorderMode -> matching
            sortMode == "Recently added" -> matching.sortedByDescending { it.savedAt }
            sortMode == "Title A–Z" -> matching.sortedBy { it.title.lowercase() }
            sortMode == "Highest score" -> matching.sortedByDescending { it.score ?: -1.0 }
            sortMode == "Most progress" -> matching.sortedByDescending { it.progress }
            else -> matching.sortedByDescending { it.updatedAt }
        }
    }
    val recentActivity = remember(refreshKey, storeRevision) { LibraryStore.activityHistory(context).take(8) }
    val continueEntries = remember(allEntries, mediaType) {
        val activeStatus = if (mediaType == "Manga") "Reading" else "Watching"
        allEntries.filter { it.status == activeStatus && it.progress > 0 }
            .sortedByDescending { it.lastReadAt ?: it.updatedAt }.take(10)
    }
    val genres = remember(allEntries) { listOf("All genres") + allEntries.flatMap { it.genres }.distinct().sorted() }

    LazyColumn(
        modifier = Modifier.fillMaxSize().then(if (hazeState != null) Modifier.hazeSource(hazeState) else Modifier).background(RykoBrand.BackgroundBrush),
        contentPadding = PaddingValues(bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        item(key = "library-header") {
            Column(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("YOUR SPACE", color = LibraryAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.8.sp)
                        Text("My Library", color = RykoBrand.TextPrimary, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
                        Text("Your anime and manga, all in one place.", color = LibraryMuted, fontSize = 12.sp)
                    }
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("${allEntries.size}", color = RykoBrand.TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                        Text("TITLES", color = LibraryMuted, fontSize = 12.sp, letterSpacing = 1.sp)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(RykoBrand.Surface).padding(horizontal = 12.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Search, null, tint = LibraryMuted, modifier = Modifier.size(19.dp))
                    androidx.compose.foundation.text.BasicTextField(
                        value = search, onValueChange = { search = it },
                        modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 13.dp),
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(color = RykoBrand.TextPrimary, fontSize = 13.sp),
                        decorationBox = { inner ->
                            if (search.isBlank()) Text("Search your collection…", color = LibraryMuted, fontSize = 13.sp)
                            inner()
                        }
                    )
                    if (search.isNotBlank()) IconButton(onClick = { search = "" }) {
                        Icon(Icons.Default.Close, "Clear search", tint = LibraryMuted)
                    }
                    IconButton(onClick = { showFilters = true }) {
                        Icon(Icons.Default.Tune, "Filter library", tint = if (favouritesOnly || selectedGenre != "All genres" || minimumScore > 0f || selectedStatus != "All" || smartCollection != "All") LibraryAccent else LibraryMuted)
                    }
                    TextButton(onClick = { showDisplaySettings = true }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text("Display", color = LibraryAccent, fontSize = 12.sp)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(RykoBrand.Surface).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    types.forEachIndexed { index, label ->
                        Box(
                            Modifier.weight(1f).clip(RoundedCornerShape(11.dp))
                                .background(if (selectedType == index) RykoBrand.Border else Color.Transparent)
                                .clickable {
                                    selectedType = index
                                    selectedStatus = "All"
                                    sortMode = displayPrefs.getString("sort_$label", null)
                                        ?: if (LibraryStore.hasCustomOrder(context, label)) "Custom order" else "Recently updated"
                                }.padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(label, color = if (selectedType == index) RykoBrand.TextPrimary else LibraryMuted,
                                fontSize = 12.sp, fontWeight = if (selectedType == index) FontWeight.Bold else FontWeight.Medium)
                        }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    statusOptions.forEach { status ->
                        FilterChip(
                            selected = selectedStatus == status && smartCollection == "All",
                            onClick = { selectedStatus = status; smartCollection = "All" },
                            label = { Text("$status  ${if (status == "All") allEntries.size else counts[status] ?: 0}", fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = RykoBrand.Border, selectedLabelColor = RykoBrand.TextPrimary,
                                containerColor = RykoBrand.Surface, labelColor = LibraryMuted
                            )
                        )
                    }
                    FilterChip(
                        selected = favouritesOnly,
                        onClick = { favouritesOnly = !favouritesOnly },
                        label = { Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Favorite, null, modifier = Modifier.size(12.dp))
                            Spacer(Modifier.width(4.dp)); Text("Favourites", fontSize = 12.sp)
                        } },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = RykoBrand.Border, selectedLabelColor = RykoBrand.TextPrimary)
                    )
                    listOf("All", "In progress", "High rated", "Backlog", "Recently added").forEach { collection ->
                        FilterChip(
                            selected = smartCollection == collection,
                            onClick = { smartCollection = collection; selectedStatus = "All" },
                            label = { Text(collection, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = RykoBrand.Border,
                                selectedLabelColor = RykoBrand.TextPrimary,
                                containerColor = RykoBrand.Surface,
                                labelColor = LibraryMuted
                            )
                        )
                    }
                }
            }
        }

        if (aniListImportNotice != null || pendingOutboxCount > 0 || AniListAuthStore.token(context).isNullOrBlank()) {
            item(key = "library-sync-notice") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp)) {
                    aniListImportNotice?.let { notice ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(notice, color = if (notice.contains("failed", true)) Color(0xFFFFA6AE) else LibraryMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            undoProgressEntry?.let { previous ->
                                TextButton(onClick = { persistEntry(previous); undoProgressEntry = null; aniListImportNotice = "Progress change undone" },
                                    contentPadding = PaddingValues(horizontal = 7.dp, vertical = 0.dp)) {
                                    Text("Undo", color = LibraryAccent, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    if (pendingOutboxCount > 0 || AniListAuthStore.token(context).isNullOrBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (AniListAuthStore.token(context).isNullOrBlank()) "Offline · $pendingOutboxCount changes waiting"
                                else "$pendingOutboxCount changes waiting for AniList",
                                color = if (pendingOutboxCount > 0) Color(0xFFFFC36B) else LibraryMuted,
                                fontSize = 12.sp, modifier = Modifier.weight(1f)
                            )
                            if (!AniListAuthStore.token(context).isNullOrBlank() && pendingOutboxCount > 0) {
                                TextButton(onClick = { AniListSyncScheduler.syncSoon(context) }) { Text("Sync now", color = LibraryAccent, fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }
        }

        if (mediaType == "Videos") {
            item(key = "library-videos") {
                NativeLibraryVideos(
                    refreshToken = refreshToken, isActive = isActive, searchQuery = search,
                    formatFilter = selectedStatus, modifier = Modifier.fillMaxWidth().heightIn(min = 520.dp)
                )
            }
        } else {
            item(key = "library-statistics") {
                val activeCount = allEntries.count { it.status == "Watching" || it.status == "Reading" || it.status == "Repeating" }
                val completedCount = allEntries.count { it.status == "Completed" }
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    LibraryCollectionSummary(total = allEntries.size, active = activeCount, completed = completedCount)
                }
            }
            if (showContinueSection && continueEntries.isNotEmpty() && search.isBlank() && selectedStatus == "All" &&
                smartCollection == "All" && !favouritesOnly && selectedGenre == "All genres" && minimumScore <= 0f) {
                item(key = "library-continue") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(if (mediaType == "Manga") "CONTINUE READING" else "CONTINUE WATCHING",
                                    color = RykoBrand.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text("Pick up where you left off", color = LibraryMuted, fontSize = 12.sp)
                            }
                            Text("${continueEntries.size} ACTIVE", color = LibraryAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(continueEntries, key = { "continue-${it.type}-${it.providerId}" }) { entry ->
                                LibraryContinuePoster(entry, onOpen = { onOpenEntry(entry) }, onProgress = { applyProgress(entry, 1) })
                            }
                        }
                    }
                }
            }

            item(key = "library-toolbar") {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("${filtered.size} TITLES", color = RykoBrand.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
                        Text(sortMode, color = LibraryMuted, fontSize = 12.sp)
                    }
                    if (sortMode == "Custom order" && viewMode == "List") {
                        TextButton(onClick = { reorderMode = !reorderMode }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text(if (reorderMode) "Done" else "Reorder", color = LibraryAccent, fontSize = 12.sp)
                        }
                    }
                    IconButton(onClick = {
                        viewMode = if (viewMode == "Grid") "List" else "Grid"
                        reorderMode = false
                    }) {
                        Icon(if (viewMode == "Grid") Icons.Default.ViewList else Icons.Default.GridView,
                            contentDescription = "Switch library layout", tint = LibraryAccent)
                    }
                    Box {
                        IconButton(onClick = { sortMenuExpanded = true }) { Icon(Icons.Default.Sort, "Sort", tint = LibraryMuted) }
                        DropdownMenu(expanded = sortMenuExpanded, onDismissRequest = { sortMenuExpanded = false }) {
                            sortOptions.forEach { option ->
                                DropdownMenuItem(text = { Text(option) }, onClick = {
                                    sortMode = option; sortMenuExpanded = false
                                    if (option != "Custom order") reorderMode = false
                                })
                            }
                        }
                    }
                }
            }

            if (filtered.isEmpty()) {
                item(key = "library-empty") {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 30.dp, vertical = 60.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(Modifier.size(74.dp).clip(RoundedCornerShape(24.dp)).background(RykoBrand.Surface), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.BookmarkBorder, null, tint = LibraryAccent, modifier = Modifier.size(34.dp))
                        }
                        Spacer(Modifier.height(15.dp))
                        Text(if (search.isBlank()) "Your collection starts here" else "No matching titles",
                            color = RykoBrand.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text(if (search.isBlank()) "Save an anime or manga from its detail page to see it here."
                            else "Try another search or adjust your filters.", color = LibraryMuted, fontSize = 12.sp)
                    }
                }
            } else if (viewMode == "Grid") {
                filtered.chunked(3).forEachIndexed { rowIndex, row ->
                    item(key = "library-grid-row-$rowIndex") {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 6.dp, bottom = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            row.forEach { entry ->
                                Box(Modifier.weight(1f)) {
                                    LibraryGridCard(entry, onOpen = { onOpenEntry(entry) }, onProgress = { applyProgress(entry, 1) })
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            } else {
                items(filtered, key = { "row-${it.type}-${it.provider}-${it.providerId}" }) { entry ->
                    LibraryEntryRow(
                        entry = entry,
                        onStatus = { persistEntry(entry.copy(status = it)) },
                        onOpen = { onOpenEntry(entry) },
                        onRemove = {
                            if (entry.provider.equals("AniList", true)) {
                                LibraryStore.remove(context, entry.type, entry.id, "AniList")
                                if (!AniListAuthStore.token(context).isNullOrBlank()) {
                                    AniListSyncScheduler.syncSoon(context); aniListImportNotice = "Removal queued · syncing with AniList…"
                                } else aniListImportNotice = "Removal saved on this device · it will sync after reconnecting."
                                refreshKey++
                            }
                        },
                        onProgress = { applyProgress(entry, it) },
                        onScore = { persistEntry(entry.copy(score = it)) },
                        reorderMode = reorderMode,
                        onMove = { direction ->
                            val current = LibraryStore.entries(context, mediaType).toMutableList()
                            val index = current.indexOfFirst { it.provider == entry.provider && it.providerId == entry.providerId }
                            val target = index + direction
                            if (index >= 0 && target in current.indices) {
                                val moved = current.removeAt(index); current.add(target, moved)
                                LibraryStore.saveOrder(context, mediaType, current.map { "${it.provider}:${it.providerId}" })
                                sortMode = "Custom order"; refreshKey++
                            }
                        }
                    )
                }
            }
            if (recentActivity.isNotEmpty()) {
                item(key = "library-activity-timeline") {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
                            .clip(RoundedCornerShape(16.dp)).background(RykoBrand.Surface)
                            .border(1.dp, RykoBrand.Border, RoundedCornerShape(16.dp)).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Text("RECENT ACTIVITY", color = RykoBrand.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        recentActivity.forEach { event ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(event.title, color = RykoBrand.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val progressText = if (event.fromProgress != event.toProgress) " · ${event.fromProgress} → ${event.toProgress}" else ""
                                Text("${event.action}$progressText · ${event.status}", color = LibraryMuted, fontSize = 11.sp)
                                Text(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(event.timestamp)),
                                    color = LibraryMuted, fontSize = 10.sp)
                            }
                        }
                    }
                }
            }
        }
    }


    if (showDisplaySettings) {
        ModalBottomSheet(
            onDismissRequest = { showDisplaySettings = false },
            containerColor = RykoBrand.Surface,
            contentColor = RykoBrand.TextPrimary
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("Library display", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text("Choose how your collection is presented. These preferences are saved on this device.", color = LibraryMuted, fontSize = 12.sp)
                Text("LAYOUT", color = LibraryMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = viewMode == "Grid", onClick = { viewMode = "Grid" }, label = { Text("Grid") })
                    FilterChip(selected = viewMode == "List", onClick = { viewMode = "List" }, label = { Text("List") })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Continue watching / reading")
                        Text("Show the quick-resume row above your collection", color = LibraryMuted, fontSize = 12.sp)
                    }
                    Switch(checked = showContinueSection, onCheckedChange = { showContinueSection = it })
                }
                Divider(color = RykoBrand.Border)
                Text("BACKUP & RESTORE", color = LibraryMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                backupNotice?.let { Text(it, color = if (it.contains("failed", true)) Color(0xFFFFA6AE) else LibraryAccent, fontSize = 12.sp) }
                Text("Export your local entries and recent activity as a JSON backup, or restore them later.", color = LibraryMuted, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { exportBackupLauncher.launch("ryko-library-backup.json") }, modifier = Modifier.weight(1f)) {
                        Text("Export backup")
                    }
                    Button(onClick = { importBackupLauncher.launch(arrayOf("application/json", "text/*")) }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = LibraryAccent, contentColor = RykoBrand.OnPrimary)) {
                        Text("Restore backup")
                    }
                }
                Button(onClick = { showDisplaySettings = false }, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = LibraryAccent, contentColor = RykoBrand.OnPrimary)) {
                    Text("Done")
                }
            }
        }
    }

    if (showFilters) {
        ModalBottomSheet(
            onDismissRequest = { showFilters = false },
            containerColor = RykoBrand.Surface,
            contentColor = RykoBrand.TextPrimary
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Filter library", fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        favouritesOnly = false
                        selectedGenre = "All genres"
                        minimumScore = 0f
                        selectedStatus = "All"
                        smartCollection = "All"
                    }) { Text("Reset", color = LibraryAccent) }
                }
                Text("GENRE", color = LibraryMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    genres.forEach { genre ->
                        FilterChip(selected = selectedGenre == genre, onClick = { selectedGenre = genre },
                            label = { Text(genre, fontSize = 12.sp) })
                    }
                }
                Text("MINIMUM SCORE · ${minimumScore.toInt()}/100", color = LibraryMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Slider(value = minimumScore, onValueChange = { minimumScore = it }, valueRange = 0f..100f)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Favourites only", modifier = Modifier.weight(1f))
                    Switch(checked = favouritesOnly, onCheckedChange = { favouritesOnly = it })
                }
                Button(onClick = { showFilters = false }, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = LibraryAccent, contentColor = RykoBrand.OnPrimary)) {
                    Text("Show ${filtered.size} titles")
                }
            }
        }
    }
}


@Composable
private fun LibraryContinuePoster(entry: LibraryEntry, onOpen: () -> Unit, onProgress: () -> Unit) {
    val fraction = if (entry.total > 0) (entry.progress.toFloat() / entry.total).coerceIn(0f, 1f) else 0f
    Column(Modifier.width(116.dp).clickable { onOpen() }, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box {
            AsyncImage(entry.cover.takeIf(String::isNotBlank), entry.title,
                Modifier.fillMaxWidth().height(148.dp).clip(RoundedCornerShape(13.dp)).background(RykoBrand.Card).border(1.dp, RykoBrand.Border, RoundedCornerShape(13.dp)),
                contentScale = ContentScale.Crop)
            Text(if (entry.total > 0) "${entry.progress}/${entry.total}" else "${entry.progress}",
                Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(6.dp))
                    .background(Color(0xD9000000)).padding(horizontal = 6.dp, vertical = 3.dp),
                color = RykoBrand.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Text(entry.title, color = RykoBrand.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, minLines = 2)
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(50)),
            color = LibraryAccent, trackColor = Color(0xFF34343A))
        TextButton(onClick = onProgress, contentPadding = PaddingValues(0.dp), modifier = Modifier.height(26.dp)) {
            Text(if (entry.type == "Manga") "+1 chapter" else "+1 episode", color = LibraryAccent, fontSize = 12.sp)
        }
    }
}

@Composable
private fun LibraryGridCard(entry: LibraryEntry, onOpen: () -> Unit, onProgress: () -> Unit) {
    val fraction = if (entry.total > 0) (entry.progress.toFloat() / entry.total).coerceIn(0f, 1f) else 0f
    val cardShape = RoundedCornerShape(15.dp)
    Column(
        Modifier.fillMaxWidth()
            .clip(cardShape)
            .background(RykoBrand.Surface)
            .border(1.dp, RykoBrand.Border.copy(alpha = 0.95f), cardShape)
            .clickable { onOpen() }
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box {
            AsyncImage(entry.cover.takeIf(String::isNotBlank), entry.title,
                Modifier.fillMaxWidth().aspectRatio(0.68f).clip(RoundedCornerShape(10.dp)).background(RykoBrand.Card).border(1.dp, RykoBrand.Border.copy(alpha = 0.7f), RoundedCornerShape(10.dp)),
                contentScale = ContentScale.Crop)
            Text(entry.status.uppercase(), Modifier.align(Alignment.TopStart).padding(5.dp)
                .widthIn(max = 74.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xD9000000))
                .padding(horizontal = 5.dp, vertical = 3.dp),
                color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (entry.score != null) {
                Row(Modifier.align(Alignment.TopEnd).padding(5.dp).clip(RoundedCornerShape(6.dp))
                    .background(Color(0xD9000000)).padding(horizontal = 5.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Star, null, tint = Color(0xFFFFC36B), modifier = Modifier.size(9.dp))
                    Text(" ${entry.score.toInt()}", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (entry.progress > 0) {
                Text(if (entry.type == "Manga") "CH ${entry.progress}" else "EP ${entry.progress}",
                    Modifier.align(Alignment.BottomEnd).padding(5.dp).clip(RoundedCornerShape(6.dp))
                        .background(Color(0xD9000000)).padding(horizontal = 5.dp, vertical = 3.dp),
                    color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold)
            }
        }
        Text(entry.title, color = RykoBrand.TextPrimary, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (entry.total > 0) "${entry.progress}/${entry.total}" else "${entry.progress}",
                color = LibraryMuted, fontSize = 10.sp, maxLines = 1, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onProgress, contentPadding = PaddingValues(0.dp), modifier = Modifier.height(24.dp)) {
                Text("+1", color = LibraryAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (entry.total > 0) {
            LinearProgressIndicator(progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(50)),
                color = LibraryAccent, trackColor = RykoBrand.Border)
        } else {
            Spacer(Modifier.height(3.dp))
        }
    }
}

@Composable
private fun LibraryCollectionSummary(total: Int, active: Int, completed: Int) {
    Column(
        Modifier.fillMaxWidth().rykoGlass(15.dp, RykoBrand.Surface, 0.32f).padding(horizontal = 9.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("COLLECTION OVERVIEW", color = LibraryMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Text("RYKO LIBRARY", color = LibraryAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            LibrarySummaryMetric("TOTAL TITLES", total)
            LibrarySummaryMetric("IN PROGRESS", active)
            LibrarySummaryMetric("COMPLETED", completed)
        }
        val completion = if (total > 0) completed.toFloat() / total.toFloat() else 0f
        LinearProgressIndicator(
            progress = { completion },
            modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(50)),
            color = LibraryAccent,
            trackColor = Color(0xFF34343A)
        )
        Text(
            if (total > 0) "${(completion * 100).toInt()}% completed" else "Add titles to start building your collection",
            color = LibraryMuted,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun LibrarySummaryMetric(label: String, value: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(value.toString(), color = RykoBrand.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
        Text(label, color = LibraryMuted, fontSize = 8.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun LibraryContinueCard(entry: LibraryEntry, onOpen: () -> Unit, onProgress: (Int) -> Unit) {
    val progressLabel = if (entry.type == "Manga") "CHAPTER ${entry.progress}" else "EPISODE ${entry.progress}"
    val totalLabel = if (entry.total > 0) " / ${entry.total}" else ""
    val fraction = if (entry.total > 0) (entry.progress.toFloat() / entry.total).coerceIn(0f, 1f) else 0f
    Row(
        Modifier.fillMaxWidth().rykoGlass(19.dp, RykoBrand.Surface, 0.38f)
            .clickable { onOpen() }.padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            entry.cover.takeIf(String::isNotBlank),
            entry.title,
            Modifier.width(42.dp).height(57.dp).clip(RoundedCornerShape(10.dp)).background(RykoBrand.Card).border(1.dp, RykoBrand.Border, RoundedCornerShape(10.dp)),
            contentScale = ContentScale.Crop
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                if (entry.type == "Manga") "CONTINUE READING" else "CONTINUE WATCHING",
                color = LibraryAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp
            )
            Text(entry.title, color = RykoBrand.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(progressLabel + totalLabel, color = LibraryMuted, fontSize = 12.sp)
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)),
                color = LibraryAccent,
                trackColor = Color(0xFF34343A)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onProgress(-1) }, modifier = Modifier.size(28.dp), enabled = entry.progress > 0) {
                    Icon(Icons.Default.Remove, "Decrease progress", tint = LibraryMuted, modifier = Modifier.size(15.dp))
                }
                IconButton(onClick = { onProgress(1) }, modifier = Modifier.size(28.dp), enabled = entry.total <= 0 || entry.progress < entry.total) {
                    Icon(Icons.Default.Add, "Increase progress", tint = LibraryAccent, modifier = Modifier.size(15.dp))
                }
                Text("Quick update", color = LibraryMuted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun LibraryEntryRow(
    entry: LibraryEntry,
    onStatus: (String) -> Unit,
    onRemove: () -> Unit,
    onProgress: (Int) -> Unit,
    onScore: (Double?) -> Unit,
    reorderMode: Boolean,
    onOpen: () -> Unit,
    onMove: (Int) -> Unit
) {
    var statusDialogOpen by remember(entry.id) { mutableStateOf(false) }
    val statuses = if (entry.type == "Manga") listOf("Plan to Read", "Reading", "Completed", "On Hold", "Dropped", "Repeating")
        else listOf("Plan to Watch", "Watching", "Completed", "On Hold", "Dropped", "Repeating")
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(RykoBrand.Surface)
            .border(1.dp, RykoBrand.Border.copy(alpha = 0.9f), RoundedCornerShape(16.dp))
            .clickable(enabled = !reorderMode) { onOpen() }
            .padding(horizontal = 9.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(entry.cover.takeIf(String::isNotBlank), entry.title,
            Modifier.width(68.dp).height(96.dp).clip(RoundedCornerShape(11.dp)).background(RykoBrand.Card).border(1.dp, RykoBrand.Border, RoundedCornerShape(11.dp)),
            contentScale = ContentScale.Crop)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(entry.title, color = RykoBrand.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOf(entry.format, entry.type).filter(String::isNotBlank).joinToString(" · "), color = LibraryMuted, fontSize = 12.sp)
            Text("Source · ${entry.provider}", color = LibraryMuted, fontSize = 12.sp)
            Text(entry.status, color = LibraryAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { statusDialogOpen = true }.padding(horizontal = 7.dp, vertical = 4.dp))
            if (entry.provider.equals("AniList", ignoreCase = true)) {
                Text(entry.score?.let { "Your score · ${it.toInt()}/100" } ?: "Your score · Not rated", color = LibraryMuted, fontSize = 12.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(if (entry.type == "Manga") {
                    if (entry.total > 0) "Ch. ${entry.progress}/${entry.total}" else "Ch. ${entry.progress}"
                } else {
                    if (entry.total > 0) "Ep. ${entry.progress}/${entry.total}" else "Ep. ${entry.progress}"
                }, color = LibraryMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                IconButton(onClick = { onProgress(-1) }, modifier = Modifier.size(27.dp), enabled = entry.progress > 0) {
                    Icon(Icons.Default.Remove, "Decrease progress", tint = LibraryMuted, modifier = Modifier.size(15.dp))
                }
                IconButton(onClick = { onProgress(1) }, modifier = Modifier.size(27.dp), enabled = entry.total <= 0 || entry.progress < entry.total) {
                    Icon(Icons.Default.Add, "Increase progress", tint = LibraryAccent, modifier = Modifier.size(15.dp))
                }
            }
            if (entry.total > 0) LinearProgressIndicator(
                progress = { (entry.progress.toFloat() / entry.total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)),
                color = LibraryAccent, trackColor = Color(0xFF34343A))
        }
        if (reorderMode) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(onClick = { onMove(-1) }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.ArrowUpward, "Move entry up", tint = LibraryAccent, modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = { onMove(1) }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.ArrowDownward, "Move entry down", tint = LibraryAccent, modifier = Modifier.size(17.dp))
                }
            }
        } else {
            IconButton(onClick = { statusDialogOpen = true }) {
                Icon(Icons.Default.Sort, "Change status and library options", tint = LibraryMuted)
            }
        }
    }
    if (statusDialogOpen) LibraryStatusDialog(
        title = entry.title,
        subtitle = if (entry.type == "Manga") "Update your reading status" else "Update your watching status",
        statuses = statuses, selectedStatus = entry.status,
        onSelect = { onStatus(it); statusDialogOpen = false },
        onRemove = { onRemove(); statusDialogOpen = false },
        selectedScore = entry.score,
        onScoreSave = if (entry.provider.equals("AniList", ignoreCase = true)) ({ score -> onScore(score); statusDialogOpen = false }) else null,
        onDismiss = { statusDialogOpen = false })
}
