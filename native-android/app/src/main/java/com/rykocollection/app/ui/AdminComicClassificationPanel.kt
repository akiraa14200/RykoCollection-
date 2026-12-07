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
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

private val ClassificationClassificationAdminPanel = Color(0xFF101015)
private val ClassificationClassificationAdminMuted = Color(0xFFA1A1AA)
private val ClassificationClassificationAdminAccent = Color(0xFF9B8CFF)
private val ClassificationClassificationAdminDanger = Color(0xFFFF8D9A)

private fun JsonObject.classificationText(key: String): String =
    this[key]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }.orEmpty()

@Composable
internal fun AdminComicClassificationPanel(client: SupabaseClient) {
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        busy = true
        error = null
        try {
            rows = client.postgrest["comic_classifications"].select {
                order("last_checked", io.github.jan.supabase.postgrest.query.Order.DESCENDING)
                limit(500)
            }.decodeList<JsonObject>()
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
            val current = row.classificationText("comic_type").ifBlank { "UNKNOWN" }
            val manual = row["manually_corrected"]?.jsonPrimitive?.contentOrNull == "true"
            val confidence = row["confidence"]?.jsonPrimitive?.intOrNull ?: 0
            val sources = row["sources"] as? JsonArray ?: JsonArray(emptyList())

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
                                            client.postgrest["comic_classifications"].upsert(buildJsonObject {
                                                put("anilist_id", id)
                                                put("title", title)
                                                put("comic_type", type)
                                                put("confidence", if (type == "UNKNOWN") 0 else 100)
                                                put("reason", "Manually corrected by an administrator.")
                                                put("sources", sources)
                                                put("verified", type != "UNKNOWN")
                                                put("manually_corrected", true)
                                                put("last_checked", java.time.Instant.now().toString())
                                                put("updated_at", java.time.Instant.now().toString())
                                            }) { onConflict = "anilist_id" }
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
                    if (sources.isNotEmpty()) {
                        Text("SOURCES", color = ClassificationAdminAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        sources.take(4).forEach { source ->
                            Text(source.jsonPrimitive.contentOrNull.orEmpty(), color = Color(0xFF9BCBFF), fontSize = 9.sp)
                        }
                    }
                    TextButton(onClick = {
                        scope.launch {
                            busy = true
                            try {
                                client.postgrest["comic_classifications"].delete { filter { eq("anilist_id", id) } }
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
