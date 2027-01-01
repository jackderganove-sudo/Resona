/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.retro

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Geometry of the turntable on a square deck with side 1 (x to the right, y down).
 * Angles are in degrees, measured from the pivot: 0 = right, 90 = down.
 */
object ToneArm {
    const val DISC_X = 0.425f
    const val DISC_Y = 0.525f
    const val DISC_RADIUS = 0.405f
    const val LABEL_RADIUS = 0.185f
    const val PIVOT_X = 0.885f
    const val PIVOT_Y = 0.165f
    const val LENGTH = 0.5f

    /** The needle travels from the outer to the inner groove. */
    const val OUTER_GROOVE = 0.385f
    const val INNER_GROOVE = 0.22f

    private val pivotToDisc = hypot(DISC_X - PIVOT_X, DISC_Y - PIVOT_Y)
    private val discDirection = degrees(atan2(DISC_Y - PIVOT_Y, DISC_X - PIVOT_X))

    val startAngle = angleFor(0f)
    val endAngle = angleFor(1f)

    /** Direction in which the arm points when [progress] (0..1) of the song has been played. */
    fun angleFor(progress: Float): Float {
        val radius = OUTER_GROOVE + (INNER_GROOVE - OUTER_GROOVE) * progress.coerceIn(0f, 1f)
        val cosine =
            (pivotToDisc * pivotToDisc + LENGTH * LENGTH - radius * radius) / (2f * pivotToDisc * LENGTH)
        return discDirection - degrees(acos(cosine.coerceIn(-1f, 1f)))
    }

    /** The reverse of [angleFor]; angles beyond the grooves give 0 or 1. */
    fun progressFor(angle: Float): Float {
        val spread = radians(discDirection - angle.coerceIn(startAngle, endAngle))
        val radius =
            sqrt(pivotToDisc * pivotToDisc + LENGTH * LENGTH - 2f * pivotToDisc * LENGTH * cos(spread))
        return ((radius - OUTER_GROOVE) / (INNER_GROOVE - OUTER_GROOVE)).coerceIn(0f, 1f)
    }

    /** Direction from the pivot to a point of the deck. */
    fun angleOf(
        x: Float,
        y: Float,
    ): Float = degrees(atan2(y - PIVOT_Y, x - PIVOT_X))

    /** How far a point of the deck is from the arm while it points to [armAngle]. */
    fun distanceToArm(
        x: Float,
        y: Float,
        armAngle: Float,
    ): Float {
        val dx = cos(radians(armAngle))
        val dy = sin(radians(armAngle))
        val px = x - PIVOT_X
        val py = y - PIVOT_Y
        val along = (px * dx + py * dy).coerceIn(0f, LENGTH)
        return hypot(px - along * dx, py - along * dy)
    }

    private fun degrees(radians: Float) = (radians * 180.0 / PI).toFloat()

    private fun radians(degrees: Float) = (degrees * PI / 180.0).toFloat()
}

/**
 * The tape of a cassette with width 1. The area of tape on both reels together stays the same,
 * so a reel's radius follows the square root of the tape on it, and a full reel turns slowly
 * while an almost empty one turns fast.
 */
object CassetteTape {
    const val HUB_RADIUS = 0.066f
    const val FULL_RADIUS = 0.152f

    private const val AREA = FULL_RADIUS * FULL_RADIUS - HUB_RADIUS * HUB_RADIUS

    /** How fast both reels turn in the middle of the song, in degrees per second. */
    private const val MIDDLE_SPEED = 130.0
    private val middleRadius = sqrt(HUB_RADIUS * HUB_RADIUS + AREA / 2f)

    /** The left reel, which gives the tape away. */
    fun supplyRadius(progress: Float): Float = radius(1f - progress)

    /** The right reel, which takes the tape up. */
    fun takeUpRadius(progress: Float): Float = radius(progress)

    private fun radius(share: Float) = sqrt(HUB_RADIUS * HUB_RADIUS + AREA * share.coerceIn(0f, 1f))

    /** Both reels' angles are a function of the position, so seeking really winds the tape. */
    fun supplyAngle(
        progress: Float,
        durationMs: Long,
    ): Float = turned(FULL_RADIUS - supplyRadius(progress), durationMs)

    fun takeUpAngle(
        progress: Float,
        durationMs: Long,
    ): Float = turned(takeUpRadius(progress) - HUB_RADIUS, durationMs)

    private fun turned(
        radiusChange: Float,
        durationMs: Long,
    ): Float {
        val perRadius = MIDDLE_SPEED * (durationMs / 1000.0) * 2.0 * middleRadius / AREA
        return (radiusChange * perRadius % 360.0).toFloat()
    }
}

/**
 * The position that the record player and the cassette show. It runs on by itself between the
 * player's reports, swallows their small jumps and glides to a new place after a seek.
 */
class RetroClock {
    var positionMs = 0.0
        private set

    /** 1 while the record turns at full speed; it starts and stops with a little delay like a real one. */
    var spin = 0f
        private set

    /** Angle of the record in degrees. */
    var recordAngle = 0f
        private set

    private var started = false

    /** True when nothing moves any more, so no frames are needed. */
    var resting = false
        private set

    fun jumpTo(targetMs: Long) {
        positionMs = targetMs.toDouble()
        started = true
    }

    fun advance(
        elapsedMs: Float,
        targetMs: Long,
        running: Boolean,
        speed: Float,
        turning: Boolean = running,
    ) {
        if (!started) jumpTo(targetMs)
        if (running) positionMs += elapsedMs * speed
        val gap = targetMs - positionMs
        positionMs =
            if (abs(gap) < SETTLED_MS && !running) {
                targetMs.toDouble()
            } else {
                positionMs + gap * (1.0 - exp(-elapsedMs / GLIDE_MS))
            }
        val goal = if (turning) 1f else 0f
        spin += (goal - spin) * (1f - exp(-elapsedMs / SPIN_UP_MS))
        if (abs(goal - spin) < 0.004f) spin = goal
        recordAngle = (recordAngle + elapsedMs * DEGREES_PER_MS * speed * spin) % 360f
        resting = !running && !turning && spin == 0f && positionMs == targetMs.toDouble()
    }

    companion object {
        /** 33⅓ turns per minute. */
        const val DEGREES_PER_MS = 0.2f
        private const val GLIDE_MS = 200f
        private const val SPIN_UP_MS = 320f
        private const val SETTLED_MS = 20.0
    }
}

/** How much one full swipe over the metal wheel moves the song. */
fun seekSpanPerWheel(durationMs: Float): Float {
    val span = (durationMs * 0.35f).coerceIn(45_000f, 900_000f)
    return minOf(span, maxOf(durationMs, 1f))
}
