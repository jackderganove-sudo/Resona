/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.retro

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import kotlin.math.cos
import kotlin.math.sin

/** Sizes on a square stage with side 1: the cover stands behind, the cassette in front of it. */
object CassetteLayout {
    const val COVER = 0.64f
    const val TOP = 0.365f
    const val HEIGHT = 0.635f
    const val LABEL_LEFT = 0.05f
    const val LABEL_TOP = 0.04f
    const val LABEL_HEIGHT = 0.145f
}

/**
 * A see-through cassette in front of the cover. The tape wanders from the left to the right reel
 * as the song goes on. [progress] is only read while drawing.
 */
@Composable
fun Cassette(
    progress: () -> Float,
    durationMs: Long,
    title: String,
    artist: String,
    accent: Color,
    secondAccent: Color,
    modifier: Modifier = Modifier,
    cover: @Composable BoxScope.() -> Unit,
) {
    BoxWithConstraints(modifier) {
        val side = maxWidth
        Box(
            Modifier
                .offset(x = side * ((1f - CassetteLayout.COVER) / 2f))
                .size(side * CassetteLayout.COVER),
            content = cover,
        )
        Box(Modifier.offset(y = side * CassetteLayout.TOP).size(side, side * CassetteLayout.HEIGHT)) {
            // The moving tape has a layer of its own, so shell and glass are not drawn again for every frame.
            Box(Modifier.fillMaxSize().graphicsLayer().drawWithCache { onDrawBehind { drawShell(accent, secondAccent) } })
            Canvas(Modifier.fillMaxSize().graphicsLayer()) { drawTape(progress(), durationMs) }
            Box(Modifier.fillMaxSize().graphicsLayer().drawWithCache { onDrawBehind { drawGlass() } })
            // The writing on the sticker scales with the cassette, not with the system font size.
            val unit = with(LocalDensity.current) { (side * 0.01f).toSp() }
            Column(
                Modifier
                    .offset(side * (CassetteLayout.LABEL_LEFT + 0.105f), side * (CassetteLayout.LABEL_TOP + 0.012f))
                    .size(side * 0.74f, side * 0.1f),
            ) {
                BasicText(
                    title,
                    style =
                        TextStyle(
                            color = Ink,
                            fontFamily = FontFamily.Cursive,
                            fontWeight = FontWeight.Bold,
                            fontSize = unit * 4.6f,
                            lineHeight = unit * 5.4f,
                        ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                BasicText(
                    artist,
                    style =
                        TextStyle(
                            color = Ink.copy(alpha = 0.75f),
                            fontFamily = FontFamily.Cursive,
                            fontSize = unit * 3.5f,
                            lineHeight = unit * 4.2f,
                        ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicText(
                "A",
                style =
                    TextStyle(
                        color = Ink,
                        fontWeight = FontWeight.Black,
                        fontSize = unit * 6f,
                        lineHeight = unit * 7f,
                    ),
                modifier = Modifier.offset(side * (CassetteLayout.LABEL_LEFT + 0.03f), side * (CassetteLayout.LABEL_TOP + 0.014f)),
            )
        }
    }
}

private val Ink = Color(0xFF23252E)
private val Paper = Color(0xFFF6F1E4)
private val Plastic = Color(0xFF1D1E24)
private val TapeBrown = Color(0xFF4A3128)
private val TapeBand = Color(0xFF9A6B54)

private const val LEFT_REEL = 0.305f
private const val RIGHT_REEL = 0.695f
private const val REEL_Y = 0.362f

private fun DrawScope.drawShell(
    accent: Color,
    secondAccent: Color,
) {
    val w = size.width
    val h = size.height
    val corner = CornerRadius(w * 0.032f)
    drawRoundRect(Color.Black.copy(alpha = 0.28f), Offset(0f, w * 0.008f), size, corner)
    drawRoundRect(
        Brush.linearGradient(
            listOf(lerp(Plastic, accent, 0.22f).copy(alpha = 0.93f), lerp(Plastic, secondAccent, 0.12f).copy(alpha = 0.96f)),
            Offset.Zero,
            Offset(w, h),
        ),
        cornerRadius = corner,
    )

    // Sticker with two colour stripes.
    val label = Offset(w * CassetteLayout.LABEL_LEFT, w * CassetteLayout.LABEL_TOP)
    val labelSize = Size(w * (1f - 2f * CassetteLayout.LABEL_LEFT), w * CassetteLayout.LABEL_HEIGHT)
    drawRoundRect(Paper, label, labelSize, CornerRadius(w * 0.014f))
    drawRect(accent, label + Offset(0f, labelSize.height * 0.76f), Size(labelSize.width, labelSize.height * 0.09f))
    drawRect(secondAccent, label + Offset(0f, labelSize.height * 0.87f), Size(labelSize.width, labelSize.height * 0.06f))

    // The thicker part at the bottom with the holes for the heads.
    val foot =
        Path().apply {
            moveTo(w * 0.20f, h)
            lineTo(w * 0.225f, h - w * 0.085f)
            lineTo(w * 0.775f, h - w * 0.085f)
            lineTo(w * 0.80f, h)
            close()
        }
    drawPath(foot, Color.Black.copy(alpha = 0.28f))
    drawPath(foot, Color.White.copy(alpha = 0.14f), style = Stroke(w * 0.0025f))
    for (x in listOf(0.31f, 0.69f)) drawCircle(Color.Black.copy(alpha = 0.6f), w * 0.014f, Offset(w * x, h - w * 0.036f))
    for (x in listOf(0.42f, 0.58f)) {
        drawRoundRect(
            Color.Black.copy(alpha = 0.6f),
            Offset(w * x - w * 0.012f, h - w * 0.048f),
            Size(w * 0.024f, w * 0.024f),
            CornerRadius(w * 0.005f),
        )
    }
}

private fun DrawScope.drawTape(
    progress: Float,
    durationMs: Long,
) {
    val w = size.width
    val h = size.height
    val left = Offset(w * LEFT_REEL, w * REEL_Y)
    val right = Offset(w * RIGHT_REEL, w * REEL_Y)
    val supply = w * CassetteTape.supplyRadius(progress)
    val takeUp = w * CassetteTape.takeUpRadius(progress)

    // The tape runs over two rollers along the bottom edge.
    val rollerLeft = Offset(w * 0.085f, h - w * 0.05f)
    val rollerRight = Offset(w * 0.915f, h - w * 0.05f)
    val band = w * 0.0055f
    drawLine(TapeBand, left + Offset(-supply, 0f), rollerLeft + Offset(-w * 0.014f, 0f), band, StrokeCap.Round)
    drawLine(TapeBand, rollerLeft + Offset(0f, w * 0.016f), rollerRight + Offset(0f, w * 0.016f), band, StrokeCap.Round)
    drawLine(TapeBand, rollerRight + Offset(w * 0.014f, 0f), right + Offset(takeUp, 0f), band, StrokeCap.Round)
    for (roller in listOf(rollerLeft, rollerRight)) {
        drawCircle(Color(0xFFCFD2D8), w * 0.016f, roller)
        drawCircle(Color(0xFF6B6E76), w * 0.006f, roller)
    }

    // Seen from the front both reels turn counterclockwise.
    reel(left, supply, -CassetteTape.supplyAngle(progress, durationMs))
    reel(right, takeUp, -CassetteTape.takeUpAngle(progress, durationMs))
}

private fun DrawScope.reel(
    centre: Offset,
    radius: Float,
    angle: Float,
) {
    val w = size.width
    drawCircle(
        Brush.radialGradient(listOf(Color(0xFF6A483A), TapeBrown, Color(0xFF35221B)), centre, radius),
        radius,
        centre,
    )
    val hub = w * CassetteTape.HUB_RADIUS
    var ring = hub + w * 0.012f
    while (ring < radius) {
        drawCircle(Color.Black.copy(alpha = 0.16f), ring, centre, style = Stroke(w * 0.0018f))
        ring += w * 0.012f
    }
    drawCircle(Color(0xFFF2F2F0), hub, centre)
    drawCircle(Color(0xFF15161A), hub * 0.62f, centre)
    rotate(angle, centre) {
        repeat(6) { tooth ->
            val a = Math.toRadians(tooth * 60.0)
            val direction = Offset(cos(a).toFloat(), sin(a).toFloat())
            drawLine(Color(0xFFF2F2F0), centre + direction * (hub * 0.66f), centre + direction * (hub * 0.40f), hub * 0.16f)
        }
        // A coloured mark shows the turning of the white ring.
        drawCircle(Color(0xFF9A9CA3), hub * 0.085f, centre + Offset(hub * 0.81f, 0f))
    }
}

/** Light edges, screws and the reflection, all above the tape. */
private fun DrawScope.drawGlass() {
    val w = size.width
    val h = size.height
    val rim = w * 0.004f
    drawRoundRect(
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.08f))),
        Offset(rim / 2f, rim / 2f),
        Size(w - rim, h - rim),
        CornerRadius(w * 0.032f),
        style = Stroke(rim),
    )
    val pane = Offset(w * 0.115f, w * 0.198f)
    val paneSize = Size(w * 0.77f, w * 0.326f)
    drawRoundRect(
        Brush.linearGradient(
            0f to Color.White.copy(alpha = 0.16f),
            0.32f to Color.White.copy(alpha = 0.03f),
            0.33f to Color.Transparent,
            1f to Color.White.copy(alpha = 0.05f),
            start = pane,
            end = pane + Offset(paneSize.width, paneSize.height),
        ),
        pane,
        paneSize,
        CornerRadius(w * 0.03f),
    )
    drawRoundRect(Color.White.copy(alpha = 0.16f), pane, paneSize, CornerRadius(w * 0.03f), style = Stroke(w * 0.0025f))
    val inset = w * 0.024f
    for (at in listOf(Offset(inset, inset), Offset(w - inset, inset), Offset(inset, h - inset), Offset(w - inset, h - inset))) {
        drawCircle(Color(0xFF9DA0A8), w * 0.011f, at)
        drawLine(Color(0xFF3B3D43), at - Offset(w * 0.006f, w * 0.006f), at + Offset(w * 0.006f, w * 0.006f), w * 0.003f)
    }
}
