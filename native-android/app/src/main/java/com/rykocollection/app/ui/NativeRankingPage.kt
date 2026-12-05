package com.rykocollection.app.ui

import com.rykocollection.app.ui.theme.RykoBrand

import androidx.compose.animation.core.animateFloatAsState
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

private val RankAccent get() = RykoBrand.Primary
private val RankMuted get() = RykoBrand.TextSecondary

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
        modifier = Modifier.fillMaxSize().background(RykoBrand.BackgroundBrush),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 140.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(RykoBrand.SurfaceRaised, RykoBrand.Surface, RykoBrand.Background)))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Text("MYANIMELIST COMMUNITY", color = RankAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp)
                Text(if (manga) "Top Manga" else "Top Anime", color = RykoBrand.TextPrimary, fontSize = 25.sp, fontWeight = FontWeight.ExtraBold)
                Text("Ranked using MyAnimeList community scores and member counts via Tenrai.", color = RykoBrand.TextSecondary, fontSize = 12.sp)
                Text("These are MAL community ratings, not your personal rating.", color = RankMuted, fontSize = 12.sp)
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(RykoBrand.Card).padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf("Anime", "Manga").forEachIndexed { index, label ->
                    val selected = manga == (index == 1)
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .background(if (selected) RykoBrand.Primary else Color.Transparent)
                            .clickable { manga = index == 1 }.padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, color = if (selected) RykoBrand.OnPrimary else RankMuted, fontSize = 12.sp,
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
                        label = { Text(label, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = RykoBrand.Primary,
                            selectedLabelColor = RykoBrand.OnPrimary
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
                    focusedTextColor = RykoBrand.TextPrimary, unfocusedTextColor = RykoBrand.TextPrimary,
                    focusedBorderColor = RankAccent, unfocusedBorderColor = RykoBrand.Border,
                    cursorColor = RankAccent
                ),
                shape = RoundedCornerShape(14.dp)
            )
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("MAL LEADERBOARD", color = RykoBrand.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
                    Text(if (sort == "TOP_RATED") "Titles with more than 1,000 list entries" else "Community metadata · Served by Tenrai", color = RankMuted, fontSize = 12.sp)
                }
                IconButton(onClick = { retry++ }) { Icon(Icons.Default.Refresh, "Refresh MAL rankings", tint = RankAccent) }
            }
        }
        if (loading) {
            item { Box(Modifier.fillMaxWidth().padding(35.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = RankAccent) } }
        } else if (error != null) {
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(RykoBrand.Card).padding(18.dp)) {
                    Text("MAL rankings unavailable", color = RykoBrand.TextPrimary, fontWeight = FontWeight.Bold)
                    Text(error.orEmpty(), color = RankMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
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
                    item { RankSpotlightCard(visibleRows.first(), 1) }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            visibleRows.drop(1).take(2).forEachIndexed { index, entry ->
                                RankRunnerUpCard(entry, index + 2, Modifier.weight(1f))
                            }
                        }
                    }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (search.isBlank()) "FULL LEADERBOARD" else "SEARCH RESULTS", color = RykoBrand.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.2.sp)
                        Spacer(Modifier.weight(1f))
                        Text("${visibleRows.size} titles", color = RankMuted, fontSize = 12.sp)
                    }
                }
                items(if (search.isBlank() && visibleRows.size >= 3) visibleRows.drop(3) else visibleRows, key = { it.id }) { row ->
                    MalRankCard(row = row, rank = rows.indexOfFirst { it.id == row.id } + 1)
                }
            }
        }
        item {
            Text("Source: Tenrai API (unofficial MyAnimeList catalogue). Score is the MAL community average; members is the number of MAL users with the title on their lists.", color = RankMuted, fontSize = 12.sp, lineHeight = 14.sp)
        }
    }
}

@Composable
private fun RankSpotlightCard(row: AniListRankMedia, rank: Int) {
    Box(Modifier.fillMaxWidth().height(238.dp).clip(RoundedCornerShape(24.dp)).background(RykoBrand.Card)) {
        AsyncImage(model = row.coverImage?.url, contentDescription = row.title.display, modifier = Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x22000000), Color(0xF0000000)))))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("MAL #$rank", color = Color(0xFF17130B), fontSize = 12.sp, fontWeight = FontWeight.Black, modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0xFFFFD77A)).padding(horizontal = 10.dp, vertical = 5.dp))
                Text("TOP RATED", color = RykoBrand.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
            }
            Text(row.title.display, color = RykoBrand.TextPrimary, fontSize = 23.sp, lineHeight = 27.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(row.averageScore?.let { String.format("%.1f", it / 10f) } ?: "—", color = Color(0xFFFFD77A), fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
                Text(" / 10", color = RykoBrand.TextPrimary, fontSize = 12.sp)
                Spacer(Modifier.width(12.dp))
                Text("${row.popularity?.toString() ?: "—"} MAL members", color = RykoBrand.TextSecondary, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun RankRunnerUpCard(row: AniListRankMedia, rank: Int, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(17.dp)).background(RykoBrand.Card).padding(9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("#$rank · TOP THREE", color = RankAccent, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
        AsyncImage(model = row.coverImage?.url, contentDescription = row.title.display, modifier = Modifier.fillMaxWidth().height(118.dp).clip(RoundedCornerShape(11.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        Text(row.title.display, color = RykoBrand.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
        Text(row.averageScore?.let { String.format("%.1f", it / 10f) } ?: "—", color = Color(0xFFFFD77A), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun MalRankCard(row: AniListRankMedia, rank: Int) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp))
            .background(RykoBrand.Card).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Box(Modifier.width(29.dp).height(76.dp).clip(RoundedCornerShape(10.dp)).background(RykoBrand.Card), contentAlignment = Alignment.Center) {
            Text(rank.toString().padStart(2, '0'), color = if (rank <= 10) Color(0xFFFFD77A) else RankMuted, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
        }
        AsyncImage(model = row.coverImage?.url, contentDescription = row.title.display, modifier = Modifier.width(57.dp).height(76.dp).clip(RoundedCornerShape(10.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(row.title.display, color = RykoBrand.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(row.format?.replace('_', ' '), row.seasonYear?.toString(), row.status?.replace('_', ' ')).joinToString(" · ").ifBlank { "MyAnimeList title" }, color = RankMuted, fontSize = 12.sp, maxLines = 1)
            Text("${row.popularity?.toString() ?: "—"} MAL members", color = RankMuted, fontSize = 12.sp)
            val scoreProgress = animateFloatAsState(
                targetValue = ((row.averageScore ?: 0) / 100f).coerceIn(0f, 1f),
                label = "ranking-score-progress"
            )
            Box(
                Modifier.fillMaxWidth().padding(top = 2.dp).height(4.dp)
                    .clip(RoundedCornerShape(50)).background(RykoBrand.SurfaceRaised)
            ) {
                Box(
                    Modifier.fillMaxWidth(scoreProgress.value).fillMaxHeight()
                        .clip(RoundedCornerShape(50))
                        .background(Brush.horizontalGradient(listOf(RykoBrand.Secondary, RykoBrand.Primary)))
                )
            }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.averageScore?.let { String.format("%.1f", it / 10f) } ?: "—", color = Color(0xFFFFD77A), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
            Text("SCORE", color = RankMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        }
    }
}
