/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.retro

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * A record player seen from above. The moving values are lambdas that are only read while
 * drawing, so a turning record never recomposes anything.
 *
 * @param progress how much of the song has been played, 0..1; the tonearm points there
 * @param lift 0 = needle in the groove, 1 = arm raised
 * @param label the cover on the middle of the record
 * @param labelModifier for the place of the label, which does not turn
 */
@Composable
fun Turntable(
    progress: () -> Float,
    recordAngle: () -> Float,
    lift: () -> Float,
    accent: Color,
    gestureKey: Any?,
    onArmGrab: () -> Unit,
    onArmDrag: (Float) -> Unit,
    onArmRelease: () -> Unit,
    modifier: Modifier = Modifier,
    armEnabled: Boolean = true,
    labelModifier: Modifier = Modifier,
    label: @Composable BoxScope.() -> Unit,
) {
    val currentProgress by rememberUpdatedState(progress)
    val grab by rememberUpdatedState(onArmGrab)
    val drag by rememberUpdatedState(onArmDrag)
    val release by rememberUpdatedState(onArmRelease)

    BoxWithConstraints(
        modifier =
            modifier.pointerInput(gestureKey, armEnabled) {
                if (!armEnabled) return@pointerInput
                val reach = 30.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(pass = PointerEventPass.Initial)
                    val side = size.width.toFloat()
                    val armAngle = ToneArm.angleFor(currentProgress())
                    val x = down.position.x / side
                    val y = down.position.y / side
                    if (ToneArm.distanceToArm(x, y, armAngle) * side > reach) return@awaitEachGesture
                    // Right at the pivot a finger has no useful direction.
                    if (hypot(x - ToneArm.PIVOT_X, y - ToneArm.PIVOT_Y) < 0.1f) return@awaitEachGesture
                    val grabbedAt = ToneArm.angleOf(x, y)
                    val offset = grabbedAt - armAngle
                    down.consume()
                    var moved = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            if (!moved) {
                                if ((change.position - down.position).getDistance() < viewConfiguration.touchSlop) continue
                                moved = true
                                grab()
                            }
                            val angle = ToneArm.angleOf(change.position.x / side, change.position.y / side)
                            drag(ToneArm.progressFor(angle - offset))
                        }
                    } finally {
                        if (moved) release()
                    }
                }
            },
    ) {
        val side = maxWidth
        // Each part has a layer of its own, so the still ones are not drawn again for every frame.
        Box(Modifier.fillMaxSize().graphicsLayer().drawWithCache { onDrawBehind { drawDeck(accent) } })

        Box(
            Modifier
                .offset(side * (ToneArm.DISC_X - ToneArm.DISC_RADIUS), side * (ToneArm.DISC_Y - ToneArm.DISC_RADIUS))
                .size(side * ToneArm.DISC_RADIUS * 2f),
        ) {
            Canvas(Modifier.fillMaxSize().graphicsLayer()) { drawRecord() }
            // Two fine marks in the vinyl make the turning visible even with a plain cover.
            Canvas(Modifier.fillMaxSize().graphicsLayer { rotationZ = recordAngle() }) { drawRecordMarks() }
            val labelSize = side * ToneArm.LABEL_RADIUS * 2f
            Box(
                Modifier
                    .offset(side * (ToneArm.DISC_RADIUS - ToneArm.LABEL_RADIUS), side * (ToneArm.DISC_RADIUS - ToneArm.LABEL_RADIUS))
                    .size(labelSize)
                    .then(labelModifier),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { rotationZ = recordAngle() }
                        .clip(CircleShape),
                    content = label,
                )
            }
            Canvas(Modifier.fillMaxSize().graphicsLayer()) { drawSpindle() }
        }

        Canvas(Modifier.fillMaxSize().graphicsLayer()) { drawArm(ToneArm.angleFor(progress()), lift(), accent) }
    }
}

private val DeckTop = Color(0xFF34343A)
private val DeckBottom = Color(0xFF17171A)
private val Steel = Color(0xFFD9DBE0)
private val SteelDark = Color(0xFF7C7F87)

private fun DrawScope.drawDeck(accent: Color) {
    val side = size.width
    val corner = CornerRadius(side * 0.055f)
    drawRoundRect(
        Brush.linearGradient(
            listOf(lerp(DeckTop, accent, 0.16f), lerp(DeckBottom, accent, 0.07f)),
            start = Offset.Zero,
            end = Offset(side * 0.7f, side),
        ),
        cornerRadius = corner,
    )
    val rim = side * 0.004f
    drawRoundRect(
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.04f))),
        topLeft = Offset(rim / 2f, rim / 2f),
        size = Size(side - rim, side - rim),
        cornerRadius = corner,
        style = Stroke(rim),
    )

    // Platter with the strobe dots on its edge.
    val centre = Offset(side * ToneArm.DISC_X, side * ToneArm.DISC_Y)
    val platter = side * (ToneArm.DISC_RADIUS + 0.014f)
    drawCircle(
        Brush.radialGradient(
            0.9f to Color.Black.copy(alpha = 0.55f),
            1f to Color.Transparent,
            center = centre + Offset(0f, side * 0.012f),
            radius = platter * 1.07f,
        ),
        radius = platter * 1.07f,
        center = centre + Offset(0f, side * 0.012f),
    )
    drawCircle(
        Brush.sweepGradient(
            listOf(Steel, SteelDark, Steel, SteelDark, Steel, SteelDark, Steel),
            center = centre,
        ),
        radius = platter,
        center = centre,
    )

    // Start/stop lamp and the speed knob, bottom right.
    val knob = Offset(side * 0.915f, side * 0.905f)
    drawCircle(Color.Black.copy(alpha = 0.4f), side * 0.043f, knob + Offset(0f, side * 0.006f))
    drawCircle(Brush.verticalGradient(listOf(Steel, SteelDark), knob.y - side * 0.04f, knob.y + side * 0.04f), side * 0.038f, knob)
    drawCircle(Brush.verticalGradient(listOf(SteelDark, Steel), knob.y - side * 0.03f, knob.y + side * 0.03f), side * 0.029f, knob)
    drawCircle(accent, side * 0.008f, Offset(side * 0.082f, side * 0.918f))
    drawCircle(accent.copy(alpha = 0.25f), side * 0.018f, Offset(side * 0.082f, side * 0.918f))
}

private fun DrawScope.drawRecord() {
    val radius = size.width / 2f
    drawCircle(Color(0xFF0C0C0E), radius)
    // Grooves, with the smooth gaps between the songs of a side.
    val inner = ToneArm.LABEL_RADIUS / ToneArm.DISC_RADIUS
    val rings = 30
    repeat(rings) { ring ->
        val share = ring / (rings - 1f)
        val gap = ring % 9 == 8
        drawCircle(
            Color.White.copy(alpha = if (gap) 0.11f else 0.045f),
            radius * (inner + 0.035f + (0.975f - inner - 0.035f) * share),
            style = Stroke(radius * if (gap) 0.006f else 0.004f),
        )
    }
    // The light stays where it is while the record turns.
    drawCircle(
        Brush.sweepGradient(
            0.00f to Color.Transparent,
            0.06f to Color.Transparent,
            0.125f to Color.White.copy(alpha = 0.20f),
            0.19f to Color.Transparent,
            0.56f to Color.Transparent,
            0.625f to Color.White.copy(alpha = 0.24f),
            0.69f to Color.Transparent,
            1f to Color.Transparent,
        ),
        radius * 0.985f,
    )
    drawCircle(Color.White.copy(alpha = 0.10f), radius * 0.99f, style = Stroke(radius * 0.008f))
}

private fun DrawScope.drawRecordMarks() {
    val radius = size.width / 2f
    val stroke = Stroke(radius * 0.008f, cap = StrokeCap.Round)
    for ((share, start) in listOf(0.72f to 20f, 0.86f to 195f)) {
        val r = radius * share
        drawArc(
            Color.White.copy(alpha = 0.16f),
            startAngle = start,
            sweepAngle = 34f,
            useCenter = false,
            topLeft = Offset(radius - r, radius - r),
            size = Size(r * 2f, r * 2f),
            style = stroke,
        )
    }
}

private fun DrawScope.drawSpindle() {
    val radius = size.width / 2f
    drawCircle(Color.Black.copy(alpha = 0.35f), radius * ToneArm.LABEL_RADIUS / ToneArm.DISC_RADIUS, style = Stroke(radius * 0.01f))
    drawCircle(Color.Black.copy(alpha = 0.45f), radius * 0.036f, center + Offset(0f, radius * 0.008f))
    drawCircle(Brush.verticalGradient(listOf(Color.White, SteelDark), center.y - radius * 0.03f, center.y + radius * 0.03f), radius * 0.027f)
}

private fun DrawScope.drawArm(
    angle: Float,
    lift: Float,
    accent: Color,
) {
    val side = size.width
    val pivot = Offset(side * ToneArm.PIVOT_X, side * ToneArm.PIVOT_Y)

    // Base of the arm.
    drawCircle(Color.Black.copy(alpha = 0.35f), side * 0.078f, pivot + Offset(0f, side * 0.008f))
    drawCircle(Brush.verticalGradient(listOf(Color(0xFF55575E), Color(0xFF26272B)), pivot.y - side * 0.07f, pivot.y + side * 0.07f), side * 0.072f, pivot)

    // The shadow moves away from the arm when the needle is raised.
    val shadow = side * (0.010f + 0.022f * lift)
    translate(shadow * 0.5f, shadow) { armShape(pivot, angle, side, Color.Black.copy(alpha = 0.38f - 0.14f * lift), accent) }
    val raised = 1f + 0.012f * lift
    armShape(pivot, angle, side * raised, null, accent)

    drawCircle(Brush.verticalGradient(listOf(Steel, SteelDark), pivot.y - side * 0.04f, pivot.y + side * 0.04f), side * 0.038f, pivot)
    drawCircle(Color(0xFF3A3B40), side * 0.014f, pivot)
}

/** The arm drawn to the right of the pivot and turned to [angle]; [flat] paints it in one colour (shadow). */
private fun DrawScope.armShape(
    pivot: Offset,
    angle: Float,
    side: Float,
    flat: Color?,
    accent: Color,
) = rotate(angle, pivot) {
    val length = side * ToneArm.LENGTH
    val tube = side * 0.0165f
    val metal =
        flat?.let { Brush.verticalGradient(listOf(it, it)) }
            ?: Brush.verticalGradient(
                listOf(SteelDark, Color.White, SteelDark),
                startY = pivot.y - tube / 2f,
                endY = pivot.y + tube / 2f,
            )
    // Tube.
    drawLine(metal, pivot - Offset(side * 0.07f, 0f), pivot + Offset(length * 0.86f, 0f), tube, StrokeCap.Round)
    // Counterweight.
    val weight = Size(side * 0.055f, side * 0.062f)
    val weightAt = pivot + Offset(-side * 0.115f, -weight.height / 2f)
    drawRoundRect(
        flat?.let { Brush.verticalGradient(listOf(it, it)) }
            ?: Brush.verticalGradient(
                listOf(Color(0xFF2A2B2F), Color(0xFF8E9199), Color(0xFF2A2B2F)),
                weightAt.y,
                weightAt.y + weight.height,
            ),
        weightAt,
        weight,
        CornerRadius(side * 0.008f),
    )
    // Head with the needle, slightly turned in like a real one.
    val neck = pivot + Offset(length * 0.84f, 0f)
    rotate(HEAD_TURN, neck) {
        val head = Size(length * 0.17f, side * 0.042f)
        val at = neck + Offset(-side * 0.004f, -head.height / 2f)
        drawRoundRect(flat ?: Color(0xFF202125), at, head, CornerRadius(side * 0.008f))
        if (flat == null) {
            drawRoundRect(
                accent,
                at + Offset(head.width * 0.62f, 0f),
                Size(head.width * 0.16f, head.height),
            )
            drawLine(
                Steel,
                at + Offset(head.width * 0.5f, head.height),
                at + Offset(head.width * 0.7f, head.height * 1.5f),
                side * 0.006f,
                StrokeCap.Round,
            )
        }
    }
}

private const val HEAD_TURN = 18f

/** Where the needle stands on the deck, for tests and pictures. */
internal fun needleAt(progress: Float): Offset {
    val angle = Math.toRadians(ToneArm.angleFor(progress).toDouble())
    return Offset(
        ToneArm.PIVOT_X + ToneArm.LENGTH * cos(angle).toFloat(),
        ToneArm.PIVOT_Y + ToneArm.LENGTH * sin(angle).toFloat(),
    )
}
