package com.rykocollection.app.ui

import com.rykocollection.app.ui.theme.RykoBrand
import com.rykocollection.app.ui.theme.RykoAppearance

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.hazeEffect

/** Shared source for live, source-backed frosted surfaces across Ryko. */
val LocalRykoHazeState = staticCompositionLocalOf<HazeState?> { null }

enum class RykoGlassLevel {
    Primary, Secondary, Floating, Subtle;

    val fill: Color get() = when (this) {
        Primary -> RykoBrand.Surface.copy(alpha = 0.20f)
        Secondary -> RykoBrand.Surface.copy(alpha = 0.16f)
        Floating -> RykoBrand.SurfaceRaised.copy(alpha = 0.24f)
        Subtle -> RykoBrand.Surface.copy(alpha = 0.12f)
    }
    val highlight: Float get() = when (this) {
        Primary -> 0.34f
        Secondary -> 0.28f
        Floating -> 0.40f
        Subtle -> 0.20f
    }
    val radius: Dp get() = when (this) {
        Primary -> 24.dp
        Secondary -> 20.dp
        Floating -> 22.dp
        Subtle -> 14.dp
    }
}

/**
 * Haze 1.7 provides live source-backed blur without requiring the newer
 * AGP 9 / compile SDK 37 toolchain. The tint and fine border create Ryko's
 * dark Apple-inspired frosted finish above the captured, blurred backdrop.
 */
@Composable
fun Modifier.rykoGlass(
    cornerRadius: Dp = 20.dp,
    surfaceTint: Color = RykoGlassLevel.Secondary.fill,
    highlight: Float = 0.28f,
    blurRadius: Dp = 26.dp,
    showBorder: Boolean = false
): Modifier {
    val hazeState = LocalRykoHazeState.current
    // Keep every glass-backed card and control softly rounded; avoid sharp rectangular corners.
    val glassShape = remember(cornerRadius) { RoundedCornerShape(cornerRadius.coerceAtLeast(18.dp)) }
    val safeHighlight = highlight.coerceIn(0.08f, 0.65f)
    val base = this
        .shadow(12.dp, glassShape, clip = false, ambientColor = Color(0x33000000), spotColor = Color(0x44000000))
        .clip(glassShape)

    return if (hazeState != null && !RykoAppearance.isLight) {
        val blurStyle = remember(blurRadius) {
            HazeStyle(
                backgroundColor = Color.Transparent,
                tints = emptyList(),
                blurRadius = blurRadius,
                noiseFactor = 0.08f
            )
        }
        base
            .hazeEffect(state = hazeState, style = blurStyle)
            .background(surfaceTint.copy(alpha = (surfaceTint.alpha * 0.72f).coerceIn(0.06f, 0.22f)), glassShape)
            .then(if (showBorder) Modifier.border(1.dp, RykoBrand.Border.copy(alpha = 0.28f), glassShape) else Modifier)
    } else {
        base.background(surfaceTint.copy(alpha = if (RykoAppearance.isLight) 0.96f else 0.16f), glassShape)
            .then(if (showBorder) Modifier.border(1.dp, RykoBrand.Border.copy(alpha = 0.28f), glassShape) else Modifier)
    }
}
