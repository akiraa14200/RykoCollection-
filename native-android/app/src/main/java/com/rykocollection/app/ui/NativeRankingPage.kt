package com.rykocollection.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.rykocollection.app.data.TenraiRankingRepository
import com.rykocollection.app.data.AniListRankMedia

private val RankAccent = Color(0xFFA99BFF)
private val RankMuted = Color(0xFFAAA8B5)

@Composable
fun NativeRankingPage() {
    TenraiRankingContent()
}

@Composable
private fun TenraiRankingContent() {
    var manga by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf("TOP_RATED") }
    var retry by remember { mutableIntStateOf(0) }
    var rows by remember { mutableStateOf<List<AniListRankMedia>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf("") }

    LaunchedEffect(manga, sort, retry) {
        loading = true
        error = null
        try {
            rows = TenraiRankingRepository().rankedMedia(manga, sort)
        } catch (t: Throwable) {
            error = t.message ?: "MAL rankings could not be loaded."
        } finally {
            loading = false
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(Color(0xFF08080C)),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 140.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF30264D), Color(0xFF17151F), Color(0xFF111116))))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Text("MYANIMELIST COMMUNITY", color = RankAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp)
                Text(if (manga) "Top Manga" else "Top Anime", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.ExtraBold)
                Text("Ranked using MyAnimeList community scores and member counts via Tenrai.", color = Color(0xFFD4D0DF), fontSize = 11.sp)
                Text("These are MAL community ratings, not your personal rating.", color = RankMuted, fontSize = 9.sp)
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(Color(0xFF19191F)).padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf("Anime", "Manga").forEachIndexed { index, label ->
                    val selected = manga == (index == 1)
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .background(if (selected) Color(0xFF393247) else Color.Transparent)
                            .clickable { manga = index == 1 }.padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, color = if (selected) Color.White else RankMuted, fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("TOP_RATED" to "Top Rated", "POPULARITY" to "Popular", "TRENDING" to "Trending").forEach { (key, label) ->
                    FilterChip(
                        selected = sort == key,
                        onClick = { sort = key },
                        label = { Text(label, fontSize = 10.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF393247),
                            selectedLabelColor = Color.White
                        )
                    )
                }
            }
        }
        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Search ranked titles…", color = RankMuted) },
                leadingIcon = { Icon(Icons.Default.Search, null, tint = RankAccent) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                    focusedBorderColor = RankAccent, unfocusedBorderColor = Color(0xFF34323B),
                    cursorColor = RankAccent
                ),
                shape = RoundedCornerShape(14.dp)
            )
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("MAL LEADERBOARD", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
                    Text(if (sort == "TOP_RATED") "Titles with more than 1,000 list entries" else "Community metadata · Served by Tenrai", color = RankMuted, fontSize = 9.sp)
                }
                IconButton(onClick = { retry++ }) { Icon(Icons.Default.Refresh, "Refresh MAL rankings", tint = RankAccent) }
            }
        }
        if (loading) {
            item { Box(Modifier.fillMaxWidth().padding(35.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = RankAccent) } }
        } else if (error != null) {
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xFF1B1A22)).padding(18.dp)) {
                    Text("MAL rankings unavailable", color = Color.White, fontWeight = FontWeight.Bold)
                    Text(error.orEmpty(), color = RankMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 6.dp))
                    TextButton(onClick = { retry++ }) { Text("Try again", color = RankAccent) }
                }
            }
        } else if (rows.isEmpty()) {
            item { Text("No ranked titles were returned.", color = RankMuted, modifier = Modifier.fillMaxWidth().padding(24.dp)) }
        } else {
            val visibleRows = rows.filter { it.title.display.contains(search.trim(), ignoreCase = true) }
            if (visibleRows.isEmpty()) {
                item { Text("No titles match your search.", color = RankMuted, modifier = Modifier.fillMaxWidth().padding(24.dp)) }
            } else {
                if (search.isBlank() && visibleRows.size >= 3) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Text("TOP THREE", color = RankAccent, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.3.sp)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                                visibleRows.take(3).forEachIndexed { index, entry ->
                                    Column(Modifier.weight(1f).clip(RoundedCornerShape(15.dp)).background(Color(0xFF191820)).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("#${index + 1}", color = if (index == 0) Color(0xFFFFD77A) else RankAccent, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
                                        AsyncImage(model = entry.coverImage?.url, contentDescription = entry.title.display, modifier = Modifier.fillMaxWidth().height(116.dp).clip(RoundedCornerShape(9.dp)))
                                        Text(entry.title.display, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text(entry.averageScore?.let { String.format("%.1f", it / 10f) } ?: "—", color = RankAccent, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                                    }
                                }
                            }
                        }
                    }
                }
                items(visibleRows, key = { it.id }) { row ->
                    MalRankCard(row = row, rank = rows.indexOfFirst { it.id == row.id } + 1)
                }
            }
        }
        item {
            Text("Source: Tenrai API (unofficial MyAnimeList catalogue). Score is the MAL community average; members is the number of MAL users with the title on their lists.", color = RankMuted, fontSize = 9.sp, lineHeight = 14.sp)
        }
    }
}

@Composable
private fun MalRankCard(row: AniListRankMedia, rank: Int) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF17171D)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Column(Modifier.width(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("#$rank", color = if (rank <= 3) Color(0xFFFFD77A) else RankMuted, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
            if (rank == 1) Text("TOP", color = Color(0xFFFFD77A), fontSize = 8.sp, fontWeight = FontWeight.Bold)
        }
        AsyncImage(
            model = row.coverImage?.url,
            contentDescription = row.title.display,
            modifier = Modifier.width(65.dp).height(88.dp).clip(RoundedCornerShape(10.dp))
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(row.title.display, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(row.format?.replace('_', ' '), row.seasonYear?.toString(), row.status?.replace('_', ' ')).joinToString(" · "), color = RankMuted, fontSize = 9.sp, maxLines = 1)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(row.averageScore?.let { String.format("%.1f", it / 10f) } ?: "—", color = RankAccent, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
                Text(" / 10 MAL score", color = RankMuted, fontSize = 9.sp, modifier = Modifier.padding(bottom = 3.dp))
            }
            Text("MAL members · ${row.popularity?.toString() ?: "—"}", color = RankMuted, fontSize = 9.sp)
        }
    }
}
