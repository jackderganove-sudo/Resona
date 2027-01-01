package moe.rukamori.archivetune.resona.extras

import moe.rukamori.archivetune.resona.BassEnvelope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

class BassBeatsTest {
    /** Plays [seconds] through the real bass meter and counts the taps, polled like in the app. */
    private fun taps(seconds: Int, sound: (Double) -> Double): List<Float> {
        val rate = 48_000
        val envelope = BassEnvelope()
        val beats = BassBeats()
        val taps = mutableListOf<Float>()
        for (i in 0 until seconds * rate) {
            val now = 1_000L + i * 1_000L / rate
            envelope.feed(sound(i.toDouble() / rate).toFloat(), rate, now)
            if (i % (rate * 12 / 1_000) == 0) beats.onLevel(envelope.levelAt(now, 0), now)?.let(taps::add)
        }
        return taps
    }

    private fun kick(t: Double) = 0.9 * sin(2 * PI * 55 * t) * exp(-t / 0.08)

    @Test
    fun oneTapPerKick() {
        // 120 beats per minute for ten seconds.
        val taps = taps(10) { kick(it % 0.5) }
        assertEquals(20, taps.size)
        assertTrue(taps.all { it in BassBeats.QUIET..1f })
    }

    @Test
    fun steadyBassAndSilenceStayStill() {
        assertTrue(taps(4) { 0.5 * sin(2 * PI * 55 * it) }.size <= 1)
        assertEquals(0, taps(2) { 0.0 }.size)
        assertEquals(0, taps(2) { 0.5 * sin(2 * PI * 2_000 * it) }.size)
    }

    @Test
    fun neverFasterThanThePause() {
        val beats = BassBeats()
        val times = (0L..2_000L step 10).filter { beats.onLevel(if (it / 10 % 2 == 0L) 1f else 0f, it) != null }
        assertTrue(times.zipWithNext().all { (a, b) -> b - a >= BassBeats.PAUSE_MS })
    }
}
