package moe.rukamori.archivetune.resona

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import moe.rukamori.archivetune.ui.theme.ThemeSeedPalette

/**
 * Resona "Vice" theme: fixed sunset colours (pink / orange / purple) for the whole app.
 * Emil, 13.12.2026: app icon, app colours and a neon glow on the play button; layout unchanged.
 * Colours match the "Vice" app icon (ResonaIcons/svg/theme-vice.svg).
 */
object ViceTheme {
    /** App icon id that turns the theme on when chosen (Emil, 13.12.2026). */
    const val ICON_ID = "theme-vice"

    val Night = Color(0xFF2B0F4F)
    val DeepNight = Color(0xFF14062A)
    val Magenta = Color(0xFFC2187A)
    val Pink = Color(0xFFFF4FA0)
    val Orange = Color(0xFFFF6A3D)
    val Gold = Color(0xFFFFC15E)
    val SunTop = Color(0xFFFFE7A0)
    val Cyan = Color(0xFF3DE8FF)

    val seedPalette =
        ThemeSeedPalette(
            primary = Pink,
            secondary = Orange,
            tertiary = Cyan,
            neutral = Night,
        )
}

/** True while the Vice theme is active. */
val LocalViceTheme = staticCompositionLocalOf { false }

/** Pink neon glow behind a control, only while the Vice theme is on. */
fun Modifier.viceGlow(
    shape: Shape,
    elevation: Int = 18,
): Modifier =
    composed {
        if (LocalViceTheme.current) {
            shadow(
                elevation = elevation.dp,
                shape = shape,
                clip = false,
                ambientColor = ViceTheme.Pink,
                spotColor = ViceTheme.Pink,
            )
        } else {
            this
        }
    }
