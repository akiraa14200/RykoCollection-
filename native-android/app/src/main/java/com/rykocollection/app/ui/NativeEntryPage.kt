package com.rykocollection.app.ui

import com.rykocollection.app.ui.theme.RykoBrand

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.rykocollection.app.data.*
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val EBg get() = RykoBrand.Background
private val ESurface get() = RykoBrand.Card
private val EAccent get() = RykoBrand.Primary
private val EMuted get() = RykoBrand.TextSecondary

@Composable
fun NativeEntryPage(id:Int,mangaMode:Boolean,providerName:String = "AniList",onSignIn:()->Unit = {}) {
    val context= LocalContext.current
    val density = LocalDensity.current
    val heroHeightPx = with(density) { 276.dp.toPx() }
    var heroCollapsePx by remember(id, mangaMode, providerName) { mutableFloatStateOf(0f) }
    val entryNestedScroll = remember(heroHeightPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y >= 0f || heroCollapsePx >= heroHeightPx) return Offset.Zero
                val consumed = minOf(-available.y, heroHeightPx - heroCollapsePx)
                heroCollapsePx += consumed
                return Offset(0f, -consumed)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (available.y <= 0f || heroCollapsePx <= 0f) return Offset.Zero
                val expanded = minOf(available.y, heroCollapsePx)
                heroCollapsePx -= expanded
                return Offset(0f, expanded)
            }
        }
    }
    val scope= rememberCoroutineScope()
    var media by remember(id, mangaMode, providerName){ mutableStateOf<AniListDetail?>(null) }
    var loading by remember(id, mangaMode, providerName){ mutableStateOf(true) }
    var error by remember(id, mangaMode, providerName){ mutableStateOf<String?>(null) }
    var tab by remember(id, mangaMode, providerName){ mutableIntStateOf(0) }
    var chars by remember(id, mangaMode, providerName){ mutableStateOf<List<AniListCharacterEdge>>(emptyList()) }
    var page by remember(id, mangaMode, providerName){ mutableIntStateOf(1) }
    var hasMore by remember(id, mangaMode, providerName){ mutableStateOf(false) }
    var loadingMore by remember{ mutableStateOf(false) }
    var selected by remember{ mutableStateOf<AniListCharacterEdge?>(null) }
    var isSaved by remember(id, mangaMode, providerName) { mutableStateOf(providerName.equals("AniList", true) && LibraryStore.entries(context, if (mangaMode) "Manga" else "Anime").any { it.provider.equals("AniList", true) && it.providerId == id.toString() && it.anilistEntryId != null && it.remoteUpdatedAt > 0L }) }
    var showLibraryStatus by remember(id, mangaMode, providerName) { mutableStateOf(false) }
    var savingToAniList by remember(id, mangaMode, providerName) { mutableStateOf(false) }
    var aniListSaveFeedback by remember(id, mangaMode, providerName) { mutableStateOf<String?>(null) }
    var aniListSaveFailure by remember(id, mangaMode, providerName) { mutableStateOf<String?>(null) }
    var pendingAniListSave by remember(id, mangaMode, providerName) { mutableStateOf<LibraryEntry?>(null) }
    var showAniListConnectPrompt by remember(id, mangaMode, providerName) { mutableStateOf(false) }
    var showAniListOnlyPrompt by remember(id, mangaMode, providerName) { mutableStateOf(false) }
    var showOpinionDialog by remember(id) { mutableStateOf(false) }
    var showPlatformDialog by remember(id) { mutableStateOf(false) }
    var platformChoices by remember(id) { mutableStateOf<List<AniListExternalLink>>(emptyList()) }
    var selectedOpinion by remember(id) { mutableIntStateOf(0) }
    var opinionMessage by remember { mutableStateOf<String?>(null) }
    var savingOpinion by remember { mutableStateOf(false) }
    var hasOpinion by remember(id, mangaMode) { mutableStateOf(false) }

    fun submitAniListSave(entry: LibraryEntry) {
        if (savingToAniList) return
        pendingAniListSave = entry
        savingToAniList = true
        aniListSaveFeedback = "Verifying your AniList account…"
        aniListSaveFailure = null
        scope.launch {
            try {
                val confirmation = AniListSyncRepository(context).saveEntryToAniList(entry) { stage -> aniListSaveFeedback = stage }
                LibraryStore.save(context, confirmation.entry)
                LibraryStore.awaitPendingWrites()
                isSaved = true
                val account = confirmation.accountName.takeIf { it.isNotBlank() }
                aniListSaveFeedback = if (account != null) "Confirmed by AniList · @${account}" else "Confirmed by AniList · Entry #${confirmation.anilistEntryId}"
                aniListSaveFailure = null
            } catch (failure: Throwable) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                aniListSaveFeedback = null
                aniListSaveFailure = failure.message?.takeIf { it.isNotBlank() }
                    ?: "AniList could not confirm this save. Check your connection and retry."
            } finally {
                savingToAniList = false
            }
        }
    }

    LaunchedEffect(id, mangaMode, providerName) {
        val key = "opinion:${providerName.lowercase()}:${if (mangaMode) "manga" else "anime"}:$id"
        val saved = context.getSharedPreferences("ryko_local_opinions", android.content.Context.MODE_PRIVATE)
            .getInt(key, 0)
        selectedOpinion = saved.takeIf { it in 1..5 } ?: 0
        hasOpinion = saved in 1..5
        opinionMessage = null
    }

    LaunchedEffect(id, providerName, mangaMode) {
        val provider = CatalogueProvider.from(providerName)
        val api = CatalogueProviderRepository(provider)
        try {
            media = api.getMedia(id, mangaMode)
            chars = media?.characters?.edges.orEmpty()
            hasMore = chars.size >= 18
            if (media == null) error = "$providerName could not find this entry."
        } catch (t: Throwable) { if (t is kotlinx.coroutines.CancellationException) throw t; error = t.message ?: "Entry details could not be loaded." }
        finally { api.close(); loading = false }
    }
    if(loading && media==null) {
        Box(Modifier.fillMaxSize().background(RykoBrand.BackgroundBrush),contentAlignment=Alignment.Center){CircularProgressIndicator(color=EAccent)}
        return
    }
    val item=media
    if(item==null) {
        Column(Modifier.fillMaxSize().background(EBg).padding(24.dp),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally){
            Text("Entry unavailable",color=RykoBrand.TextPrimary,fontSize=22.sp,fontWeight=FontWeight.Bold)
            Text(error ?: "No entry data was returned.",color=EMuted,modifier=Modifier.padding(top=8.dp))
        }
        return
    }
    val libraryType = if (mangaMode) "Manga" else "Anime"
    val libraryRevision = LibraryStore.revision.intValue
    val currentLibraryEntry = remember(libraryRevision, id, mangaMode) {
        LibraryStore.entries(context, libraryType).firstOrNull {
            it.provider.equals("AniList", true) && it.providerId == item.id.toString()
        }
    }

    Column(Modifier.fillMaxSize().background(RykoBrand.BackgroundBrush).nestedScroll(entryNestedScroll)) {
        EntryHero(item, mangaMode, providerName, saved = isSaved, hasOpinion = hasOpinion, collapseOffsetPx = { heroCollapsePx }, onReadWatch = {
            val choices = officialPlatformLinks(item, mangaMode)
            if (choices.size > 1) {
                platformChoices = choices
                showPlatformDialog = true
            } else {
                val destination = choices.firstOrNull()?.url ?: googlePlatformSearch(item.title.display, mangaMode)
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(destination))) }
            }
        }, onSave = {
            if (AniListAuthStore.token(context).isNullOrBlank()) {
                showAniListConnectPrompt = true
            } else if (!providerName.equals("AniList", ignoreCase = true)) {
                showAniListOnlyPrompt = true
            } else {
                showLibraryStatus = true
            }
        }, onOpinion = {
            showOpinionDialog = true
        }) {
            val share=Intent(Intent.ACTION_SEND).apply {
                type="text/plain"
                putExtra(Intent.EXTRA_TEXT, (when (providerName) { "Jikan" -> "https://myanimelist.net/"; "Kitsu" -> "https://kitsu.io/"; else -> "https://anilist.co/" }) + (if (mangaMode) "manga" else "anime") + "/${item.id}")
            }
            context.startActivity(Intent.createChooser(share,"Share entry"))
        }
        if (isSaved && currentLibraryEntry != null) {
            EntryProgressCounter(
                progress = currentLibraryEntry.progress,
                total = currentLibraryEntry.total,
                manga = mangaMode,
                saving = savingToAniList,
                onChange = { delta ->
                    val latest = LibraryStore.entries(context, libraryType).firstOrNull {
                        it.provider.equals("AniList", true) && it.providerId == item.id.toString()
                    } ?: currentLibraryEntry
                    val nextProgress = (latest.progress + delta).coerceAtLeast(0)
                        .let { if (latest.total > 0) it.coerceAtMost(latest.total) else it }
                    if (nextProgress != latest.progress && !savingToAniList) {
                        val updated = latest.copy(progress = nextProgress, updatedAt = System.currentTimeMillis())
                        LibraryStore.update(context, updated)
                        if (!AniListAuthStore.token(context).isNullOrBlank()) {
                            AniListSyncScheduler.syncSoon(context)
                        }
                    }
                }
            )
        }
        TabRow(selectedTabIndex=tab,modifier=Modifier.padding(horizontal=10.dp).rykoGlass(18.dp, RykoBrand.Card, 0.34f),containerColor=Color.Transparent,contentColor=EAccent) {
            listOf("Overview","Characters","Details",if(mangaMode) "Chapters" else "Episodes").forEachIndexed { i,label ->
                Tab(selected=tab==i,onClick={tab=i},text={Text(label,fontSize = 12.sp,maxLines=1)})
            }
        }
        when(tab) {
            0 -> EntryOverview(item,mangaMode,providerName)
            1 -> LazyColumn(Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(start=14.dp, top=14.dp, end=14.dp, bottom=144.dp),verticalArrangement=Arrangement.spacedBy(11.dp)) {
                item {
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f)){Text("Characters",color=RykoBrand.TextPrimary,fontSize=20.sp,fontWeight=FontWeight.Bold);Text("Character information from $providerName",color=EMuted,fontSize = 12.sp)}
                        Text("${chars.size} loaded",color=EAccent,fontSize = 12.sp)
                    }
                }
                if(chars.isEmpty()) item { EEmpty("Character information is not available.") }
                chars.chunked(3).forEach { group ->
                    item {
                        Row(horizontalArrangement=Arrangement.spacedBy(9.dp)){
                            group.forEach { edge ->
                                Column(Modifier.weight(1f).rykoGlass(13.dp).clickable{selected=edge}.padding(7.dp)){
                                    AsyncImage(edge.node.image?.large ?: edge.node.image?.medium,edge.node.name.full,Modifier.fillMaxWidth().height(126.dp).clip(RoundedCornerShape(9.dp)),contentScale=ContentScale.Crop)
                                    Text(edge.node.name.full,color=RykoBrand.TextPrimary,fontSize = 12.sp,fontWeight=FontWeight.SemiBold,maxLines=2,minLines=2,overflow=TextOverflow.Ellipsis,modifier=Modifier.padding(top=6.dp))
                                    Text(edge.role.lowercase().replaceFirstChar{it.uppercase()},color=EAccent,fontSize = 12.sp)
                                }
                            }
                            repeat(3-group.size){Spacer(Modifier.weight(1f))}
                        }
                    }
                }
                if(hasMore && chars.isNotEmpty()) item {
                    Button(onClick={
                        if(!loadingMore) scope.launch {
                            loadingMore=true
                            val api=AniListRepository()
                            try {
                                val next=if (providerName == "AniList") api.getCharacters(id,page+1) else emptyList()
                                if(next.isEmpty()) hasMore=false else {
                                    val known=chars.map{it.node.id}.toSet()
                                    chars=chars+next.filter{it.node.id !in known}
                                    page++
                                    hasMore=next.size>=18
                                }
                            } catch (failure: Throwable) {
                                if (failure is kotlinx.coroutines.CancellationException) throw failure
                            } finally { api.close(); loadingMore=false }
                        }
                    },modifier=Modifier.fillMaxWidth(),enabled=!loadingMore,colors=ButtonDefaults.buttonColors(containerColor=ESurface,contentColor=EAccent)){
                        if(loadingMore) CircularProgressIndicator(Modifier.size(16.dp),strokeWidth=2.dp) else Text("Load more characters")
                    }
                }
            }
            2 -> EntryMetadata(item,mangaMode,providerName)
            3 -> EntryEpisodeChapterSection(item, mangaMode)
            else -> EntryOverview(item,mangaMode,providerName)
        }
    }
    selected?.let { CharacterDialog(it){selected=null} }

    if (showPlatformDialog) {
        Dialog(onDismissRequest = { showPlatformDialog = false }) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .rykoGlass(24.dp, RykoBrand.Surface, 0.48f)
                    .padding(17.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    if (mangaMode) "Read on" else "Watch on",
                    color = RykoBrand.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    if (mangaMode) "Choose an available reading platform." else "Choose an available streaming platform.",
                    color = EMuted,
                    fontSize = 12.sp
                )
                platformChoices.forEach { link ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .rykoGlass(13.dp, RykoBrand.SurfaceRaised, 0.28f)
                            .clickable {
                                showPlatformDialog = false
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.url)))
                                }
                            }
                            .padding(horizontal = 13.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(link.site.ifBlank { "Open platform" }, color = RykoBrand.TextPrimary, fontSize = 13.sp)
                        Icon(Icons.Default.OpenInNew, null, tint = EAccent, modifier = Modifier.size(17.dp))
                    }
                }
                TextButton(
                    onClick = { showPlatformDialog = false },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("Close", color = EMuted)
                }
            }
        }
    }

    if (showOpinionDialog) {
        Dialog(onDismissRequest = { if (!savingOpinion) showOpinionDialog = false }) {
            Column(
                Modifier.fillMaxWidth()
                    .rykoGlass(26.dp, RykoBrand.Surface, 0.56f)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                Text("YOUR OPINION", color = EAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                Text("How good was it?", color = RykoBrand.TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                Text(item.title.display, color = EMuted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                listOf("Bad", "Normal", "Good", "Very Good", "Peak").forEachIndexed { index, label ->
                    val value = index + 1
                    val active = selectedOpinion == value
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
                            .background(if (active) RykoBrand.Primary.copy(alpha = 0.4f) else Color(0x38FFFFFF))
                            .clickable { selectedOpinion = value }
                            .padding(horizontal = 13.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(listOf("😞", "😐", "🙂", "🤩", "🔥")[index], fontSize = 20.sp)
                        Text(label, color = RykoBrand.TextPrimary, fontSize = 13.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, modifier = Modifier.weight(1f).padding(start = 12.dp))
                        if (active) Icon(Icons.Default.CheckCircle, null, tint = EAccent, modifier = Modifier.size(19.dp))
                    }
                }
                opinionMessage?.let { Text(it, color = Color(0xFFFFA6AE), fontSize = 12.sp) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    OutlinedButton(onClick = { showOpinionDialog = false }, enabled = !savingOpinion, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    Button(
                        enabled = selectedOpinion in 1..5 && !savingOpinion,
                        onClick = {
                            scope.launch {
                                savingOpinion = true
                                opinionMessage = null
                                try {
                                    val key = "opinion:${providerName.lowercase()}:${if (mangaMode) "manga" else "anime"}:${item.id}"
                                    context.getSharedPreferences("ryko_local_opinions", android.content.Context.MODE_PRIVATE)
                                        .edit().putInt(key, selectedOpinion).apply()
                                    hasOpinion = true
                                    opinionMessage = "Saved on this device only."
                                    showOpinionDialog = false
                                } catch (t: Throwable) {
                                    if (t is kotlinx.coroutines.CancellationException) throw t
                                    opinionMessage = t.message ?: "Your opinion could not be saved. Please try again."
                                } finally { savingOpinion = false }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = EAccent, contentColor = RykoBrand.OnPrimary)
                    ) {
                        if (savingOpinion) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = RykoBrand.Surface)
                        else Text(if (hasOpinion) "Update rating" else "Save rating", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    if (showAniListConnectPrompt) {
        Dialog(onDismissRequest = { showAniListConnectPrompt = false }) {
            Column(
                Modifier.fillMaxWidth()
                    .rykoGlass(24.dp, RykoBrand.Surface, 0.48f)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("CONNECT ANILIST", color = EAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                Text("Connect your AniList account to save this title", color = RykoBrand.TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text(
                    "RykoCollection does not create a guest or local-only list. Connect AniList to save entries to your AniList account. A local cache is used only to display your synced AniList list and queue changes until sync completes.",
                    color = EMuted, fontSize = 12.sp, lineHeight = 18.sp
                )
                Button(
                    onClick = {
                        showAniListConnectPrompt = false
                        onSignIn()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = EAccent, contentColor = RykoBrand.OnPrimary)
                ) {
                    Text("Go to AniList connection", fontWeight = FontWeight.Bold)
                }
                TextButton(
                    onClick = { showAniListConnectPrompt = false },
                    modifier = Modifier.align(Alignment.End)
                ) { Text("Not now", color = EMuted) }
            }
        }
    }

    if (showAniListOnlyPrompt) {
        Dialog(onDismissRequest = { showAniListOnlyPrompt = false }) {
            Column(
                Modifier.fillMaxWidth()
                    .rykoGlass(24.dp, RykoBrand.Surface, 0.48f)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("ANILIST CATALOGUE REQUIRED", color = EAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
                Text("Open this title from AniList to add it to your list", color = RykoBrand.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    "This page is supplied by $providerName. Its ID may not match AniList, so saving it could add the wrong title. Switch the catalogue to AniList, then save it to your connected account.",
                    color = EMuted, fontSize = 12.sp, lineHeight = 18.sp
                )
                TextButton(onClick = { showAniListOnlyPrompt = false }, modifier = Modifier.align(Alignment.End)) {
                    Text("Got it", color = EAccent)
                }
            }
        }
    }

    if (showLibraryStatus) {
        val type = if (mangaMode) "Manga" else "Anime"
        val current = LibraryStore.entries(context, type).firstOrNull { it.provider.equals("AniList", true) && it.providerId == item.id.toString() }
        val statuses = if (mangaMode) listOf("Plan to Read", "Reading", "Completed", "On Hold", "Dropped", "Repeating")
            else listOf("Plan to Watch", "Watching", "Completed", "On Hold", "Dropped", "Repeating")
        LibraryStatusDialog(
            title = item.title.display,
            subtitle = if (mangaMode) "Choose your reading status" else "Choose your watching status",
            statuses = statuses,
            selectedStatus = current?.status,
            onSelect = { status ->
                if (AniListAuthStore.token(context).isNullOrBlank()) {
                    showLibraryStatus = false
                    showAniListConnectPrompt = true
                } else if (!providerName.equals("AniList", ignoreCase = true)) {
                    showLibraryStatus = false
                    showAniListOnlyPrompt = true
                } else {
                val savedEntry = LibraryEntry(
                    id = item.id, type = type, title = item.title.display,
                    provider = "AniList", providerId = item.id.toString(),
                    cover = item.coverImage?.imageUrl.orEmpty(), format = item.format.orEmpty(),
                    status = status, progress = current?.progress ?: 0,
                    total = (if (mangaMode) item.chapters else item.episodes) ?: current?.total ?: 0,
                    savedAt = current?.savedAt ?: System.currentTimeMillis(),
                    genres = item.genres.distinct(), score = current?.score, notes = current?.notes,
                    repeatCount = current?.repeatCount ?: 0,
                    anilistEntryId = current?.anilistEntryId,
                    scoreFormat = current?.scoreFormat ?: "POINT_100",
                    remoteUpdatedAt = current?.remoteUpdatedAt ?: 0L,
                    localRevision = current?.localRevision ?: 0L,
                    lastSyncedAt = current?.lastSyncedAt ?: 0L,
                    updatedAt = System.currentTimeMillis()
                )
                submitAniListSave(savedEntry)
                }
            },
            selectedScore = current?.score,
            onScoreSave = if (current != null) ({ score ->
                submitAniListSave(current.copy(score = score, updatedAt = System.currentTimeMillis()))
            }) else null,
            onRemove = if (current != null) ({
                LibraryStore.remove(context, type, item.id, "AniList")
                AniListSyncScheduler.syncSoon(context)
                isSaved = false
                showLibraryStatus = false
            }) else null,
            saving = savingToAniList,
            statusMessage = aniListSaveFeedback,
            errorMessage = aniListSaveFailure,
            onRetry = { pendingAniListSave?.let { submitAniListSave(it) } },
            onDismiss = { if (!savingToAniList) showLibraryStatus = false }
        )
    }
}

@Composable
private fun EntryProgressCounter(
    progress: Int,
    total: Int,
    manga: Boolean,
    saving: Boolean,
    onChange: (Int) -> Unit
) {
    val fraction = if (total > 0) (progress.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            if (manga) "CHAPTERS" else "EPISODES",
            color = EMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = { onChange(-1) }, enabled = !saving && progress > 0, modifier = Modifier.size(30.dp)) {
            Icon(Icons.Default.Remove, contentDescription = "Decrease progress", tint = if (!saving && progress > 0) EAccent else EMuted, modifier = Modifier.size(17.dp))
        }
        Text(
            if (total > 0) "$progress / $total" else "$progress / —",
            color = RykoBrand.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1
        )
        IconButton(onClick = { onChange(1) }, enabled = !saving && (total <= 0 || progress < total), modifier = Modifier.size(30.dp)) {
            Icon(Icons.Default.Add, contentDescription = "Increase progress", tint = if (!saving && (total <= 0 || progress < total)) EAccent else EMuted, modifier = Modifier.size(17.dp))
        }
        if (saving) CircularProgressIndicator(Modifier.size(13.dp), color = EAccent, strokeWidth = 1.5.dp)
    }
    if (total > 0) {
        Box(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 8.dp)
            .height(2.dp).clip(RoundedCornerShape(50)).background(RykoBrand.Border)) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(EAccent))
        }
    }
}

@Composable
private fun EntryHero(m:AniListDetail,manga:Boolean,providerName:String,saved:Boolean,hasOpinion:Boolean,collapseOffsetPx:()->Float,onReadWatch:()->Unit,onSave:()->Unit,onOpinion:()->Unit,onShare:()->Unit) {
    Box(
        Modifier.fillMaxWidth().clipToBounds()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val expandedHeight = 276.dp.roundToPx()
                val collapsed = collapseOffsetPx().roundToInt().coerceIn(0, expandedHeight)
                val visibleHeight = expandedHeight - collapsed
                layout(placeable.width, visibleHeight) { placeable.place(0, 0) }
            }
            .height(276.dp).clipToBounds().background(ESurface)
    ){
        AsyncImage(m.bannerImage ?: m.coverImage?.imageUrl,m.title.display,Modifier.fillMaxSize().graphicsLayer { val progress = (collapseOffsetPx() / (276.dp.toPx())).coerceIn(0f, 1f); alpha = 1f - progress * 0.72f; scaleX = 1f - progress * 0.06f; scaleY = 1f - progress * 0.06f },contentScale=ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x44000000),RykoBrand.Background))))
        val context=LocalContext.current
    Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().graphicsLayer { val progress = (collapseOffsetPx() / (276.dp.toPx())).coerceIn(0f, 1f); alpha = 1f - progress; translationY = -progress * 42.dp.toPx(); scaleX = 1f - progress * 0.07f; scaleY = 1f - progress * 0.07f }.padding(12.dp).rykoGlass(18.dp, RykoBrand.Surface, 0.28f).padding(7.dp),verticalAlignment=Alignment.Bottom){
            AsyncImage(m.coverImage?.imageUrl,m.title.display,Modifier.width(105.dp).height(148.dp).clip(RoundedCornerShape(12.dp)),contentScale=ContentScale.Crop)
            Column(Modifier.weight(1f).padding(start=12.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                Text("${m.format ?: if(manga) "MANGA" else "ANIME"} · ${m.seasonYear ?: m.startDate?.year ?: "YEAR N/A"}",color=EAccent,fontSize = 12.sp,fontWeight=FontWeight.Bold)
                Text(m.title.display,color=RykoBrand.TextPrimary,fontSize=25.sp,fontWeight=FontWeight.ExtraBold,maxLines=3,overflow=TextOverflow.Ellipsis,lineHeight=29.sp)
                m.title.native?.takeIf{it.isNotBlank() && it!=m.title.display}?.let{Text(it,color=EMuted,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)}
                Text(listOfNotNull(m.averageScore?.let{"★ ${it/10.0}/10"},m.status?.replace('_',' '),m.popularity?.let{"Popularity $it"}).joinToString(" · "),color=RykoBrand.TextPrimary,fontSize = 12.sp,fontWeight=FontWeight.Medium,maxLines=2)
                Text(m.genres.take(3).joinToString(" • "),color=EMuted,fontSize = 12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                Row(verticalAlignment=Alignment.CenterVertically){
                    IconButton(onClick=onSave,modifier=Modifier.size(34.dp)){Icon(if(saved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, if(saved) "In Library" else "Add to Library",tint=if(saved) EAccent else RykoBrand.TextPrimary)}
                    if (providerName == "AniList") { IconButton(onClick=onOpinion,modifier=Modifier.size(34.dp)){Icon(if(hasOpinion) Icons.Default.Favorite else Icons.Default.FavoriteBorder,if(hasOpinion) "Opinion saved" else "Share your opinion",tint=if(hasOpinion) RykoBrand.Primary else RykoBrand.Primary)} }
                    IconButton(onClick=onShare,modifier=Modifier.size(34.dp)){Icon(Icons.Default.Share,"Share",tint=RykoBrand.TextPrimary)}
                    TextButton(onClick={
                        val base = when (providerName) {
                            "Jikan" -> "https://myanimelist.net/"
                            "Kitsu" -> "https://kitsu.io/"
                            else -> "https://anilist.co/"
                        }
                        context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(base + (if(manga) "manga" else "anime") + "/" + m.id)))
                    }){Text("$providerName ↗",color=RykoBrand.TextPrimary,fontSize = 12.sp)}
                    TextButton(onClick=onReadWatch, contentPadding=PaddingValues(horizontal=3.dp, vertical=0.dp)) {
                        Text(if (manga) "READ ↗" else "WATCH ↗", color=EAccent, fontSize = 12.sp, fontWeight=FontWeight.Bold)
                    }
                }
            }
        }
    }
    m.nextAiringEpisode?.takeIf{!manga && it.episode>0}?.let{
        Text(
            "NEXT EPISODE · EPISODE ${it.episode} · ${countdown(it.timeUntilAiring)}",
            color = EAccent,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .graphicsLayer {
                    val progress = (collapseOffsetPx() / 276.dp.toPx()).coerceIn(0f, 1f)
                    alpha = 1f - progress
                }
                .background(ESurface)
                .padding(horizontal = 12.dp, vertical = 9.dp)
        )
    }
}

@Composable
private fun ColumnScope.EntryOverview(m:AniListDetail,manga:Boolean,providerName:String) {
    val context=LocalContext.current
    LazyColumn(Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(start=16.dp, top=16.dp, end=16.dp, bottom=144.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
        item {
            Text("STORY",color=EAccent,fontSize=12.sp,fontWeight=FontWeight.Bold,letterSpacing=1.5.sp)
            Text(clean(m.description).ifBlank{"No synopsis has been provided by $providerName."},color=RykoBrand.TextPrimary,fontSize=15.5.sp,lineHeight=23.sp,modifier=Modifier.fillMaxWidth().rykoGlass(16.dp, RykoBrand.Surface, 0.20f).padding(14.dp).padding(top=7.dp))
        }
        if (providerName.equals("AniList", ignoreCase = true)) {
            item {
                GenreDistributionChart(genres = m.genres, tags = m.tags)
            }
        }
        item {
            Text("OFFICIAL TRAILER",color=EAccent,fontSize=12.sp,fontWeight=FontWeight.Bold,letterSpacing=1.5.sp)
            val t=m.trailer
            if(!t?.id.isNullOrBlank() && t?.site.equals("youtube",true)){
                Box(Modifier.fillMaxWidth().padding(top=8.dp).height(194.dp).rykoGlass(16.dp, RykoBrand.Surface, 0.24f).clickable{
                    val intent = Intent(context, TubePlayerActivity::class.java).apply {
                        putExtra(TubePlayerActivity.EXTRA_VIDEO_ID, t!!.id)
                        putExtra(TubePlayerActivity.EXTRA_TITLE, m.title.display + " — Official Trailer")
                        putExtra(TubePlayerActivity.EXTRA_CREATOR, "Official trailer")
                        putExtra(TubePlayerActivity.EXTRA_THUMB, t.thumbnail ?: m.coverImage?.imageUrl.orEmpty())
                    }
                    context.startActivity(intent)
                }){
                    AsyncImage(t?.thumbnail ?: m.coverImage?.imageUrl,"Official trailer",Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                    Icon(Icons.Default.PlayCircle,null,tint=RykoBrand.TextPrimary,modifier=Modifier.align(Alignment.Center).size(56.dp))
                }
                Text("Trailer supplied by AniList · YouTube",color=EMuted,fontSize = 12.sp)
            } else EEmpty(if (providerName == "AniList") "No official trailer is listed on AniList." else "Trailer information is not supplied by $providerName.")
        }
        item {
            Text("ENTRY SNAPSHOT",color=EAccent,fontSize = 12.sp,fontWeight=FontWeight.Bold)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp),modifier=Modifier.padding(top=7.dp)){
                EMetric(if(manga)"CHAPTERS" else "EPISODES",(if(manga)m.chapters else m.episodes)?.toString() ?: "—",Modifier.weight(1f))
                EMetric(if(manga)"VOLUMES" else "DURATION",(if(manga)m.volumes else m.duration)?.let{if(manga)"$it" else "$it min"} ?: "—",Modifier.weight(1f))
                EMetric("FAVOURITES",m.favourites?.toString() ?: "—",Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ColumnScope.EntryMetadata(m:AniListDetail,manga:Boolean,providerName:String) {
    LazyColumn(Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(start=16.dp, top=16.dp, end=16.dp, bottom=144.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        item{Text("METADATA",color=EAccent,fontSize = 12.sp,fontWeight=FontWeight.Bold,letterSpacing=1.4.sp)}
        item{EInfo("Type",m.format)}
        item{EInfo("Status",m.status?.replace('_',' '))}
        item{EInfo("Release",listOfNotNull(m.startDate?.display()?.takeIf{it!="—"},m.endDate?.display()?.takeIf{it!="—"}).joinToString(" → ").ifBlank{m.seasonYear?.toString()})}
        item{EInfo("Season",listOfNotNull(m.season,m.seasonYear?.toString()).joinToString(" "))}
        if(manga){item{EInfo("Chapters",m.chapters?.toString())};item{EInfo("Volumes",m.volumes?.toString())}}
        else{item{EInfo("Episodes",m.episodes?.toString())};item{EInfo("Duration",m.duration?.let{"$it minutes"})}}
        item{EInfo("Country",m.countryOfOrigin)}
        item{EInfo("Source material",m.source?.replace('_',' '))}
        item{EInfo("Studio",m.studios?.nodes?.joinToString{it.name})}
        item{EInfo("Average score",m.averageScore?.let{"${it/10.0}/10"})}
        item{EInfo("Popularity",m.popularity?.toString())}
        item{EInfo("Favourites",m.favourites?.toString())}
        if(m.genres.isNotEmpty()) item{EInfo("Genres",m.genres.joinToString())}
        val staff=m.staff?.edges.orEmpty()
        if(staff.isNotEmpty()) item {
            Column(Modifier.fillMaxWidth().rykoGlass(12.dp).padding(12.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
                Text("STAFF & CREATORS",color=EAccent,fontSize = 12.sp,fontWeight=FontWeight.Bold)
                staff.take(15).forEach{Text("${it.node.name.full} · ${it.role}",color=RykoBrand.TextPrimary,fontSize=12.sp)}
            }
        }
        val titles=(listOfNotNull(m.title.english,m.title.romaji,m.title.native)+m.synonyms).filter{it.isNotBlank()}.distinct()
        if(titles.isNotEmpty()) item {
            Column(Modifier.fillMaxWidth().rykoGlass(12.dp).padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Text("ALTERNATIVE TITLES",color=EAccent,fontSize = 12.sp,fontWeight=FontWeight.Bold)
                titles.forEach{Text(it,color=RykoBrand.TextPrimary,fontSize=12.sp)}
            }
        }
        val links=m.externalLinks.distinctBy{it.url}.filter{it.url.startsWith("https://")}
        if(links.isNotEmpty()) item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ESurface).padding(12.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
                Text("EXTERNAL SOURCES",color=EAccent,fontSize = 12.sp,fontWeight=FontWeight.Bold)
                val context=LocalContext.current
                links.forEach{link->Row(Modifier.fillMaxWidth().clickable {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(link.url))) }
                }.padding(vertical=4.dp)){Text(link.site,color=RykoBrand.TextPrimary,fontSize=12.sp)}}
            }
        }
        item{Text("Metadata provided by $providerName. Missing fields are not estimated.",color=EMuted,fontSize = 12.sp)}
    }
}


@Composable
private fun EntryEpisodeChapterSection(media: AniListDetail, mangaMode: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val api = remember(context.applicationContext) { EpisodeChapterRepository(context) }
    val normalizedTitle = remember(media.id) {
        (media.title.english ?: media.title.romaji ?: media.title.native ?: media.title.display)
            .trim().lowercase()
            .replace("&", " and ")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim().replace(" ", "_").take(80)
    }
    val firstCacheKey = if (mangaMode) "mangaChapters:$normalizedTitle:0" else "animeEpisodes:${media.id}"
    var rows by remember(media.id, mangaMode) {
        mutableStateOf(api.cachedPage(firstCacheKey)?.items.orEmpty())
    }
    var total by remember(media.id, mangaMode) {
        mutableIntStateOf(if (mangaMode) media.chapters ?: 0 else media.episodes ?: 0)
    }
    var source by remember(media.id, mangaMode) {
        mutableStateOf(api.cachedPage(firstCacheKey)?.source ?: if (mangaMode) "Searching sources…" else "ani.zip")
    }
    var page by remember(media.id, mangaMode) { mutableIntStateOf(0) }
    var loading by remember(media.id, mangaMode) { mutableStateOf(false) }
    var hasMore by remember(media.id, mangaMode) {
        mutableStateOf(mangaMode && (api.cachedPage(firstCacheKey)?.hasMore == true))
    }
    var message by remember(media.id, mangaMode) { mutableStateOf<String?>(null) }

    fun load(next: Boolean, forceRefresh: Boolean = false) {
        if (loading) return
        loading = true
        scope.launch {
            val requestedPage = if (next) page + 1 else 0
            try {
                val result = if (mangaMode) {
                    api.mangaChapters(media, requestedPage, forceRefresh)
                } else {
                    api.animeEpisodes(media.id, forceRefresh)
                }
                rows = if (next) (rows + result.items).distinctBy { it.number to it.title } else result.items
                source = result.source
                if (result.total > 0 && (total <= 0 || !mangaMode)) total = result.total
                page = requestedPage
                hasMore = mangaMode && result.hasMore
                message = if (rows.isEmpty()) {
                    if (mangaMode && result.source.contains("metadata", true)) {
                        "The matching title was found, but this fallback only provides a chapter count—not individual chapter records."
                    } else if (mangaMode) {
                        "No individual chapter records were returned. Try refreshing when the source is available."
                    } else {
                        "No episode metadata is available for this title yet."
                    }
                } else null
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                message = if (rows.isNotEmpty()) {
                    "Showing saved metadata. The latest refresh failed; try again when your connection is stable."
                } else {
                    "Couldn't connect to the chapter sources. Check your connection and retry."
                }
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(media.id, mangaMode) { load(false) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 14.dp, top = 14.dp, end = 14.dp, bottom = 144.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        item {
            Column(
                Modifier.fillMaxWidth().rykoGlass(14.dp).padding(13.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Text(if (mangaMode) "CHAPTER LIST" else "EPISODE LIST", color = EAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (mangaMode) "$total chapters" else "$total episodes",
                    color = RykoBrand.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    if (mangaMode) "Chapter records: ${rows.size} · Source: $source"
                    else "Episode titles: ${rows.size} · Source: $source",
                    color = EMuted,
                    fontSize = 12.sp
                )
                if (message != null) {
                    Text(message!!, color = EMuted, fontSize = 12.sp, lineHeight = 14.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (mangaMode) "Search checks alternate titles and uses a secondary chapter source when the first source has no records. Counts are kept separate from chapter listings."
                        else "Episode metadata is loaded with a cached connection.",
                        color = EMuted,
                        fontSize = 12.sp,
                        lineHeight = 14.sp,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { load(false, true) }, enabled = !loading) {
                        Text("Refresh", color = EAccent, fontSize = 12.sp)
                    }
                }
            }
        }
        if (loading && rows.isEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().padding(25.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = EAccent)
                }
            }
        }
        if (rows.isEmpty() && !loading) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    EEmpty(message ?: if (mangaMode) "No chapter records are available." else "No episode titles are available.")
                    Button(
                        onClick = { load(false, true) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = ESurface, contentColor = EAccent)
                    ) { Text("Retry") }
                }
            }
        }
        items(rows, key = { row -> "chapter-${row.number}-${row.language}-${row.date}-${row.title}" }, contentType = { "chapter-row" }) { row ->
            Row(
                Modifier.fillMaxWidth().rykoGlass(12.dp).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "${if (mangaMode) "CH." else "EP."} ${row.number}",
                    color = EAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.width(64.dp)
                )
                Column(Modifier.weight(1f)) {
                    Text(row.title, color = RykoBrand.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        listOf(row.language.uppercase(), row.date.take(10)).filter { it.isNotBlank() }.joinToString(" · "),
                        color = EMuted,
                        fontSize = 12.sp
                    )
                }
            }
        }
        if (mangaMode && hasMore && rows.isNotEmpty()) {
            item {
                Button(
                    onClick = { load(true) },
                    enabled = !loading,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = ESurface, contentColor = EAccent)
                ) {
                    if (loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Text("Load more chapters")
                }
            }
        }
        item { Text("Metadata only. Episode and chapter files are not hosted here.", color = EMuted, fontSize = 12.sp) }
    }
}
@Composable
private fun CharacterDialog(edge:AniListCharacterEdge,onClose:()->Unit){
    val c=edge.node
    Dialog(onDismissRequest=onClose){
        Column(Modifier.fillMaxWidth().heightIn(max=580.dp).rykoGlass(22.dp, RykoBrand.Surface, 0.42f)){
            Box(Modifier.fillMaxWidth().height(205.dp)){
                AsyncImage(c.image?.large ?: c.image?.medium,c.name.full,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent,RykoBrand.Background))))
                Text("×",color=Color.White,fontSize=27.sp,modifier=Modifier.align(Alignment.TopEnd).clickable(onClick=onClose).padding(12.dp))
                Text(c.name.full,color=Color.White,fontSize=21.sp,fontWeight=FontWeight.Bold,modifier=Modifier.align(Alignment.BottomStart).padding(14.dp))
            }
            LazyColumn(contentPadding=PaddingValues(start=14.dp, top=14.dp, end=14.dp, bottom=144.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
                item{Text("ROLE IN THIS ENTRY · ${edge.role}",color=EAccent,fontSize = 12.sp,fontWeight=FontWeight.Bold)}
                item{EInfo("Age",c.age)}
                item{EInfo("Gender",c.gender)}
                item{EInfo("Birthday",c.dateOfBirth?.display())}
                item{EInfo("Favourites",c.favourites?.toString())}
                val bio=clean(c.description)
                if(bio.isNotBlank()) item{Text("BIOGRAPHY",color=EAccent,fontSize = 12.sp,fontWeight=FontWeight.Bold);Text(bio,color=RykoBrand.TextPrimary,fontSize=12.sp,lineHeight=18.sp)}
                item{Text("Character information supplied by AniList.",color=EMuted,fontSize = 12.sp)}
            }
        }
    }
}

@Composable private fun EMetric(label:String,value:String,modifier:Modifier=Modifier){
    Column(modifier.rykoGlass(12.dp).padding(9.dp)){
        Text(label,color=EMuted,fontSize=8.sp,maxLines=1);Text(value,color=RykoBrand.TextPrimary,fontSize=13.sp,fontWeight=FontWeight.Bold,maxLines=1)
    }
}
@Composable private fun EInfo(label:String,value:String?){
    Row(Modifier.fillMaxWidth().rykoGlass(10.dp).padding(11.dp),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.Top){
        Text(label,color=EMuted,fontSize = 12.sp,modifier=Modifier.weight(.9f))
        Text(value?.takeIf{it.isNotBlank()} ?: "—",color=RykoBrand.TextPrimary,fontSize = 12.sp,modifier=Modifier.weight(1.1f),textAlign=androidx.compose.ui.text.style.TextAlign.End)
    }
}
@Composable private fun EEmpty(text:String){Text(text,color=EMuted,fontSize=12.sp,modifier=Modifier.fillMaxWidth().rykoGlass(12.dp).padding(14.dp))}
private fun clean(v:String?)=v.orEmpty().replace(Regex("<[^>]*>")," ").replace("&mdash;","—").replace("&amp;","&").replace(Regex("\\s+")," ").trim()

private fun officialPlatformLinks(media: AniListDetail, manga: Boolean): List<AniListExternalLink> {
    val mangaPlatformHints = listOf(
        "webtoon", "tapas", "tappytoon", "lezhin", "manta", "pocket comics",
        "mangaplus", "manga plus", "viz", "k manga", "kodansha", "comikey",
        "azuki", "bookwalker", "yen press", "seven seas", "j-novel", "crunchyroll"
    )
    return media.externalLinks
        .asSequence()
        .filter { it.url.startsWith("https://", ignoreCase = true) }
        .filter { link ->
            if (!manga) {
                link.type.equals("STREAMING", ignoreCase = true)
            } else {
                link.type.equals("INFO", ignoreCase = true) &&
                    mangaPlatformHints.any { hint ->
                        link.site.contains(hint, ignoreCase = true) ||
                            link.url.contains(hint.replace(" ", ""), ignoreCase = true)
                    }
            }
        }
        .distinctBy { it.url }
        .toList()
}

private fun googlePlatformSearch(title: String, manga: Boolean): String {
    val query = if (manga) "$title official manga read" else "$title official anime watch"
    return "https://www.google.com/search?q=" + Uri.encode(query)
}

private fun countdown(s:Long):String{if(s<=0)return "Soon";val d=s/86400;val h=s%86400/3600;val m=s%3600/60;return if(d>0)"${d}d ${h}h" else if(h>0)"${h}h ${m}m" else "${m}m"}