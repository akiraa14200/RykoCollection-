package com.rykocollection.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rykocollection.app.data.ComicClassificationEntity
import com.rykocollection.app.data.ComicClassificationRepository
import com.rykocollection.app.data.ComicType

@Composable
fun ComicClassificationBadge(
    anilistId: Int,
    title: String,
    alternativeTitles: List<String>
) {
    val context = LocalContext.current
    var cached by remember(anilistId) { mutableStateOf<ComicClassificationEntity?>(null) }
    var researching by remember(anilistId) { mutableStateOf(false) }
    var error by remember(anilistId) { mutableStateOf(false) }

    LaunchedEffect(anilistId, title, alternativeTitles) {
        val repository = ComicClassificationRepository(context)
        cached = runCatching { repository.cached(anilistId) }.getOrNull()
        // The Room result is rendered immediately; a remote manual correction can then replace it.
        runCatching { repository.refreshManualOverride(anilistId, title, alternativeTitles) }.getOrNull()?.let { cached = it }
        val cacheAge = System.currentTimeMillis() - (cached?.lastChecked ?: 0L)
        val cacheTtl = if (cached?.comicType == ComicType.UNKNOWN.name) {
            ComicClassificationRepository.UNKNOWN_CACHE_TTL_MILLIS
        } else {
            ComicClassificationRepository.CACHE_TTL_MILLIS
        }
        val stale = cached == null || cacheAge > cacheTtl
        if (cached?.manuallyCorrected != true && stale) {
            researching = true
            error = false
            try {
                cached = repository.classify(anilistId, title, alternativeTitles)
            } catch (_: Throwable) {
                error = true
            } finally {
                researching = false
                repository.close()
            }
        } else {
            repository.close()
        }
    }

    val type = runCatching { ComicType.valueOf(cached?.comicType ?: "UNKNOWN") }.getOrDefault(ComicType.UNKNOWN)
    val label = when (type) {
        ComicType.MANGA -> "Manga"
        ComicType.MANHWA -> "Manhwa"
        ComicType.MANHUA -> "Manhua"
        ComicType.UNKNOWN -> "Origin unverified"
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Spacer(Modifier.width(2.dp))
            if (researching) CircularProgressIndicator(
                Modifier.size(12.dp), strokeWidth = 1.7.dp,
                color = MaterialTheme.colorScheme.primary
            ) else androidx.compose.material3.Icon(
                Icons.Outlined.Public, null,
                modifier = Modifier.size(13.dp),
                tint = if (type == ComicType.UNKNOWN) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary
            )
            Text(
                when {
                    researching && type == ComicType.UNKNOWN -> "Checking original publication…"
                    researching -> "$label · updating"
                    error && type == ComicType.UNKNOWN -> "Origin unavailable"
                    else -> label
                },
                color = if (type == ComicType.UNKNOWN) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.width(4.dp))
        }
    }
}
