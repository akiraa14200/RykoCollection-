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
    var selectedType by remember { mutableIntStateOf(0) }
    var selectedStatus by remember { mutableStateOf("All") }
    var search by remember { mutableStateOf("") }
    var sortMode by remember { mutableStateOf(if (LibraryStore.hasCustomOrder(context, "Anime")) "Custom order" else "Recently updated") }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var reorderMode by remember { mutableStateOf(false) }
    var refreshKey by remember { mutableIntStateOf(0) }
    fun persistEntry(entry: LibraryEntry) {
        LibraryStore.update(context, entry)
        refreshKey++
    }
    val types = listOf("Anime", "Manga", "Videos")
    val mediaType = types[selectedType]
    val statusOptions = when (mediaType) {
        "Anime" -> listOf("All", "Watching", "Plan to Watch", "Completed", "On Hold", "Dropped", "Repeating")
        "Manga" -> listOf("All", "Reading", "Plan to Read", "Completed", "On Hold", "Dropped", "Repeating")
        else -> listOf("All", "Videos", "Shorts")
    }
    val allEntries = remember(refreshKey, selectedType, refreshToken, storeRevision) {
        if (mediaType == "Videos") emptyList() else LibraryStore.entries(context, mediaType)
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
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("My Library", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.ExtraBold)
                    Text("Your personal anime, manga & video collection", color = LibraryMuted, fontSize = 11.sp)
                }
                TextButton(onClick = { reorderMode = !reorderMode }) {
                    Icon(Icons.Default.Sort, contentDescription = null, tint = LibraryAccent)
                    Spacer(Modifier.width(4.dp))
                    Text(if (reorderMode) "Done" else "Reorder", color = LibraryAccent, fontSize = 12.sp)
                }
            }
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Search your library", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = {
                    if (search.isNotEmpty()) IconButton(onClick = { search = "" }) {
                        Icon(Icons.Default.Close, "Clear search")
                    }
                },
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                    focusedBorderColor = LibraryAccent, unfocusedBorderColor = Color(0xFF33333A),
                    focusedLeadingIconColor = LibraryAccent, unfocusedLeadingIconColor = LibraryMuted,
                    focusedPlaceholderColor = LibraryMuted, unfocusedPlaceholderColor = LibraryMuted,
                    cursorColor = LibraryAccent
                )
            )
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFF17171C)).padding(4.dp),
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
                            .padding(vertical = 10.dp),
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
                        onProgress = { delta ->
                            val maximum = continueEntry.total.takeIf { it > 0 } ?: Int.MAX_VALUE
                            persistEntry(continueEntry.copy(progress = (continueEntry.progress + delta).coerceIn(0, maximum)))
                        }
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
                        contentPadding = PaddingValues(start = 13.dp, end = 13.dp, top = 9.dp, bottom = 145.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(filtered, key = { "${it.type}-${it.provider}-${it.providerId}" }) { entry ->
                            LibraryEntryRow(
                                entry = entry,
                                onStatus = { status ->
                                    persistEntry(entry.copy(status = status))
                                },
                                onOpen = { onOpenEntry(entry) },
                                onRemove = {
                                    LibraryStore.remove(context, entry.type, entry.id, entry.provider)
                                    refreshKey++
                                },
                                onProgress = { delta ->
                                    val maximum = entry.total.takeIf { it > 0 } ?: Int.MAX_VALUE
                                    persistEntry(entry.copy(progress = (entry.progress + delta).coerceIn(0, maximum)))
                                },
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
        Modifier.fillMaxWidth().rykoGlass(19.dp, Color(0xD91B1B1F), 0.32f).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp)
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
            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)),
            color = LibraryAccent,
            trackColor = Color(0xFF34343A)
        )
        Text(
            if (total > 0) "${(completion * 100).toInt()}% completed" else "Add titles to start building your collection",
            color = LibraryMuted,
            fontSize = 10.sp
        )
    }
}

@Composable
private fun LibrarySummaryMetric(label: String, value: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(value.toString(), color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold)
        Text(label, color = LibraryMuted, fontSize = 9.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun LibraryContinueCard(entry: LibraryEntry, onOpen: () -> Unit, onProgress: (Int) -> Unit) {
    val progressLabel = if (entry.type == "Manga") "CHAPTER ${entry.progress}" else "EPISODE ${entry.progress}"
    val totalLabel = if (entry.total > 0) " / ${entry.total}" else ""
    val fraction = if (entry.total > 0) (entry.progress.toFloat() / entry.total).coerceIn(0f, 1f) else 0f
    Row(
        Modifier.fillMaxWidth().rykoGlass(19.dp, Color(0xD91B1B1F), 0.38f)
            .clickable { onOpen() }.padding(11.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            entry.cover.takeIf(String::isNotBlank),
            entry.title,
            Modifier.width(58.dp).height(79.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF29292F)),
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
        Modifier.fillMaxWidth().rykoGlass(18.dp, Color(0xD91B1B1F), 0.32f).clickable(enabled = !reorderMode) { onOpen() }.padding(9.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(entry.cover.takeIf(String::isNotBlank), entry.title,
            Modifier.width(76.dp).height(105.dp).clip(RoundedCornerShape(11.dp)).background(Color(0xFF29292F)),
            contentScale = ContentScale.Crop)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(entry.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
