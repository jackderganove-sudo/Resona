/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.liquid

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.drawBackdrop
import moe.rukamori.archivetune.resona.resonaGlassEdge

/** Opacities of the glass surfaces inside a blurred sheet (the queue). */
object ResonaSheetGlass {
    /** Plain list rows: only a veil, without rim. */
    const val ROW_OPACITY = 0.42f
    /** The playing song keeps its highlight colour, see-through. */
    const val CURRENT_OPACITY = 0.6f
    /** Unchecked buttons: a white wash like the player's glass buttons. */
    const val BUTTON_OPACITY = 0.12f
    /** Chips carry small text, so a thinner wash. */
    const val CHIP_OPACITY = 0.08f
    /** Checked buttons stay nearly solid, their icon is made for the solid colour. */
    const val CHECKED_OPACITY = 0.88f
}

/** True inside a sheet whose window blurs the app behind it, so its content may be see-through. */
val LocalResonaSheetGlass = staticCompositionLocalOf { false }

/**
 * Glass surface inside a sheet. The window already blurs everything behind the
 * sheet, and a sheet can't record another window, so there is nothing to refract:
 * Liquid Glass adds its specular rim, inner edge and shadow, Frosted the quiet edge.
 */
@Composable
fun Modifier.resonaSheetGlass(shape: Shape, tint: Color): Modifier {
    // Read while drawing: the backdrop doesn't redraw for a new lambda, so the colour of
    // the previous cover stayed after a song change.
    val currentTint by rememberUpdatedState(tint)
    return if (resonaLiquidActive) {
        drawBackdrop(
            backdrop = emptyBackdrop(),
            shape = { shape },
            effects = {},
            highlight = { ResonaLiquid.rim },
            shadow = { ResonaPlayerGlass.shadow },
            innerShadow = { ResonaPlayerGlass.edgeShadow },
            onDrawSurface = { drawRect(currentTint) },
        )
    } else {
        background(tint, shape).border(resonaGlassEdge(), shape)
    }
}
