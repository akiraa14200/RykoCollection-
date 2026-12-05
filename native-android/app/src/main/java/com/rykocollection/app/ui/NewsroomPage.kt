package com.rykocollection.app.ui

import com.rykocollection.app.ui.theme.RykoBrand

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlinx.coroutines.delay
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.rykocollection.app.data.AppDataCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

private const val NEWS_API = "https://ryko-84zbxiwqx-z-hub.vercel.app"
private val NewsAccent get() = RykoBrand.Primary
private val NewsMuted get() = RykoBrand.TextTertiary
private val NewsSurface get() = RykoBrand.Surface

private data class NewsStory(val title:String,val link:String,val description:String,val date:String,val source:String,val category:String,val image:String?=null) {
    val time:Long get() = runCatching { Instant.parse(date).toEpochMilli() }.getOrElse { runCatching { java.time.OffsetDateTime.parse(date).toInstant().toEpochMilli() }.getOrElse { runCatching { java.time.ZonedDateTime.parse(date, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrDefault(0L) } }
}
private object NewsCache { var stories:List<NewsStory> = emptyList(); var failed:List<String> = emptyList(); var loadedAt:Long = 0L }
private fun JsonObject.field(key:String)=this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
private fun httpText(url:String):String {
    val c=URL(url).openConnection() as HttpURLConnection
    c.connectTimeout=12000; c.readTimeout=12000; c.setRequestProperty("Accept","application/json")
    return try { val code=c.responseCode; val body=(if(code in 200..299)c.inputStream else c.errorStream)?.bufferedReader()?.use{it.readText()}.orEmpty(); check(code in 200..299){"News service HTTP "+code}; body } finally { c.disconnect() }
}
private suspend fun fetchStories():Pair<List<NewsStory>,List<String>> = withContext(Dispatchers.IO) {
    val payload = AppDataCache.getOrFetch(AppDataCache.key("newsroom-feed", "latest"), 5 * 60 * 1000L, 7L * 24 * 60 * 60 * 1000) { httpText(NEWS_API+"/api/news-feed") }
    val root=Json.parseToJsonElement(payload).jsonObject
    val now=System.currentTimeMillis()
    val list=root["items"]?.jsonArray.orEmpty().mapNotNull { e -> runCatching {
        val o=e.jsonObject
        val title=o.field("title").replace(Regex("<[^>]*>")," ").replace(Regex("\\s+")," ").trim()
        val link=o.field("link")
        val story=NewsStory(title,link,o.field("description").replace(Regex("<[^>]*>")," ").replace(Regex("\\s+")," ").trim().take(360),o.field("pubDate"),o.field("source"),o.field("category"),o.field("thumbnail").takeIf{it.startsWith("http")})
        story.takeIf{it.title.isNotBlank() && it.link.startsWith("http") && it.time >= now-45L*86400000 && it.time <= now+86400000}
    }.getOrNull() }.distinctBy{it.link}.sortedByDescending{it.time}.take(100)
    list to root["failedSources"]?.jsonArray.orEmpty().mapNotNull{runCatching{it.jsonPrimitive.content}.getOrNull()}
}
private suspend fun resolveNewsImages(initial:List<NewsStory>,update:(String,String)->Unit)=withContext(Dispatchers.IO) {
    val queue=initial.filter{it.image==null}.take(48); val next=AtomicInteger(0)
    kotlinx.coroutines.coroutineScope {
        List(4) { launch(Dispatchers.IO) {
            while(true) {
                val index=next.getAndIncrement(); if(index>=queue.size) break
                val story=queue[index]
                runCatching {
                    val url=NEWS_API+"/api/news-image?url="+URLEncoder.encode(story.link,Charsets.UTF_8.name())
                    Json.parseToJsonElement(httpText(url)).jsonObject.field("image").takeIf{it.startsWith("http")}
                }.getOrNull()?.let{ image -> withContext(Dispatchers.Main) { update(story.link,image) } }
            }
        } }.forEach{it.join()}
    }
}

@Composable
fun NativeNewsroomPage() {
    val context= LocalContext.current
    val scope=rememberCoroutineScope()
    var stories by remember { mutableStateOf(NewsCache.stories) }
    var failed by remember { mutableStateOf(NewsCache.failed) }
    var loading by remember { mutableStateOf(stories.isEmpty()) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var category by remember { mutableStateOf("All") }
    var search by remember { mutableStateOf("") }
    suspend fun refresh(force:Boolean) {
        if(!force && NewsCache.stories.isNotEmpty() && System.currentTimeMillis()-NewsCache.loadedAt<300000L) { stories=NewsCache.stories; failed=NewsCache.failed; loading=false; return }
        if(force) refreshing=true else loading=true
        error=null
        try {
            val result=fetchStories(); stories=result.first; failed=result.second
            NewsCache.stories=stories; NewsCache.failed=failed; NewsCache.loadedAt=System.currentTimeMillis()
            loading=false; refreshing=false
            resolveNewsImages(result.first) { link,image ->
                stories=stories.map{if(it.link==link)it.copy(image=image)else it}
                NewsCache.stories=NewsCache.stories.map{if(it.link==link)it.copy(image=image)else it}
            }
        } catch(t:Throwable) { error=t.message ?: "News feeds could not be reached."; loading=false; refreshing=false }
    }
    LaunchedEffect(Unit){refresh(false)}
    val categories=listOf("All","Anime","Manga","Releases","Industry","Events")
    val filtered=stories.filter { s ->
        val text=(s.title+" "+s.description+" "+s.source).lowercase()
        val match=when(category) {
            "All"->true
            "Manga"->Regex("manga|manhwa|manhua|webtoon|comic").containsMatchIn(text)
            "Releases"->Regex("release|premiere|airing|debut|season|episode|stream").containsMatchIn(text)
            "Events"->Regex("event|convention|expo|festival|comic.?con").containsMatchIn(text)
            "Industry"->s.category.equals("Industry",true)||Regex("studio|production|box office|award|director|business").containsMatchIn(text)
            else->s.category.equals("Anime",true)||Regex("anime").containsMatchIn(text)
        }
        match && (search.isBlank() || text.contains(search.trim(),true))
    }
    Column(Modifier.fillMaxSize().background(RykoBrand.BackgroundBrush)) {
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(start=16.dp, top=16.dp, end=16.dp, bottom=144.dp),verticalArrangement=Arrangement.spacedBy(13.dp)) {
            item {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Icon(Icons.Default.Newspaper,null,tint=NewsAccent,modifier=Modifier.size(30.dp))
                    Column(Modifier.weight(1f).padding(start=10.dp)) {
                        Text("THE ANIME WORLD, IN ONE PLACE",color=NewsAccent,fontSize = 12.sp,fontWeight=FontWeight.Bold,letterSpacing=1.4.sp)
                        Text("Ryko Newsroom",color=RykoBrand.TextPrimary,fontSize=25.sp,fontWeight=FontWeight.ExtraBold)
                    }
                    IconButton(onClick={scope.launch{refresh(true)}}){Icon(Icons.Default.Refresh,"Refresh",tint=if(refreshing)NewsAccent else Color.White)}
                }
                Text("Anime and manga headlines, releases, studio announcements and events.",color=NewsMuted,fontSize=12.sp,modifier=Modifier.padding(top=6.dp))
            }
            item {
                OutlinedTextField(value=search,onValueChange={search=it},modifier=Modifier.fillMaxWidth().rykoGlass(16.dp, RykoBrand.Surface, 0.22f),singleLine=true,placeholder={Text("Search news, releases, events…",color=NewsMuted)},leadingIcon={Icon(Icons.Default.Search,null,tint=NewsAccent)},colors=OutlinedTextFieldDefaults.colors(focusedTextColor=RykoBrand.TextPrimary,unfocusedTextColor=RykoBrand.TextPrimary,focusedBorderColor=NewsAccent,unfocusedBorderColor=RykoBrand.SurfaceRaised,cursorColor=NewsAccent),shape=RoundedCornerShape(15.dp))
            }
            item { Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).rykoGlass(14.dp, Color(0xB31B1B1F), 0.18f).padding(7.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){categories.forEach{c->FilterChip(selected=category==c,onClick={category=c},label={Text(c,fontSize = 12.sp)})}} }
            if (search.isBlank() && filtered.isNotEmpty()) {
                item {
                    val featuredStories = filtered.take(6)
                    val carouselState = rememberLazyListState()
                    LaunchedEffect(featuredStories) {
                        if (featuredStories.size > 1) {
                            while (true) {
                                delay(5000)
                                val next = (carouselState.firstVisibleItemIndex + 1) % featuredStories.size
                                carouselState.animateScrollToItem(next)
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("SPOTLIGHT", color = NewsAccent, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.5.sp)
                                Text("Stories worth your attention", color = RykoBrand.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            }
                            Text("${(carouselState.firstVisibleItemIndex + 1).coerceAtMost(featuredStories.size)} / ${featuredStories.size}", color = NewsMuted, fontSize = 12.sp)
                        }
                        LazyRow(state = carouselState, horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(end = 18.dp)) {
                            items(featuredStories, key = { it.link }) { story ->
                                FeaturedNewsCard(story, Modifier.width(318.dp)) {
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(story.link))) }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                            repeat(featuredStories.size) { index ->
                                Box(Modifier.width(if (index == carouselState.firstVisibleItemIndex) 22.dp else 6.dp).height(5.dp).clip(RoundedCornerShape(50)).background(if (index == carouselState.firstVisibleItemIndex) NewsAccent else RykoBrand.Border))
                            }
                            Spacer(Modifier.weight(1f))
                            Text("Swipe to explore", color = NewsMuted, fontSize = 12.sp)
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)){Text(if (category == "All") "Latest updates" else "$category updates",color=RykoBrand.TextPrimary,fontSize=19.sp,fontWeight=FontWeight.Bold);Text(if(loading)"Collecting headlines…" else filtered.size.toString()+" stories",color=NewsMuted,fontSize = 12.sp)}
                    Text(if(refreshing)"Refreshing…" else "Refresh",color=NewsAccent,modifier=Modifier.clickable{kotlinx.coroutines.MainScope().launch{refresh(true)}}.padding(8.dp),fontSize=12.sp)
                }
            }
            if(failed.isNotEmpty() && stories.isNotEmpty()) item { Text("Some sources are unavailable: "+failed.joinToString()+". Showing available stories.",color=Color(0xFFFFD18A),fontSize = 12.sp,modifier=Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0x22C98C35)).padding(12.dp)) }
            if(loading && stories.isEmpty()) items(4) {
                Column(Modifier.fillMaxWidth().rykoGlass(17.dp).padding(13.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    Box(Modifier.fillMaxWidth().height(165.dp).clip(RoundedCornerShape(10.dp)).background(RykoBrand.SurfaceRaised))
                    Box(Modifier.fillMaxWidth(.45f).height(10.dp).background(RykoBrand.SurfaceRaised))
                    Box(Modifier.fillMaxWidth(.9f).height(15.dp).background(RykoBrand.SurfaceRaised))
                    Box(Modifier.fillMaxWidth().height(10.dp).background(RykoBrand.SurfaceRaised))
                }
            } else if(filtered.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(vertical=42.dp),horizontalAlignment=Alignment.CenterHorizontally){
                    Icon(Icons.Default.Newspaper,null,tint=NewsMuted,modifier=Modifier.size(36.dp))
                    Text(error ?: "No stories match this filter.",color=RykoBrand.TextPrimary,fontWeight=FontWeight.SemiBold)
                    Text("Try another category or refresh.",color=NewsMuted,fontSize=12.sp)
                    Text("Try again",color=NewsAccent,modifier=Modifier.clickable{kotlinx.coroutines.MainScope().launch{refresh(true)}}.padding(10.dp))
                }
            } else items(if (category == "All" && search.isBlank() && filtered.isNotEmpty()) filtered.drop(6.coerceAtMost(filtered.size)) else filtered,key={it.link}) { story ->
                NewsCard(story){runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(story.link)))}}
            }
            item{Text("Stories open at their original publishers. Images come from RSS media or article metadata.",color=NewsMuted,fontSize = 12.sp)}
        }
    }
}

@Composable
private fun FeaturedNewsCard(story: NewsStory, modifier: Modifier = Modifier.fillMaxWidth(), onOpen: () -> Unit) {
    Card(
        modifier.rykoGlass(20.dp).clickable(onClick = onOpen),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    ) {
        Box(Modifier.fillMaxWidth().height(230.dp).background(RykoBrand.Surface)) {
            if (story.image != null) {
                AsyncImage(story.image, story.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Newspaper, null, tint = NewsMuted, modifier = Modifier.size(42.dp))
                }
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xF0000000)))))
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(story.source.ifBlank { "Ryko News" }.uppercase(), color = NewsAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(story.title, color = RykoBrand.TextPrimary, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.ExtraBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(formatNewsDate(story.time) + "  ·  Read story  ↗", color = RykoBrand.TextSecondary, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun NewsCard(story:NewsStory,onOpen:()->Unit) {
    Card(Modifier.fillMaxWidth().rykoGlass(18.dp).clickable(onClick=onOpen),shape=RoundedCornerShape(18.dp),colors=CardDefaults.cardColors(containerColor=Color.Transparent)){
        Column{
            Box(Modifier.fillMaxWidth().height(190.dp).background(RykoBrand.Surface),contentAlignment=Alignment.Center){
                if(story.image!=null) AsyncImage(story.image,story.title,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                else Column(horizontalAlignment=Alignment.CenterHorizontally){Icon(Icons.Default.BrokenImage,null,tint=NewsMuted,modifier=Modifier.size(28.dp));Text("Image unavailable",color=NewsMuted,fontSize = 12.sp)}
            }
            Column(Modifier.fillMaxWidth().padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text(story.source.ifBlank{"Ryko News"},color=NewsAccent,fontSize = 12.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                    Icon(Icons.Default.AccessTime,null,tint=NewsMuted,modifier=Modifier.size(12.dp))
                    Text(formatNewsDate(story.time),color=NewsMuted,fontSize = 12.sp,modifier=Modifier.padding(start=4.dp))
                }
                Text(story.title,color=RykoBrand.TextPrimary,fontSize=16.sp,fontWeight=FontWeight.Bold,lineHeight=21.sp,maxLines=3,overflow=TextOverflow.Ellipsis)
                if(story.description.isNotBlank())Text(story.description,color=NewsMuted,fontSize=12.sp,lineHeight=18.sp,maxLines=3,overflow=TextOverflow.Ellipsis)
                Row(verticalAlignment=Alignment.CenterVertically){Text("Read full story",color=NewsAccent,fontSize = 12.sp,fontWeight=FontWeight.SemiBold);Icon(Icons.Default.OpenInNew,null,tint=NewsAccent,modifier=Modifier.padding(start=5.dp).size(13.dp))}
            }
        }
    }
}
private fun formatNewsDate(time:Long)=if(time<=0L)"Recently" else runCatching{DateTimeFormatter.ofPattern("d MMM yyyy",Locale.getDefault()).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(time))}.getOrDefault("Recently")
