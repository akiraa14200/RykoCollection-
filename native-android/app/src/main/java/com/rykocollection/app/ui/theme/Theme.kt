package com.rykocollection.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * RykoCollection visual system: Midnight surfaces with a lavender-led identity
 * and cyan as a restrained secondary accent.
 */
object RykoBrand {
    val Primary = Color(0xFFA99BFF)
    val Secondary = Color(0xFF70D5D0)
    val Background = Color(0xFF090B12)
    val Surface = Color(0xFF171B27)
    val SurfaceRaised = Color(0xFF202536)
    val TextPrimary = Color(0xFFF5F4FA)
    val TextSecondary = Color(0xFFB8BBC8)
    val TextTertiary = Color(0xFF858B9B)
    val Border = Color(0xFF343847)
    val Success = Color(0xFF72D6A2)
    val Warning = Color(0xFFF4C36A)
    val Error = Color(0xFFFF8F9B)
}

private val RykoColors = darkColorScheme(
    primary = RykoBrand.Primary,
    onPrimary = Color(0xFF171326),
    primaryContainer = Color(0xFF302A4A),
    onPrimaryContainer = Color(0xFFF0EDFF),
    secondary = RykoBrand.Secondary,
    onSecondary = Color(0xFF092321),
    secondaryContainer = Color(0xFF183B3A),
    onSecondaryContainer = Color(0xFFDDF8F5),
    background = RykoBrand.Background,
    surface = RykoBrand.Surface,
    surfaceDim = Color(0xFF090B12),
    surfaceBright = Color(0xFF292F40),
    surfaceContainerLowest = Color(0xFF090B12),
    surfaceContainerLow = Color(0xFF121622),
    surfaceContainer = RykoBrand.Surface,
    surfaceContainerHigh = RykoBrand.SurfaceRaised,
    surfaceContainerHighest = Color(0xFF293044),
    surfaceVariant = Color(0xFF202536),
    onBackground = RykoBrand.TextPrimary,
    onSurface = RykoBrand.TextPrimary,
    onSurfaceVariant = RykoBrand.TextSecondary,
    outline = Color(0x66343847),
    outlineVariant = Color(0x40343847),
    error = RykoBrand.Error,
    onError = Color(0xFF260A10)
)

/** Shared type scale. Prefer these styles over one-off sizes in new UI. */
private val RykoTypography = Typography(
    displayLarge = TextStyle(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp),
    displayMedium = TextStyle(fontSize = 29.sp, lineHeight = 35.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    headlineLarge = TextStyle(fontSize = 27.sp, lineHeight = 33.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    headlineMedium = TextStyle(fontSize = 23.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold),
    headlineSmall = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 19.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun RykoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = RykoColors,
        typography = RykoTypography,
        content = content
    )
}
