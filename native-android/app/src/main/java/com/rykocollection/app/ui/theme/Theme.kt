package com.rykocollection.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp

/**
 * RykoCollection visual system: Cyan + Midnight Black.
 * Keep accent use intentional; large surfaces stay neutral and dark.
 */
object RykoBrand {
    val Primary = Color(0xFF00D9F5)
    val Secondary = Color(0xFF68E8F7)
    val Background = Color(0xFF0B0F12)
    val Surface = Color(0xFF111820)
    val Card = Color(0xFF000000)
    val SurfaceRaised = Color(0xFF151D23)
    val TextPrimary = Color(0xFFF5F7FA)
    val TextSecondary = Color(0xFFA0ADB5)
    val TextTertiary = Color(0xFF77858E)
    val Border = Color(0xFF202A30)
    val Success = Color(0xFF69D9A5)
    val Warning = Color(0xFFF2C66D)
    val Error = Color(0xFFFF8D9A)
}

private val RykoColors = darkColorScheme(
    primary = RykoBrand.Primary,
    onPrimary = Color(0xFF00242A),
    primaryContainer = Color(0xFF12343A),
    onPrimaryContainer = Color(0xFFD8FAFF),
    secondary = RykoBrand.Secondary,
    onSecondary = Color(0xFF00252B),
    secondaryContainer = Color(0xFF15343A),
    onSecondaryContainer = Color(0xFFD8FAFF),
    background = RykoBrand.Background,
    surface = RykoBrand.Surface,
    surfaceDim = RykoBrand.Background,
    surfaceBright = Color(0xFF29343A),
    surfaceContainerLowest = RykoBrand.Background,
    surfaceContainerLow = Color(0xFF11171B),
    surfaceContainer = RykoBrand.Surface,
    surfaceContainerHigh = RykoBrand.SurfaceRaised,
    surfaceContainerHighest = Color(0xFF263239),
    surfaceVariant = RykoBrand.SurfaceRaised,
    onBackground = RykoBrand.TextPrimary,
    onSurface = RykoBrand.TextPrimary,
    onSurfaceVariant = RykoBrand.TextSecondary,
    outline = RykoBrand.Border,
    outlineVariant = Color(0x66343F45),
    error = RykoBrand.Error,
    onError = Color(0xFF2B080D)
)

/** Shared type scale. Prefer these styles over one-off sizes in new UI. */
private val RykoTypography = Typography(
    displayLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp),
    displayMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 29.sp, lineHeight = 35.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    headlineLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 27.sp, lineHeight = 33.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    headlineMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 23.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold),
    headlineSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp, lineHeight = 21.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 13.sp, lineHeight = 19.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun RykoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = RykoColors,
        typography = RykoTypography,
        content = content
    )
}
