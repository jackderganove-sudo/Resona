/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.liquid

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import moe.rukamori.archivetune.resona.ResonaGlass

/**
 * Real Liquid Glass for the floating bars (mini player, navigation pill, search
 * circle) and the player's sliders, after Convx and OpenTune (both GPL-3.0) on
 * Kyant0's backdrop library (Apache-2.0): the app content behind the bar is
 * recorded once per frame ([LocalResonaBackdrop], set by MainActivity on the
 * NavHost) and refracted at the bar's rounded edges, with a light rim.
 *
 * Only when Settings > Appearance > glass style is Liquid Glass and the device
 * runs Android 13+ (the lens is an AGSL runtime shader); otherwise the bars keep
 * Resona's frosted haze glass.
 */
object ResonaLiquid {
    /**
     * Blur of what shows through the bars. Pixel test 19.12.: at 4 and 10 dp
     * headlines behind the bar mixed with its labels; at 20 dp with tint 0.72 (test 5)
     * Emil saw plain frosted glass again. 20.12. Emil: back to test 1 (4 dp), a bit more tint, less blur on black.
     */
    val BLUR = 3.dp
    /** Width of the refracting band along the edge. */
    val LENS_HEIGHT = 20.dp
    /**
     * How far content is pulled in at the very edge. Pixel test 19.12.: at 30 dp text
     * from just outside the bars showed sharp in their edges and looked busy; 18 dp under
     * a thick tint was invisible (test 5).
     */
    val LENS_AMOUNT = 30.dp
    /** Tint over the refracted content (cover colour, like the frosted glass). */
    const val TINT_OPACITY = 0.26f
    /** Share of the theme's accent colour in the bar tint (Emil 19.12.: glass tinted in the accent, like ArchiveTune). */
    const val ACCENT_MIX = 0.5f

    /** 3D look (Emil 20.12. on test 7: "zu wenig 3D"): brighter, wider rim light. */
    val rim: Highlight = Highlight.Default.copy(width = 1.5.dp, alpha = 1f)
    /** Soft drop shadow under the floating bars. */
    val dropShadow: Shadow = Shadow(radius = 18.dp, color = Color.Black.copy(alpha = 0.32f))
    /** Darker edge inside the glass, so the body reads as curved. */
    val edgeShadow: InnerShadow = InnerShadow(radius = 8.dp, alpha = 0.55f)
}

/** Tint of the Liquid Glass bars: Resona's cover glass tint pulled towards the accent colour. */
@Composable
fun resonaLiquidTint(): Color =
    androidx.compose.ui.graphics.lerp(
        moe.rukamori.archivetune.resona.resonaGlassTint(),
        androidx.compose.material3.MaterialTheme.colorScheme.primary,
        ResonaLiquid.ACCENT_MIX,
    )

/**
 * The recorded app content behind the floating bars. Null outside the bottom
 * bar area: glass inside the recorded content itself must not sample it.
 */
val LocalResonaBackdrop = staticCompositionLocalOf<LayerBackdrop?> { null }

/** True when the floating bars should draw real Liquid Glass. */
val resonaLiquidActive: Boolean
    get() = ResonaGlass.liquid && ResonaGlass.liquidAvailable

/**
 * Liquid Glass surface for a floating bar: refracted, lightly blurred backdrop,
 * vibrancy, Resona's cover tint and Kyant's specular rim.
 */
@Composable
fun Modifier.resonaLiquidSurface(
    backdrop: Backdrop,
    shape: RoundedCornerShape,
    tint: Color,
): Modifier {
    val shapeBlock = remember(shape) { { shape } }
    return this.drawBackdrop(
        backdrop = backdrop,
        shape = shapeBlock,
        effects = {
            vibrancy()
            blur(ResonaLiquid.BLUR.toPx())
            lens(ResonaLiquid.LENS_HEIGHT.toPx(), ResonaLiquid.LENS_AMOUNT.toPx(), depthEffect = true, chromaticAberration = true)
        },
        highlight = { ResonaLiquid.rim },
        shadow = { ResonaLiquid.dropShadow },
        innerShadow = { ResonaLiquid.edgeShadow },
        onDrawSurface = { drawRect(tint.copy(alpha = ResonaLiquid.TINT_OPACITY)) },
    )
}

/**
 * The full player's own background (glow, gradient or blurred cover), recorded
 * so the player's and the lyrics' buttons can be Liquid Glass over it (look after
 * DrizL Music, own implementation). Null outside the open player.
 */
val LocalResonaPlayerBackdrop = staticCompositionLocalOf<LayerBackdrop?> { null }

/** Glass for the buttons and pills inside the full player and the lyrics screen. */
object ResonaPlayerGlass {
    val BLUR = 2.dp
    /** Smaller lens than the floating bars: the buttons are only 44-56 dp. */
    val LENS_HEIGHT = 12.dp
    val LENS_AMOUNT = 18.dp
    /** White wash like the old 10-15 % button fills, a bit lighter so the glass shows. */
    const val TINT_OPACITY = 0.10f
    const val TINT_OPACITY_SELECTED = 0.24f
    val shadow: Shadow = Shadow(radius = 10.dp, color = Color.Black.copy(alpha = 0.22f))
    val edgeShadow: InnerShadow = InnerShadow(radius = 6.dp, alpha = 0.4f)
}

/** True inside the open player/lyrics when Liquid Glass is on (Android 13+). */
@Composable
fun resonaPlayerGlassActive(): Boolean = LocalResonaPlayerBackdrop.current != null && resonaLiquidActive

/** Fill for a player button: transparent when the glass draws the surface, else [fallback]. */
@Composable
fun resonaPlayerGlassColor(fallback: Color): Color = if (resonaPlayerGlassActive()) Color.Transparent else fallback

/**
 * Liquid Glass surface for a button or pill in the full player or lyrics: the
 * player background refracted at the edges, chromatic fringe, rim light, soft
 * shadow and a light [tint] wash. Unchanged modifier when Liquid Glass is off.
 */
@Composable
fun Modifier.resonaPlayerGlass(
    shape: androidx.compose.ui.graphics.Shape,
    tint: Color = Color.White,
    selected: Boolean = false,
): Modifier {
    val backdrop = LocalResonaPlayerBackdrop.current ?: return this
    if (!resonaLiquidActive) return this
    val alpha = if (selected) ResonaPlayerGlass.TINT_OPACITY_SELECTED else ResonaPlayerGlass.TINT_OPACITY
    return this.drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            vibrancy()
            blur(ResonaPlayerGlass.BLUR.toPx())
            lens(ResonaPlayerGlass.LENS_HEIGHT.toPx(), ResonaPlayerGlass.LENS_AMOUNT.toPx(), depthEffect = true, chromaticAberration = true)
        },
        highlight = { ResonaLiquid.rim },
        shadow = { ResonaPlayerGlass.shadow },
        innerShadow = { ResonaPlayerGlass.edgeShadow },
        onDrawSurface = { drawRect(tint.copy(alpha = alpha)) },
    )
}
