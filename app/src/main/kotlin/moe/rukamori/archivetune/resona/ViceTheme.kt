package moe.rukamori.archivetune.resona

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.theme.ThemeSeedPalette
import kotlin.math.cos
import kotlin.math.sin

/**
 * Resona "Vice" theme: a home-made Miami-sunset look (pink / orange / purple,
 * palms, neon). All artwork is drawn in code; no third-party game art, logos or fonts.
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

    /** Retro headline font (Righteous, SIL Open Font License, see LICENSES/Righteous-OFL.txt). */
    val HeadlineFont = FontFamily(Font(R.font.righteous))
}

/** True while the Vice theme is active. */
val LocalViceTheme = staticCompositionLocalOf { false }

fun TextStyle.withViceHeadline(): TextStyle = copy(fontFamily = ViceTheme.HeadlineFont)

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

/**
 * Player background: sunset sky, striped sun on the horizon, dark sea with
 * neon reflections and palm silhouettes left and right. The lower half stays dark
 * so the white player controls keep their contrast. The reflections drift slowly
 * while music plays and stand still otherwise.
 */
@Composable
fun ViceSunsetBackground(
    isPlaying: Boolean,
    modifier: Modifier = Modifier.fillMaxSize(),
) {
    val phase: State<Float> =
        if (isPlaying) {
            rememberInfiniteTransition(label = "vice").animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(6000, easing = LinearEasing), RepeatMode.Restart),
                label = "vicePhase",
            )
        } else {
            remember { mutableFloatStateOf(0f) }
        }
    Canvas(modifier = modifier) {
        drawViceSunset(phase.value)
    }
}

private fun DrawScope.drawViceSunset(phase: Float) {
    val w = size.width
    val h = size.height
    val horizon = h * 0.52f

    // Sky
    drawRect(
        brush =
            Brush.verticalGradient(
                0f to ViceTheme.DeepNight,
                0.35f to ViceTheme.Night,
                0.70f to ViceTheme.Magenta,
                0.90f to ViceTheme.Orange,
                1f to ViceTheme.Gold,
                startY = 0f,
                endY = horizon,
            ),
        size = Size(w, horizon),
    )

    // A few stars in the upper sky
    val starColor = Color.White.copy(alpha = 0.55f)
    val stars = floatArrayOf(0.12f, 0.08f, 0.31f, 0.15f, 0.47f, 0.05f, 0.66f, 0.12f, 0.83f, 0.07f, 0.91f, 0.19f, 0.22f, 0.22f, 0.58f, 0.24f)
    for (i in stars.indices step 2) {
        drawCircle(starColor, radius = 1.6.dp.toPx(), center = Offset(w * stars[i], h * stars[i + 1]))
    }

    // Sun: glow, disc with gradient, horizontal cut-outs in the lower half
    val sunR = minOf(w, h) * 0.30f
    val sunC = Offset(w * 0.5f, horizon - sunR * 0.35f)
    drawCircle(
        brush = Brush.radialGradient(listOf(ViceTheme.Pink.copy(alpha = 0.55f), Color.Transparent), center = sunC, radius = sunR * 1.9f),
        radius = sunR * 1.9f,
        center = sunC,
    )
    drawCircle(
        brush = Brush.verticalGradient(listOf(ViceTheme.SunTop, ViceTheme.Pink), startY = sunC.y - sunR, endY = sunC.y + sunR),
        radius = sunR,
        center = sunC,
    )
    val bandCount = 6
    for (i in 0 until bandCount) {
        val t = i / bandCount.toFloat()
        val y = sunC.y + sunR * (0.05f + t * 0.95f)
        val bandH = sunR * (0.025f + t * 0.06f)
        drawRect(
            color = ViceTheme.Orange,
            topLeft = Offset(sunC.x - sunR, y),
            size = Size(sunR * 2f, bandH),
        )
    }

    // Sea
    drawRect(
        brush =
            Brush.verticalGradient(
                0f to ViceTheme.Magenta.copy(alpha = 0.9f),
                0.12f to ViceTheme.Night,
                1f to ViceTheme.DeepNight,
                startY = horizon,
                endY = h,
            ),
        topLeft = Offset(0f, horizon),
        size = Size(w, h - horizon),
    )
    // Sun reflection: shimmering neon dashes below the sun
    for (i in 0 until 9) {
        val t = i / 9f
        val y = horizon + (h - horizon) * (0.03f + t * t * 0.55f)
        val half = sunR * (0.9f - t * 0.55f) * (0.85f + 0.15f * sin((phase * 2f + t) * 6.2832f))
        val alpha = (0.75f - t * 0.65f).coerceAtLeast(0.08f)
        drawLine(
            color = if (i % 2 == 0) ViceTheme.Pink.copy(alpha = alpha) else ViceTheme.Gold.copy(alpha = alpha),
            start = Offset(sunC.x - half, y),
            end = Offset(sunC.x + half, y),
            strokeWidth = (2f + 3f * (1f - t)).dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
    // Neon horizon line
    drawLine(ViceTheme.Pink.copy(alpha = 0.9f), Offset(0f, horizon), Offset(w, horizon), strokeWidth = 1.5.dp.toPx())

    // Palms
    val palmColor = Color(0xFF0B0418)
    val palmUnit = minOf(w, h * 0.6f)
    drawPalm(base = Offset(w * 0.10f, horizon + palmUnit * 0.22f), height = palmUnit * 0.78f, lean = -0.10f, color = palmColor, sway = phase)
    drawPalm(base = Offset(w * 0.24f, horizon + palmUnit * 0.28f), height = palmUnit * 0.52f, lean = 0.06f, color = palmColor, sway = phase + 0.3f)
    drawPalm(base = Offset(w * 0.90f, horizon + palmUnit * 0.24f), height = palmUnit * 0.70f, lean = 0.12f, color = palmColor, sway = phase + 0.6f)

    // Ground strip under the palms + soft darkening at the bottom for the controls
    drawRect(
        brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)), startY = h * 0.6f, endY = h),
        topLeft = Offset(0f, h * 0.6f),
        size = Size(w, h * 0.4f),
    )
}

private fun DrawScope.drawPalm(
    base: Offset,
    height: Float,
    lean: Float,
    color: Color,
    sway: Float,
) {
    val top = Offset(base.x + height * lean, base.y - height)
    val ctrl = Offset(base.x + height * lean * 0.2f, base.y - height * 0.55f)
    val trunk =
        Path().apply {
            moveTo(base.x, base.y)
            quadraticTo(ctrl.x, ctrl.y, top.x, top.y)
        }
    drawPath(trunk, color, style = Stroke(width = height * 0.03f, cap = StrokeCap.Round))

    val swayDeg = 2.5f * sin(sway * 6.2832f)
    val frondLen = height * 0.42f
    val angles = floatArrayOf(-170f, -140f, -110f, -75f, -45f, -15f, 10f)
    rotate(swayDeg, pivot = top) {
        for (a in angles) {
            val rad = Math.toRadians(a.toDouble())
            val dir = Offset(cos(rad).toFloat(), sin(rad).toFloat())
            val tip = Offset(top.x + dir.x * frondLen, top.y + dir.y * frondLen * 0.55f + frondLen * 0.35f)
            val mid = Offset(top.x + dir.x * frondLen * 0.55f, top.y + dir.y * frondLen * 0.55f - frondLen * 0.08f)
            val normal = Offset(-dir.y, dir.x) * (frondLen * 0.09f)
            val leaf =
                Path().apply {
                    moveTo(top.x, top.y)
                    quadraticTo(mid.x + normal.x, mid.y + normal.y, tip.x, tip.y)
                    quadraticTo(mid.x - normal.x, mid.y - normal.y, top.x, top.y)
                    close()
                }
            drawPath(leaf, color)
        }
        drawCircle(color, radius = height * 0.035f, center = top)
    }
}
