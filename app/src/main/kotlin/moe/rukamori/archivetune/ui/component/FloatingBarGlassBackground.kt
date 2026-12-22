/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.component

import moe.rukamori.archivetune.resona.ResonaCoverWash
import android.os.Build
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.hazeGlass
import moe.rukamori.archivetune.resona.liquid.LocalResonaBackdrop
import moe.rukamori.archivetune.resona.liquid.resonaLiquidActive
import moe.rukamori.archivetune.resona.liquid.resonaLiquidSurface
import moe.rukamori.archivetune.resona.liquid.resonaLiquidTint

val isGlassBackgroundSupported: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

private val isShaderGlassSupported: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

@OptIn(ExperimentalHazeApi::class)
@Composable
fun FloatingBarGlassBackground(
    hazeState: HazeState,
    shape: RoundedCornerShape,
    pureBlack: Boolean,
    modifier: Modifier = Modifier,
) {
    // Resona: real Liquid Glass (refraction of the app content behind the bar) when the
    // Liquid style is chosen on Android 13+ and the recorded backdrop reaches this bar.
    val liquidBackdrop = LocalResonaBackdrop.current
    if (liquidBackdrop != null && resonaLiquidActive) {
        Box(modifier = modifier.resonaLiquidSurface(liquidBackdrop, shape, resonaLiquidTint())) {
            ResonaCoverWash(shape)
        }
        return
    }
    // Resona: one glass for every floating bar (same values as the iPad).
    moe.rukamori.archivetune.resona.ResonaGlassBackground(hazeState = hazeState, shape = shape, modifier = modifier)
}

@Composable
private fun FrostedGlassBackground(
    hazeState: HazeState,
    shape: RoundedCornerShape,
    surfaceColor: Color,
    isDarkSurface: Boolean,
    modifier: Modifier,
) {
    val hazeInput = remember(hazeState) { HazeInput.Sources(hazeState) }
    val blurStyle = remember(surfaceColor, isDarkSurface) {
        HazeBlurStyle {
            backgroundColor(surfaceColor)
            blurRadius(20.dp)
            noiseFactor(0f)
            colorEffects(
                listOf(
                    HazeColorEffect.tint(surfaceColor.copy(alpha = if (isDarkSurface) 0.42f else 0.36f)),
                ),
            )
            fallbackColorEffect(HazeColorEffect.tint(surfaceColor))
        }
    }
    val rimBrush = remember(isDarkSurface) {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = if (isDarkSurface) 0.22f else 0.5f),
                Color.White.copy(alpha = 0.04f),
                Color.White.copy(alpha = if (isDarkSurface) 0.1f else 0.24f),
            ),
        )
    }
    Box(
        modifier = modifier
            .hazeBlur(
                input = hazeInput,
                style = blurStyle,
                expandLayerBounds = true,
            )
            .border(width = 1.dp, brush = rimBrush, shape = shape),
    )
}
