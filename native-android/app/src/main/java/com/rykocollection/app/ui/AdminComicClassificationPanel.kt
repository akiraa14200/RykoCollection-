package com.rykocollection.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import com.rykocollection.app.BuildConfig
import com.rykocollection.app.data.CloudflareComicAdminProvider
import com.rykocollection.app.data.ComicType
import androidx.compose.runtime.DisposableEffect

private val ClassificationAdminPanel = Color(0xFF101015)
private val ClassificationAdminMuted = Color(0xFFA1A1AA)
private val ClassificationAdminAccent = Color(0xFF9B8CFF)
private val ClassificationAdminDanger = Color(0xFFFF8D9A)

private fun JsonObject.classificationText(key: String): String =
    this[key]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }.orEmpty()

@Composable
internal fun AdminComicClassificationPanel(accessToken: String) {
    val scope = rememberCoroutineScope()
    val provider = remember { CloudflareComicAdminProvider(BuildConfig.RYKO_WORKER_URL, BuildConfig.SUPABASE_PUBLISHABLE_KEY) }
    DisposableEffect(provider) { onDispose { provider.close() } }
    var rows by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        busy = true
        error = null
        try {
            rows = provider.list(accessToken)
        } catch (t: Throwable) {
            error = t.message ?: "Classification records could not be loaded."
        } finally { busy = false }
    }

    LaunchedEffect(Unit) { reload() }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("COMIC ORIGIN DATABASE", color = ClassificationAdminAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
        Text("Manga / Manhwa / Manhua", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
        Text("Review evidence, confidence and source links. Manual corrections are shared and override automatic results.", color = ClassificationAdminMuted, fontSize = 11.sp, lineHeight = 16.sp)
        OutlinedTextField(
            value = search, onValueChange = { search = it },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Search title or AniList ID") }
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { scope.launch { reload() } }, enabled = !busy) {
                Text(if (busy) "Loading…" else "Refresh")
            }
            Text(rows.size.toString() + " records", color = ClassificationAdminMuted, modifier = Modifier.padding(top = 12.dp))
        }
        error?.let { Text(it, color = ClassificationAdminDanger, fontSize = 11.sp) }
        notice?.let { Text(it, color = Color(0xFF9FD9B1), fontSize = 11.sp) }

        rows.filter {
            it.classificationText("title").contains(search, true) ||
                it.classificationText("anilist_id").contains(search, true)
        }.forEach { row ->
            val id = row["anilist_id"]?.jsonPrimitive?.intOrNull ?: 0
            val title = row.classificationText("title")
            val current = row.classificationText("type").ifBlank { "UNKNOWN" }
            val manual = row["manually_corrected"]?.jsonPrimitive?.contentOrNull == "true"
            val confidence = row["confidence"]?.jsonPrimitive?.intOrNull ?: 0
            val sources = row["sources"] as? JsonArray ?: JsonArray(emptyList())
            val evidence = row["evidence"] as? JsonArray ?: JsonArray(emptyList())
            val complete = row["complete"]?.jsonPrimitive?.contentOrNull

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = ClassificationAdminPanel)
            ) {
                Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title.ifBlank { "AniList #" + id }, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text("AniList ID " + id + " · " + current + " · " + confidence + "% confidence · " + if (manual) "Manual override" else "Automatic",
                        color = ClassificationAdminMuted, fontSize = 10.sp)
                    Text(row.classificationText("reason"), color = ClassificationAdminMuted, fontSize = 10.sp, lineHeight = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("MANGA", "MANHWA", "MANHUA", "UNKNOWN").forEach { type ->
                            FilterChip(
                                selected = current == type,
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        error = null
                                        try {
                                            provider.override(accessToken, id, title, ComicType.valueOf(type))
                                            notice = "Manual classification saved for " + title + "."
                                            reload()
                                        } catch (t: Throwable) {
                                            error = t.message ?: "Could not save the manual correction."
                                            busy = false
                                        }
                                    }
                                },
                                label = { Text(type.lowercase().replaceFirstChar { it.uppercase() }, fontSize = 9.sp) }
                            )
                        }
                    }
                    if (evidence.isNotEmpty()) {
                        Text("RESEARCH EVIDENCE", color = ClassificationAdminAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        evidence.take(5).forEach { item ->
                            val detail = item as? JsonObject ?: return@forEach
                            Text(
                                detail.classificationText("source") + " · " +
                                    detail.classificationText("matchedTitle") + " · " +
                                    detail.classificationText("country"),
                                color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold
                            )
                            val excerpt = detail.classificationText("excerpt").ifBlank {
                                detail.classificationText("property")
                            }
                            if (excerpt.isNotBlank()) Text(excerpt, color = ClassificationAdminMuted, fontSize = 9.sp, lineHeight = 13.sp)
                            Text(detail.classificationText("url"), color = Color(0xFF9BCBFF), fontSize = 9.sp)
                        }
                    } else if (sources.isNotEmpty()) {
                        Text("SOURCE LINKS", color = ClassificationAdminAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        sources.take(5).forEach { source ->
                            Text(source.jsonPrimitive.contentOrNull.orEmpty(), color = Color(0xFF9BCBFF), fontSize = 9.sp)
                        }
                    }
                    TextButton(onClick = {
                        scope.launch {
                            busy = true
                            try {
                                provider.reset(accessToken, id)
                                notice = "Classification reset. It will be researched next time the details page opens."
                                reload()
                            } catch (t: Throwable) {
                                error = t.message ?: "Could not reset classification."
                                busy = false
                            }
                        }
                    }, enabled = !busy) { Text("Reset automatic result", color = ClassificationAdminDanger, fontSize = 10.sp) }
                }
            }
        }
        if (!busy && rows.isEmpty() && error == null) {
            Text("No classifications yet. Open manga details pages to begin on-demand research.", color = ClassificationAdminMuted, fontSize = 11.sp)
        }
    }
}
