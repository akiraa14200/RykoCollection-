package com.rykocollection.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rykocollection.app.data.AniListMediaTag
import com.rykocollection.app.data.GenreDistributionCalculator
import com.rykocollection.app.data.GenreDistributionItem
import kotlin.math.PI
import kotlin.math.atan2

private val GenrePalette = mapOf(
    "action" to Color(0xFFFF986E),
    "adventure" to Color(0xFF65C8B8),
    "comedy" to Color(0xFFF0C66C),
    "drama" to Color(0xFFB6A1FF),
    "fantasy" to Color(0xFF9B8BFF),
    "horror" to Color(0xFFE87591),
    "mystery" to Color(0xFF69AEE8),
    "romance" to Color(0xFFEA91BD),
    "sci-fi" to Color(0xFF63D3E2),
    "slice of life" to Color(0xFF9BCB83),
    "sports" to Color(0xFFD5A36D)
)

private fun genreColor(name: String): Color =
    GenrePalette[name.lowercase()] ?: Color(0xFF9DA8BD)

@Composable
fun GenreDistributionChart(
    genres: List<String>,
    tags: List<AniListMediaTag>,
    modifier: Modifier = Modifier
) {
    val profile = remember(genres, tags) {
        GenreDistributionCalculator.calculate(genres, tags)
    }
    var selectedIndex by remember(profile.distribution) { mutableIntStateOf(0) }
    val selected = profile.distribution.getOrNull(selectedIndex)
    val segmentAnimations = profile.distribution.mapIndexed { index, _ ->
        animateFloatAsState(
            targetValue = if (index == selectedIndex) 1f else 0.84f,
            label = "genre-segment"
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(
                Brush.linearGradient(
                    listOf(Color(0xD91D1D27), Color(0xB3131822), Color(0xB31B1B1F))
                )
            )
            .border(
                1.dp,
                Brush.linearGradient(listOf(Color(0x55A99BFF), Color(0x224CCED0), Color(0x22FFFFFF))),
                RoundedCornerShape(20.dp)
            )
            .padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                "GENRE PROFILE",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.5.sp
            )
            Text(
                "A metadata-based estimate of the main genres",
                color = Color(0xFFAAA8B5),
                fontSize = 10.sp
            )
        }

        if (profile.distribution.size >= 2) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier.size(154.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(profile.distribution) {
                                detectTapGestures { point ->
                                    val cx = size.width / 2f
                                    val cy = size.height / 2f
                                    val angle = ((atan2(point.y - cy, point.x - cx) * 180.0 / PI + 90.0) + 360.0) % 360.0
                                    var cursor = 0.0
                                    profile.distribution.forEachIndexed { index, item ->
                                        val next = cursor + item.percentage * 3.6
                                        if (angle >= cursor && angle < next) selectedIndex = index
                                        cursor = next
                                    }
                                }
                            }
                    ) {
                        val stroke = 19.dp.toPx()
                        val diameter = size.minDimension - stroke
                        val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
                        drawCircle(
                            color = Color(0xFF343441),
                            radius = diameter / 2f,
                            center = Offset(size.width / 2f, size.height / 2f),
                            style = Stroke(width = stroke)
                        )
                        var start = -90f
                        profile.distribution.forEachIndexed { index, item ->
                            val animated = segmentAnimations[index].value
                            val sweep = item.percentage * 3.6f
                            drawArc(
                                color = genreColor(item.name).copy(alpha = animated),
                                startAngle = start + 1.8f,
                                sweepAngle = (sweep - 3.6f).coerceAtLeast(0.5f),
                                useCenter = false,
                                topLeft = topLeft,
                                size = Size(diameter, diameter),
                                style = Stroke(width = stroke * animated, cap = StrokeCap.Round)
                            )
                            start += sweep
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            selected?.name ?: "Genres",
                            color = Color(0xFFE9E7F2),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                        Text(
                            selected?.let { "${it.percentage}%" } ?: "—",
                            color = Color.White,
                            fontSize = 23.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text("ESTIMATED", color = Color(0xFF8F8D9A), fontSize = 8.sp, letterSpacing = 1.sp)
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    profile.distribution.forEachIndexed { index, item ->
                        GenreLegendRow(
                            item = item,
                            selected = selectedIndex == index,
                            onClick = { selectedIndex = index }
                        )
                    }
                }
            }

            selected?.let { item ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x331A1A24))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text("WHY ${item.name.uppercase()}?", color = genreColor(item.name), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Text(
                        item.supportingTags.joinToString("  ·  "),
                        color = Color(0xFFD0CED9),
                        fontSize = 11.sp
                    )
                }
            }
        } else {
            Text(
                "Not enough reliable tag evidence to calculate percentages. Showing the official genres instead.",
                color = Color(0xFFB7B4C2),
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                genres.distinct().forEach { genre ->
                    GenreChip(genre, genreColor(genre))
                }
            }
        }

        if (profile.themes.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(
                    "STORY THEMES",
                    color = Color(0xFFBDBAC8),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.3.sp
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    profile.themes.forEach { theme ->
                        GenreChip(theme, Color(0xFF9B9BB2))
                    }
                }
            }
        }

        Text(
            "Based on AniList tag relevance · not official story-time percentages",
            color = Color(0xFF858391),
            fontSize = 9.sp,
            lineHeight = 13.sp
        )
    }
}

@Composable
private fun GenreLegendRow(
    item: GenreDistributionItem,
    selected: Boolean,
    onClick: () -> Unit
) {
    val color = genreColor(item.name)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) Color(0x332B2A3B) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(6.dp))
            Text(
                item.name,
                modifier = Modifier.weight(1f),
                color = if (selected) Color.White else Color(0xFFCAC8D3),
                fontSize = 10.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1
            )
            Text(
                "${item.percentage}%",
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(CircleShape)
                .background(Color(0xFF363541))
        ) {
            Box(
                Modifier
                    .fillMaxWidth(item.percentage / 100f)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.55f), color)))
            )
        }
    }
}

@Composable
private fun GenreChip(label: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.13f),
        contentColor = Color(0xFFE2E0EB),
        shape = RoundedCornerShape(50),
        modifier = Modifier.border(1.dp, color.copy(alpha = 0.25f), RoundedCornerShape(50))
    ) {
        Text(label, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), fontSize = 10.sp)
    }
}
