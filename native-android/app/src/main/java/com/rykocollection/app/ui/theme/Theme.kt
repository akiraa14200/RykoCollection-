package com.rykocollection.app.ui.theme

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp

/**
 * Single source of truth for RykoCollection appearance.
 * All screen accents and surfaces read these snapshot-backed values so changing
 * an option in Settings immediately updates every composed screen.
 */
object RykoAppearance {
    private const val PREFS = "ryko_appearance"
    private const val ACCENT_KEY = "accent"
    private const val THEME_KEY = "theme"

    private val accentValues = setOf("Cyan", "Emerald", "Pink", "Red", "Orange", "Purple")
    private val themeValues = setOf("Black", "Pure Black", "White", "Fade Orange", "Fade Green")

    var accentName by mutableStateOf("Orange")
        private set
    var themeName by mutableStateOf("Pure Black")
        private set

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        accentName = prefs.getString(ACCENT_KEY, "Orange")?.takeIf { it in accentValues } ?: "Orange"
        themeName = prefs.getString(THEME_KEY, "Pure Black")?.takeIf { it in themeValues } ?: "Pure Black"
    }

    fun setAccent(context: Context, value: String) {
        if (value !in accentValues) return
        accentName = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(ACCENT_KEY, value).apply()
    }

    fun setTheme(context: Context, value: String) {
        if (value !in themeValues) return
        themeName = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(THEME_KEY, value).apply()
    }

    val isLight: Boolean get() = themeName == "White"

    val accent: Color get() = when (accentName) {
        "Emerald" -> Color(0xFF00D69B)
        "Pink" -> Color(0xFFFF6FAE)
        "Red" -> Color(0xFFFF5A5F)
        "Orange" -> Color(0xFFFF9B42)
        "Purple" -> Color(0xFFAD82FF)
        else -> Color(0xFF00D9F5)
    }
}

object RykoBrand {
    val Primary: Color get() = RykoAppearance.accent
    val OnPrimary: Color get() = Color(0xFF071114)
    val Secondary: Color get() = when (RykoAppearance.accentName) {
        "Emerald" -> Color(0xFF73E7BF)
        "Pink" -> Color(0xFFFFA6CA)
        "Red" -> Color(0xFFFF9A9D)
        "Orange" -> Color(0xFFFFC17D)
        "Purple" -> Color(0xFFD0B7FF)
        else -> Color(0xFF68E8F7)
    }
    val Background: Color get() = when (RykoAppearance.themeName) {
        "Pure Black" -> Color(0xFF000000)
        "White" -> Color(0xFFF5F7F8)
        "Fade Orange" -> Color(0xFF140F0B)
        "Fade Green" -> Color(0xFF0A120E)
        else -> Color(0xFF0B0F12)
    }
    val Surface: Color get() = when (RykoAppearance.themeName) {
        "White" -> Color(0xFFFFFFFF)
        "Fade Orange" -> Color(0xFF21170F)
        "Fade Green" -> Color(0xFF111D16)
        "Pure Black" -> Color(0xFF090909)
        else -> Color(0xFF111820)
    }
    val Card: Color get() = when (RykoAppearance.themeName) {
        "White" -> Color(0xFFFFFFFF)
        "Fade Orange" -> Color(0xFF100B07)
        "Fade Green" -> Color(0xFF060D09)
        "Pure Black" -> Color(0xFF000000)
        else -> Color(0xFF000000)
    }
    val SurfaceRaised: Color get() = when (RykoAppearance.themeName) {
        "White" -> Color(0xFFF0F2F4)
        "Fade Orange" -> Color(0xFF2B1D13)
        "Fade Green" -> Color(0xFF19271D)
        "Pure Black" -> Color(0xFF141414)
        else -> Color(0xFF151D23)
    }
    val BackgroundBrush: Brush get() = when (RykoAppearance.themeName) {
        "Fade Orange" -> Brush.verticalGradient(listOf(Color(0xFF2A170B), Color(0xFF140F0B), Color(0xFF0A0807)))
        "Fade Green" -> Brush.verticalGradient(listOf(Color(0xFF102619), Color(0xFF0A120E), Color(0xFF070B08)))
        "White" -> Brush.verticalGradient(listOf(Color(0xFFF5F7F8), Color(0xFFEAF0F3), Color(0xFFF5F7F8)))
        else -> Brush.verticalGradient(listOf(Background, Background))
    }
    val TextPrimary: Color get() = if (RykoAppearance.isLight) Color(0xFF111820) else Color(0xFFF5F7FA)
    val TextSecondary: Color get() = if (RykoAppearance.isLight) Color(0xFF53616A) else Color(0xFFA0ADB5)
    val TextTertiary: Color get() = if (RykoAppearance.isLight) Color(0xFF697780) else Color(0xFF77858E)
    val Border: Color get() = when (RykoAppearance.themeName) {
        "White" -> Color(0xFFD5DDE2)
        "Fade Orange" -> Color(0xFF493222)
        "Fade Green" -> Color(0xFF2B4433)
        "Pure Black" -> Color(0xFF292929)
        else -> Color(0xFF29343A)
    }
    val Success = Color(0xFF69D9A5)
    val Warning = Color(0xFFF2C66D)
    val Error = Color(0xFFFF8D9A)
}

@Composable
private fun rykoColorScheme() = if (RykoAppearance.isLight) {
    lightColorScheme(
        primary = RykoBrand.Primary,
        onPrimary = RykoBrand.OnPrimary,
        primaryContainer = RykoBrand.Primary.copy(alpha = 0.14f),
        onPrimaryContainer = Color(0xFF172027),
        secondary = RykoBrand.Secondary,
        onSecondary = Color(0xFF172027),
        background = RykoBrand.Background,
        surface = RykoBrand.Surface,
        surfaceVariant = RykoBrand.SurfaceRaised,
        onBackground = RykoBrand.TextPrimary,
        onSurface = RykoBrand.TextPrimary,
        onSurfaceVariant = RykoBrand.TextSecondary,
        outline = RykoBrand.Border,
        outlineVariant = RykoBrand.Border.copy(alpha = 0.7f),
        error = RykoBrand.Error
    )
} else {
    darkColorScheme(
        primary = RykoBrand.Primary,
        onPrimary = Color(0xFF071114),
        primaryContainer = RykoBrand.Primary.copy(alpha = 0.18f),
        onPrimaryContainer = RykoBrand.TextPrimary,
        secondary = RykoBrand.Secondary,
        onSecondary = Color(0xFF071114),
        secondaryContainer = RykoBrand.Secondary.copy(alpha = 0.15f),
        onSecondaryContainer = RykoBrand.TextPrimary,
        background = RykoBrand.Background,
        surface = RykoBrand.Surface,
        surfaceDim = RykoBrand.Background,
        surfaceBright = RykoBrand.SurfaceRaised,
        surfaceContainerLowest = RykoBrand.Background,
        surfaceContainerLow = RykoBrand.Surface,
        surfaceContainer = RykoBrand.Surface,
        surfaceContainerHigh = RykoBrand.SurfaceRaised,
        surfaceContainerHighest = RykoBrand.SurfaceRaised,
        surfaceVariant = RykoBrand.SurfaceRaised,
        onBackground = RykoBrand.TextPrimary,
        onSurface = RykoBrand.TextPrimary,
        onSurfaceVariant = RykoBrand.TextSecondary,
        outline = RykoBrand.Border,
        outlineVariant = RykoBrand.Border.copy(alpha = 0.7f),
        error = RykoBrand.Error,
        onError = Color(0xFF2B080D)
    )
}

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
        colorScheme = rykoColorScheme(),
        typography = RykoTypography,
        content = content
    )
}
