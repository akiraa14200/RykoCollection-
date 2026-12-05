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
import com.rykocollection.app.ui.theme.RykoBrand
import com.rykocollection.app.data.AniListMediaTag
import com.rykocollection.app.data.GenreDistributionCalculator
import com.rykocollection.app.data.GenreDistributionItem
import kotlin.math.PI
import kotlin.math.atan2

private val GenrePalette = mapOf(
    "action" to Color(0xFFFF5C35),
    "adventure" to Color(0xFF00D6B2),
    "comedy" to Color(0xFFFFC400),
    "drama" to Color(0xFFB18CFF),
    "fantasy" to Color(0xFF795CFF),
    "horror" to Color(0xFFFF477E),
    "mystery" to Color(0xFF3D9BFF),
    "romance" to Color(0xFFFF70B8),
    "sci-fi" to Color(0xFF00CFE8),
    "slice of life" to Color(0xFF8ED64F),
    "sports" to Color(0xFFFF963D)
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
    var showBarChart by remember { mutableStateOf(false) }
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
                Brush.linearGradient(listOf(RykoBrand.Primary.copy(alpha = 0.22f), RykoBrand.Secondary.copy(alpha = 0.10f), Color.Transparent)),
                RoundedCornerShape(20.dp)
            )
            .padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "GENRE PROFILE",
                    color = RykoBrand.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.25.sp
                )
                Text(
                    "Explore what defines this story",
                    color = RykoBrand.TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            if (profile.distribution.size >= 2) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(11.dp))
                        .background(RykoBrand.Surface)
                        .padding(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ChartModeButton(
                        label = "◉",
                        selected = !showBarChart,
                        onClick = { showBarChart = false }
                    )
                    ChartModeButton(
                        label = "▤",
                        selected = showBarChart,
                        onClick = { showBarChart = true }
                    )
                }
            }
        }

        if (profile.distribution.size >= 2) {
            if (showBarChart) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    profile.distribution.forEachIndexed { index, item ->
                        GenreBarRow(
                            item = item,
                            selected = selectedIndex == index,
                            onClick = { selectedIndex = index }
                        )
                    }
                }
            } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier.size(166.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(profile.distribution) {
                                detectTapGestures { point ->
                                    val cx = size.width / 2f
                                    val cy = size.height / 2f
                                    val dx = point.x - cx
                                    val dy = point.y - cy
                                    val distance = kotlin.math.hypot(dx, dy)
                                    val ringRadius = (minOf(size.width, size.height).toFloat() - 19.dp.toPx()) / 2f
                                    val hitSlop = 19.dp.toPx() * 1.25f
                                    if (kotlin.math.abs(distance - ringRadius) <= hitSlop) {
                                        val angle = ((atan2(dy, dx) * 180.0 / PI + 90.0) + 360.0) % 360.0
                                        var cursor = 0.0
                                        profile.distribution.forEachIndexed { index, item ->
                                            val next = cursor + item.percentage * 3.6
                                            if (angle >= cursor && angle < next) selectedIndex = index
                                            cursor = next
                                        }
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
                            color = RykoBrand.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Text(
                            selected?.let { "${it.percentage}%" } ?: "—",
                            color = RykoBrand.TextPrimary,
                            fontSize = 29.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text("ESTIMATED", color = RykoBrand.TextTertiary, fontSize = 9.sp, letterSpacing = 1.2.sp)
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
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
                    Text("WHY ${item.name.uppercase()}?", color = genreColor(item.name), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.1.sp)
                    Text(
                        item.supportingTags.joinToString("  ·  "),
                        color = RykoBrand.TextSecondary,
                        fontSize = 11.sp
                    )
                }
            }
        } else {
            Text(
                "Not enough reliable tag evidence to calculate percentages. Showing the official genres instead.",
                color = RykoBrand.TextSecondary,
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
                    color = RykoBrand.TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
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
            color = RykoBrand.TextTertiary,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
    }
}


@Composable
private fun ChartModeButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .size(width = 34.dp, height = 32.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        color = if (selected) RykoBrand.Primary else Color.Transparent,
        contentColor = if (selected) RykoBrand.OnPrimary else RykoBrand.TextSecondary,
        shape = RoundedCornerShape(8.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun GenreBarRow(
    item: GenreDistributionItem,
    selected: Boolean,
    onClick: () -> Unit
) {
    val color = genreColor(item.name)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) RykoBrand.Primary.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(9.dp))
            Text(
                item.name,
                modifier = Modifier.weight(1f),
                color = if (selected) RykoBrand.TextPrimary else RykoBrand.TextSecondary,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold
            )
            Text(
                "${item.percentage}%",
                color = RykoBrand.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(7.dp)
                .clip(CircleShape)
                .background(RykoBrand.Border)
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
            .background(if (selected) RykoBrand.Primary.copy(alpha = 0.14f) else Color.Transparent)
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
                color = if (selected) RykoBrand.TextPrimary else RykoBrand.TextSecondary,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1
            )
            Text(
                "${item.percentage}%",
                color = RykoBrand.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(CircleShape)
                .background(RykoBrand.Border)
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
        contentColor = RykoBrand.TextPrimary,
        shape = RoundedCornerShape(50),
        modifier = Modifier.border(1.dp, color.copy(alpha = 0.25f), RoundedCornerShape(50))
    ) {
        Text(label, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}
