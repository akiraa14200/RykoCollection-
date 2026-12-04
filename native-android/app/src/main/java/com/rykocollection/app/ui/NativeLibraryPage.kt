package com.rykocollection.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.material3.*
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
import kotlinx.coroutines.launch

private val LibraryBg = Color(0xFF08080B)
private val LibraryAccent = Color(0xFFA99BFF)
private val LibraryMuted = Color(0xFFAAA8B5)

@Composable
fun NativeLibraryPage(refreshToken: Int = 0, isActive: Boolean = true, onOpenEntry: (LibraryEntry) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val storeRevision = LibraryStore.revision.intValue
    var aniListImportNotice by remember { mutableStateOf<String?>(null) }
    var undoProgressEntry by remember { mutableStateOf<LibraryEntry?>(null) }
    var pendingOutboxCount by remember { mutableIntStateOf(0) }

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
    var sortMode by remember { mutableStateOf(if (LibraryStore.hasCustomOrder(context, "Anime")) "Custom order" else "Recently updated") }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var reorderMode by remember { mutableStateOf(false) }
    var refreshKey by remember { mutableIntStateOf(0) }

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
    val sortOptions = listOf("Recently updated", "Recently added", "Title A–Z", "Highest score", "Most progress") +
        if (hasCustomOrder) listOf("Custom order") else emptyList()
    val filtered = remember(allEntries, selectedStatus, search, hasCustomOrder, reorderMode, sortMode) {
        val matching = allEntries
            .filter { selectedStatus == "All" || it.status == selectedStatus }
            .filter {
                search.isBlank() || it.title.contains(search, ignoreCase = true) ||
                    it.format.contains(search, ignoreCase = true) ||
                    it.genres.any { genre -> genre.contains(search, ignoreCase = true) }
            }
        when {
            sortMode == "Custom order" && hasCustomOrder -> matching
            reorderMode -> matching
            sortMode == "Recently added" -> matching.sortedByDescending { it.savedAt }
            sortMode == "Title A–Z" -> matching.sortedBy { it.title.lowercase() }
            sortMode == "Highest score" -> matching.sortedByDescending { it.score ?: -1.0 }
            sortMode == "Most progress" -> matching.sortedByDescending { it.progress }
            else -> matching.sortedByDescending { it.updatedAt }
        }
    }
    val continueEntry = remember(allEntries, mediaType) {
        val activeStatus = if (mediaType == "Manga") "Reading" else "Watching"
        allEntries.filter { it.status == activeStatus }.maxByOrNull { it.updatedAt }
    }

    Column(Modifier.fillMaxSize().background(LibraryBg)) {
        aniListImportNotice?.let { notice ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    notice,
                    color = if (notice.contains("failed", true)) Color(0xFFFFA6AE) else LibraryMuted,
                    fontSize = 10.sp,
                    modifier = Modifier.weight(1f)
                )
                undoProgressEntry?.let { previous ->
                    TextButton(
                        onClick = {
                            persistEntry(previous)
                            undoProgressEntry = null
                            aniListImportNotice = "Progress change undone"
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) { Text("Undo", color = LibraryAccent, fontSize = 11.sp) }
                }
            }
        }
        if (pendingOutboxCount > 0 || AniListAuthStore.token(context).isNullOrBlank()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (AniListAuthStore.token(context).isNullOrBlank())
                        "Offline · $pendingOutboxCount changes waiting"
                    else "$pendingOutboxCount changes waiting for AniList",
                    color = if (pendingOutboxCount > 0) Color(0xFFFFC36B) else LibraryMuted,
                    fontSize = 10.sp,
                    modifier = Modifier.weight(1f)
                )
                if (!AniListAuthStore.token(context).isNullOrBlank() && pendingOutboxCount > 0) {
                    TextButton(
                        onClick = { AniListSyncScheduler.syncSoon(context) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) { Text("Sync now", color = LibraryAccent, fontSize = 10.sp) }
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("MY COLLECTION", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp,
                    modifier = Modifier.weight(1f), maxLines = 1)
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    modifier = Modifier.weight(1.45f).height(44.dp),
                    singleLine = true,
                    placeholder = { Text("Search library", fontSize = 11.sp, maxLines = 1) },
                    leadingIcon = { Icon(Icons.Default.Search, null, modifier = Modifier.size(17.dp)) },
                    trailingIcon = {
                        if (search.isNotEmpty()) IconButton(onClick = { search = "" }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Close, "Clear search", modifier = Modifier.size(16.dp))
                        }
                    },
                    shape = RoundedCornerShape(13.dp),
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 11.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        focusedBorderColor = LibraryAccent, unfocusedBorderColor = Color(0xFF33333A),
                        focusedLeadingIconColor = LibraryAccent, unfocusedLeadingIconColor = LibraryMuted,
                        focusedPlaceholderColor = LibraryMuted, unfocusedPlaceholderColor = LibraryMuted,
                        cursorColor = LibraryAccent
                    )
                )
                TextButton(onClick = { reorderMode = !reorderMode }, contentPadding = PaddingValues(horizontal = 3.dp, vertical = 0.dp)) {
                    Icon(Icons.Default.Sort, contentDescription = if (reorderMode) "Finish reordering" else "Reorder", tint = LibraryAccent, modifier = Modifier.size(17.dp))
                }
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF17171C)).padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                types.forEachIndexed { index, label ->
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .background(if (selectedType == index) Color(0xFF34313F) else Color.Transparent)
                            .clickable {
                                selectedType = index
                                selectedStatus = "All"
                                sortMode = if (LibraryStore.hasCustomOrder(context, label)) "Custom order" else "Recently updated"
                            }
                              .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, color = if (selectedType == index) Color.White else LibraryMuted, fontSize = 12.sp, fontWeight = if (selectedType == index) FontWeight.Bold else FontWeight.Medium)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    statusOptions.forEach { status ->
                        FilterChip(
                            selected = selectedStatus == status,
                            onClick = { selectedStatus = status },
                            label = { Text("$status · ${if (status == "All") allEntries.size else counts[status] ?: 0}", fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF34313F),
                                selectedLabelColor = Color.White,
                            )
                        )
                    }
            }
        }

        when (mediaType) {
            "Videos" -> NativeLibraryVideos(
                refreshToken = refreshToken,
                isActive = isActive,
                searchQuery = search,
                formatFilter = selectedStatus,
                modifier = Modifier.weight(1f)
            )
            else -> {
                LibraryCollectionSummary(
                    total = allEntries.size,
                    active = counts[if (mediaType == "Manga") "Reading" else "Watching"] ?: 0,
                    completed = counts["Completed"] ?: 0
                )
                if (continueEntry != null && search.isBlank() && selectedStatus == "All") {
                    LibraryContinueCard(
                        entry = continueEntry,
                        onOpen = { onOpenEntry(continueEntry) },
                        onProgress = { delta -> applyProgress(continueEntry, delta) }
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("${filtered.size} titles", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Box {
                        TextButton(onClick = { sortMenuExpanded = true }) {
                            Icon(Icons.Default.Sort, null, tint = LibraryAccent, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(sortMode, color = LibraryAccent, fontSize = 11.sp)
                        }
                        DropdownMenu(expanded = sortMenuExpanded, onDismissRequest = { sortMenuExpanded = false }) {
                            sortOptions.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option) },
                                    onClick = {
                                        sortMode = option
                                        sortMenuExpanded = false
                                        if (option != "Custom order") reorderMode = false
                                    }
                                )
                            }
                        }
                    }
                }
                if (reorderMode && (search.isNotBlank() || selectedStatus != "All")) {
                    Text("Clear search and select All to rearrange your full list.",
                        color = LibraryMuted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
                if (filtered.isEmpty()) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 45.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Icon(Icons.Default.BookmarkBorder, null, tint = LibraryAccent, modifier = Modifier.size(38.dp))
                        Text(if (search.isBlank()) "Your $mediaType library is empty" else "No matching titles", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(
                            if (search.isBlank()) "Open an anime or manga entry and tap the bookmark icon to add it here."
                            else "Try another title or clear your search.",
                            color = LibraryMuted, fontSize = 12.sp
                        )
                    }
                } else {
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 5.dp, bottom = 108.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filtered, key = { "${it.type}-${it.provider}-${it.providerId}" }) { entry ->
                            LibraryEntryRow(
                                entry = entry,
                                onStatus = { status ->
                                    persistEntry(entry.copy(status = status))
                                },
                                onOpen = { onOpenEntry(entry) },
                                onRemove = {
                                    if (entry.provider.equals("AniList", ignoreCase = true)) {
                                        // LibraryStore writes a durable deletion tombstone before
                                        // removing the cached row; the worker sends it after login.
                                        LibraryStore.remove(context, entry.type, entry.id, "AniList")
                                        if (!AniListAuthStore.token(context).isNullOrBlank()) {
                                            AniListSyncScheduler.syncSoon(context)
                                            aniListImportNotice = "Removal queued · syncing with AniList…"
                                        } else {
                                            aniListImportNotice = "Removal saved on this device · it will sync after reconnecting."
                                        }
                                        refreshKey++
                                    }
                                },
                                onProgress = { delta -> applyProgress(entry, delta) },
                                onScore = { score -> persistEntry(entry.copy(score = score)) },
                                reorderMode = reorderMode && search.isBlank() && selectedStatus == "All",
                                onMove = { direction ->
                                    val current = LibraryStore.entries(context, mediaType).toMutableList()
                                    val index = current.indexOfFirst { it.provider == entry.provider && it.providerId == entry.providerId }
                                    val target = index + direction
                                    if (index >= 0 && target in current.indices) {
                                        val moved = current.removeAt(index)
                                        current.add(target, moved)
                                        LibraryStore.saveOrder(context, mediaType, current.map { "${it.provider}:${it.providerId}" })
                                        sortMode = "Custom order"
                                        refreshKey++
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryCollectionSummary(total: Int, active: Int, completed: Int) {
    Column(
        Modifier.fillMaxWidth().rykoGlass(15.dp, Color(0xD91B1B1F), 0.32f).padding(horizontal = 9.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("COLLECTION OVERVIEW", color = LibraryMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Text("RYKO LIBRARY", color = LibraryAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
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
            fontSize = 9.sp
        )
    }
}

@Composable
private fun LibrarySummaryMetric(label: String, value: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(value.toString(), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
        Text(label, color = LibraryMuted, fontSize = 8.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun LibraryContinueCard(entry: LibraryEntry, onOpen: () -> Unit, onProgress: (Int) -> Unit) {
    val progressLabel = if (entry.type == "Manga") "CHAPTER ${entry.progress}" else "EPISODE ${entry.progress}"
    val totalLabel = if (entry.total > 0) " / ${entry.total}" else ""
    val fraction = if (entry.total > 0) (entry.progress.toFloat() / entry.total).coerceIn(0f, 1f) else 0f
    Row(
        Modifier.fillMaxWidth().rykoGlass(19.dp, Color(0xD91B1B1F), 0.38f)
            .clickable { onOpen() }.padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            entry.cover.takeIf(String::isNotBlank),
            entry.title,
            Modifier.width(42.dp).height(57.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF29292F)),
            contentScale = ContentScale.Crop
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                if (entry.type == "Manga") "CONTINUE READING" else "CONTINUE WATCHING",
                color = LibraryAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp
            )
            Text(entry.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(progressLabel + totalLabel, color = LibraryMuted, fontSize = 10.sp)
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
                Text("Quick update", color = LibraryMuted, fontSize = 9.sp)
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
        Modifier.fillMaxWidth().rykoGlass(16.dp, Color(0xD91B1B1F), 0.32f).clickable(enabled = !reorderMode) { onOpen() }.padding(7.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(entry.cover.takeIf(String::isNotBlank), entry.title,
            Modifier.width(64.dp).height(88.dp).clip(RoundedCornerShape(11.dp)).background(Color(0xFF29292F)),
            contentScale = ContentScale.Crop)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(entry.title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOf(entry.format, entry.type).filter(String::isNotBlank).joinToString(" · "), color = LibraryMuted, fontSize = 10.sp)
            Text("Source · ${entry.provider}", color = LibraryMuted, fontSize = 9.sp)
            Text(entry.status, color = LibraryAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { statusDialogOpen = true }.padding(horizontal = 7.dp, vertical = 4.dp))
            if (entry.provider.equals("AniList", ignoreCase = true)) {
                Text(entry.score?.let { "Your score · ${it.toInt()}/100" } ?: "Your score · Not rated", color = LibraryMuted, fontSize = 9.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(if (entry.type == "Manga") {
                    if (entry.total > 0) "Ch. ${entry.progress}/${entry.total}" else "Ch. ${entry.progress}"
                } else {
                    if (entry.total > 0) "Ep. ${entry.progress}/${entry.total}" else "Ep. ${entry.progress}"
                }, color = LibraryMuted, fontSize = 10.sp, modifier = Modifier.weight(1f))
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
