/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.retro

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * A ribbed metal wheel seen from its edge. It is turned with a sideways swipe and follows the
 * finger exactly; [unitsPerWidth] says how much a swipe over its whole width changes the value.
 *
 * @param coast the wheel runs on for a moment after a quick swipe
 * @param lineColor draws a fine line above the wheel that shows where the value stands
 * @param onDetent called for every rib that passes, for a tick in the hand
 */
@Composable
fun MetalWheel(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    unitsPerWidth: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    accent: Color,
    modifier: Modifier = Modifier,
    wheelHeight: Dp = 38.dp,
    lineColor: Color? = null,
    enabled: Boolean = true,
    coast: Boolean = false,
    onDetent: () -> Unit = {},
) {
    val range by rememberUpdatedState(valueRange)
    val units by rememberUpdatedState(unitsPerWidth)
    val latestValue by rememberUpdatedState(value)
    val change by rememberUpdatedState(onValueChange)
    val finished by rememberUpdatedState(onValueChangeFinished)
    val detent by rememberUpdatedState(onDetent)
    val scope = rememberCoroutineScope()

    // While the wheel is turned it keeps its own exact value; the caller may round what it gets.
    var turned by remember { mutableStateOf<Float?>(null) }
    val coasting = remember { arrayOfNulls<Job>(1) }

    fun finish() {
        if (turned == null) return
        turned = null
        finished()
    }
    DisposableEffect(Unit) { onDispose { finish() } }

    fun turnBy(
        pixels: Float,
        width: Float,
        pitch: Float,
    ): Boolean {
        val before = turned ?: return false
        val perPixel = units / width
        val after = (before + pixels * perPixel).coerceIn(range.start, range.endInclusive)
        if (after == before) return false
        turned = after
        if (floor(before / perPixel / pitch) != floor(after / perPixel / pitch)) detent()
        change(after)
        return true
    }

    val lineSpace = if (lineColor != null) LineSpace else 0.dp
    Canvas(
        modifier
            .fillMaxWidth()
            .height(wheelHeight + lineSpace)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(value, valueRange)
                if (enabled) {
                    setProgress { target ->
                        change(target.coerceIn(range.start, range.endInclusive))
                        finished()
                        true
                    }
                } else {
                    disabled()
                }
            }.pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val pitch = RibPitch.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // Touching a wheel that still runs stops it.
                    coasting[0]?.cancel()
                    coasting[0] = null
                    val width = size.width.toFloat().coerceAtLeast(1f)
                    val velocity = VelocityTracker()
                    velocity.addPosition(down.uptimeMillis, down.position)
                    var coasts = false
                    try {
                        val start =
                            awaitHorizontalTouchSlopOrCancellation(down.id) { move, _ -> move.consume() }
                                ?: return@awaitEachGesture
                        if (turned == null) turned = latestValue
                        val released =
                            horizontalDrag(start.id) { move ->
                                velocity.addPosition(move.uptimeMillis, move.position)
                                turnBy(move.position.x - move.previousPosition.x, width, pitch)
                                move.consume()
                            }
                        val speed = velocity.calculateVelocity().x
                        if (coast && released && kotlin.math.abs(speed) > COAST_FROM * density) {
                            coasts = true
                            coasting[0] =
                                scope.launch {
                                    var last = 0f
                                    AnimationState(0f, speed).animateDecay(exponentialDecay(frictionMultiplier = 1.6f)) {
                                        val step = this.value - last
                                        last = this.value
                                        if (step != 0f && !turnBy(step, width, pitch)) cancelAnimation()
                                    }
                                    coasting[0] = null
                                    finish()
                                }
                        }
                    } finally {
                        if (!coasts) finish()
                    }
                }
            },
    ) {
        val shown = (turned ?: value).coerceIn(valueRange.start, valueRange.endInclusive)
        if (lineColor != null) {
            val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
            drawPlaceLine((shown - valueRange.start) / span, lineColor)
        }
        drawWheel(
            top = lineSpace.toPx(),
            travel = shown.toDouble() / unitsPerWidth * size.width,
            accent = accent,
            alpha = if (enabled) 1f else 0.45f,
        )
    }
}

private val RibPitch = 9.dp
private val LineSpace = 11.dp
private const val COAST_FROM = 180f

private fun DrawScope.drawPlaceLine(
    share: Float,
    color: Color,
) {
    val thickness = 3.dp.toPx()
    val round = CornerRadius(thickness / 2f)
    drawRoundRect(color.copy(alpha = 0.24f), Offset.Zero, Size(size.width, thickness), round)
    drawRoundRect(color, Offset.Zero, Size((size.width * share).coerceAtLeast(thickness), thickness), round)
}

/** [travel] is how far the surface of the wheel has moved, in pixels at its middle. */
private fun DrawScope.drawWheel(
    top: Float,
    travel: Double,
    accent: Color,
    alpha: Float,
) {
    val width = size.width
    val height = size.height - top
    val round = CornerRadius(height * 0.26f)

    // The slot in which the wheel sits.
    drawRoundRect(Color(0xFF101114), Offset(0f, top), Size(width, height), round, alpha = 0.85f * alpha)
    val inset = 2.5.dp.toPx()
    val body = Size(width - 2f * inset, height - 2f * inset)
    val at = Offset(inset, top + inset)
    val bodyRound = CornerRadius(height * 0.2f)
    drawRoundRect(
        Brush.verticalGradient(
            0f to Color(0xFF6E7178),
            0.22f to Color(0xFFD6D8DD),
            0.42f to Color(0xFFF7F8FA),
            0.62f to Color(0xFFB9BCC3),
            1f to Color(0xFF5B5E65),
            startY = at.y,
            endY = at.y + body.height,
        ),
        at,
        body,
        bodyRound,
        alpha = alpha,
    )

    // Ribs on a cylinder: they crowd together and fade towards both ends.
    val radius = body.width / 2f
    val middle = at.x + radius
    val pitch = RibPitch.toPx()
    val quarter = radius * (PI / 2).toFloat()
    val shift = (travel % pitch).toFloat()
    val firstRib = (travel / pitch).toLong()
    val count = ceil(quarter / pitch).toInt()
    val ribTop = at.y + body.height * 0.1f
    val ribHeight = body.height * 0.8f
    clipRect(at.x, at.y, at.x + body.width, at.y + body.height) {
        for (rib in -count..count) {
            val turn = (rib * pitch + shift) / radius
            if (turn <= -PI / 2 || turn >= PI / 2) continue
            val facing = cos(turn)
            val x = middle + radius * sin(turn)
            val thick = (2.4.dp.toPx() * facing).coerceAtLeast(0.5f)
            val marked = Math.floorMod(firstRib - rib, MARK_EVERY) == 0L
            val colour = if (marked) accent else Color(0xFF3C3F46)
            drawRect(colour, Offset(x - thick / 2f, ribTop), Size(thick, ribHeight), alpha = (if (marked) 0.95f else 0.62f) * facing * alpha)
            drawRect(
                Color.White,
                Offset(x + thick / 2f, ribTop),
                Size(thick * 0.5f, ribHeight),
                alpha = 0.55f * facing * alpha,
            )
        }
    }
    // The wheel curves away at both ends.
    drawRoundRect(
        Brush.horizontalGradient(
            0f to Color.Black.copy(alpha = 0.72f),
            0.16f to Color.Black.copy(alpha = 0.22f),
            0.34f to Color.Transparent,
            0.66f to Color.Transparent,
            0.84f to Color.Black.copy(alpha = 0.22f),
            1f to Color.Black.copy(alpha = 0.72f),
        ),
        at,
        body,
        bodyRound,
        alpha = alpha,
    )
    drawRoundRect(Color.White.copy(alpha = 0.18f * alpha), Offset(0f, top), Size(width, height), round, style = Stroke(1.dp.toPx()))
}

/** Every eighth rib carries the accent colour, so that even a slow turn can be seen. */
private const val MARK_EVERY = 8L
