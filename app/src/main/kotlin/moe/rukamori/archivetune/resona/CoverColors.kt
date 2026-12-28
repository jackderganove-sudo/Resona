/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toArgb
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.ui.theme.PlayerColorExtractor
import moe.rukamori.archivetune.ui.theme.ThemeSeedPalette
import kotlin.math.abs
import kotlin.math.min

/**
 * "All cover colours" (Emil, 21.12.): with the switch on, the app takes the two
 * main colours of the playing cover, not only one. The colours come from the
 * same extractor as the big player's gradient (PlayerColorExtractor), so the
 * app, the mini player and the player show the same set.
 *
 * - Theme: primary = the usual cover colour, secondary/tertiary = the other
 *   main colours (buttons, chips, containers carry them).
 * - Glass bars (top bars, nav bar, mini player, sheets): a soft gradient wash
 *   over all colours ([ResonaCoverWash]).
 * - Mini player: its own gradient (MiniPlayerCoverColors), same switch
 *   (ResonaMiniPlayerCoverColorsKey), also two colours. The big player keeps up to three.
 */
object ResonaCoverColors {
    /** Emil 21.12.: the app takes the cover's two main colours (calmer, better readable). */
    const val MAX_COLORS = 2

    /** Opacity of the colour wash on glass surfaces. */
    const val WASH_OPACITY = 0.24f

    /** Main colours of the cover, or empty for a grey cover (then the single colour applies). */
    suspend fun extract(bitmap: Bitmap, fallbackColor: Int): List<Color> =
        withContext(Dispatchers.Default) {
            val palette =
                Palette
                    .from(bitmap)
                    .maximumColorCount(PlayerColorExtractor.Config.MAX_COLOR_COUNT)
                    .resizeBitmapArea(PlayerColorExtractor.Config.BITMAP_AREA)
                    .generate()
            val colors = PlayerColorExtractor.extractGradientColors(palette, fallbackColor).take(MAX_COLORS)
            // A grey cover gives only greys: one colour (the normal theme) looks better then.
            if (colors.size < 2 || colors.all { isGrey(it) }) emptyList() else colors
        }

    fun encode(colors: List<Color>): String = colors.joinToString(",") { it.toArgb().toString() }

    fun decode(value: String?): List<Color> =
        value
            ?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull()?.let(::Color) }
            .orEmpty()

    /**
     * Theme seeds: [primary] stays the usual cover colour, the other main colours
     * (clearly different hues) become secondary and tertiary. Null when the cover
     * has only one hue.
     */
    fun seedPalette(primary: Color, colors: List<Color>): ThemeSeedPalette? {
        val others = colors.filter { !isGrey(it) && hueDistance(it, primary) >= MIN_HUE_DISTANCE }
        val secondary = others.firstOrNull() ?: return null
        val tertiary =
            others.drop(1).firstOrNull { hueDistance(it, secondary) >= MIN_HUE_DISTANCE } ?: secondary
        return ThemeSeedPalette(
            primary = primary,
            secondary = secondary,
            tertiary = tertiary,
            neutral = primary,
        )
    }

    private const val MIN_HUE_DISTANCE = 24f

    private fun hsv(color: Color): FloatArray =
        FloatArray(3).also { android.graphics.Color.colorToHSV(color.toArgb(), it) }

    private fun isGrey(color: Color): Boolean {
        val hsv = hsv(color)
        return hsv[1] < 0.15f || hsv[2] < 0.08f
    }

    private fun hueDistance(a: Color, b: Color): Float {
        val d = abs(hsv(a)[0] - hsv(b)[0])
        return min(d, 360f - d)
    }
}

/**
 * Soft diagonal wash over all cover colours, drawn on top of a glass surface
 * (inside its Box). Nothing when the switch is off or the cover has one colour.
 */
@Composable
fun BoxScope.ResonaCoverWash(shape: Shape = RectangleShape, opacity: Float = ResonaCoverColors.WASH_OPACITY) {
    // The Kawaii theme's glass stays pastel, whatever the cover looks like.
    if (LocalKawaiiTheme.current) return
    val colors = ResonaGlass.coverColors
    if (colors.size < 2) return
    val brush = remember(colors, opacity) { Brush.linearGradient(colors.map { it.copy(alpha = opacity) }) }
    Box(modifier = Modifier.matchParentSize().clip(shape).background(brush))
}
