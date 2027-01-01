/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.retro

import moe.rukamori.archivetune.constants.PlayerDesignStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class RetroPlayerTest {
    private val steps = (0..20).map { it / 20f }

    @Test
    fun armAngleAndProgressAreEachOthersReverse() {
        steps.forEach { assertEquals(it, ToneArm.progressFor(ToneArm.angleFor(it)), 0.002f) }
        assertEquals(0f, ToneArm.progressFor(ToneArm.startAngle - 30f), 0.002f)
        assertEquals(1f, ToneArm.progressFor(ToneArm.endAngle + 30f), 0.002f)
    }

    @Test
    fun needleStaysInTheGroovesAndMovesInwards() {
        val radii =
            steps.map {
                val needle = needleAt(it)
                hypot(needle.x - ToneArm.DISC_X, needle.y - ToneArm.DISC_Y)
            }
        assertEquals(ToneArm.OUTER_GROOVE, radii.first(), 0.002f)
        assertEquals(ToneArm.INNER_GROOVE, radii.last(), 0.002f)
        assertEquals(radii.sortedDescending(), radii)
        assertTrue(ToneArm.INNER_GROOVE > ToneArm.LABEL_RADIUS && ToneArm.OUTER_GROOVE < ToneArm.DISC_RADIUS)
    }

    @Test
    fun onlyTouchesNearTheArmCount() {
        val needle = needleAt(0.4f)
        assertEquals(0f, ToneArm.distanceToArm(needle.x, needle.y, ToneArm.angleFor(0.4f)), 0.002f)
        assertTrue(ToneArm.distanceToArm(ToneArm.DISC_X, ToneArm.DISC_Y, ToneArm.angleFor(0.4f)) > 0.2f)
    }

    @Test
    fun tapeIsNeitherLostNorTouchesTheOtherReel() {
        fun area(r: Float) = r * r
        val all = area(CassetteTape.supplyRadius(0f)) + area(CassetteTape.takeUpRadius(0f))
        steps.forEach {
            assertEquals(all, area(CassetteTape.supplyRadius(it)) + area(CassetteTape.takeUpRadius(it)), 0.0001f)
            assertTrue(CassetteTape.supplyRadius(it) + CassetteTape.takeUpRadius(it) < 0.39f)
        }
        assertEquals(CassetteTape.FULL_RADIUS, CassetteTape.takeUpRadius(1f), 0.0001f)
    }

    private fun RetroClock.play(
        frames: Int,
        from: Long,
        speed: Float = 1f,
    ): Long {
        var at = from.toDouble()
        repeat(frames) {
            at += 16.0 * speed
            advance(16f, at.toLong(), running = true, speed = speed)
        }
        return at.toLong()
    }

    @Test
    fun clockFollowsThePlayerAndNeverRunsBackwardsOnSmallJumps() {
        val clock = RetroClock()
        clock.jumpTo(10_000)
        val at = clock.play(120, 10_000, speed = 1.5f)
        assertEquals(at.toDouble(), clock.positionMs, 30.0)
        val before = clock.positionMs
        clock.advance(16f, at - 40, running = true, speed = 1f)
        assertTrue(clock.positionMs >= before)
    }

    @Test
    fun clockGlidesToASeekAndThenRests() {
        val clock = RetroClock()
        clock.jumpTo(0)
        clock.advance(16f, 100_000, running = false, speed = 1f)
        assertTrue(clock.positionMs > 0 && clock.positionMs < 50_000)
        assertFalse(clock.resting)
        repeat(300) { clock.advance(16f, 100_000, running = false, speed = 1f) }
        assertEquals(100_000.0, clock.positionMs, 0.0)
        assertTrue(clock.resting)
    }

    @Test
    fun recordTurnsAtThirtyThreeAndStopsWithThePause() {
        val clock = RetroClock()
        clock.jumpTo(0)
        val at = clock.play(200, 0)
        assertEquals(1f, clock.spin, 0f)
        val before = clock.recordAngle
        clock.advance(10f, at + 10, running = true, speed = 1f)
        assertEquals(2f, (clock.recordAngle - before + 360f) % 360f, 0.01f)
        repeat(300) { clock.advance(16f, at, running = false, speed = 1f) }
        assertEquals(0f, clock.spin, 0f)
    }

    @Test
    fun wheelIsFineForSongsAndQuickForMixes() {
        assertEquals(84_000f, seekSpanPerWheel(240_000f), 1f)
        assertEquals(45_000f, seekSpanPerWheel(60_000f), 1f)
        assertEquals(900_000f, seekSpanPerWheel(7_200_000f), 1f)
        assertEquals(20_000f, seekSpanPerWheel(20_000f), 1f)
        assertTrue(seekSpanPerWheel(0f) > 0f)
    }

    @Test
    fun playerKeepsItsLookUnlessSwitchedOn() {
        PlayerDesignStyle.entries.forEach { assertEquals(it, designFor(it, retroPlayerStyle(record = false, cassette = false))) }
        assertEquals(PlayerDesignStyle.V2, designFor(PlayerDesignStyle.V2, RetroPlayerStyle.RECORD))
        assertEquals(PlayerDesignStyle.V4, designFor(PlayerDesignStyle.V9, RetroPlayerStyle.CASSETTE))
        assertEquals(RetroPlayerStyle.RECORD, retroPlayerStyle(record = true, cassette = true))
    }
}
