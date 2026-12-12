package moe.rukamori.archivetune.resona

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class BassPulseTest {
    private val rate = 48_000

    /** Feeds [seconds] of a sine at [hz] with [amplitude], stamped in real time from [startMs]. */
    private fun BassEnvelope.sine(hz: Double, amplitude: Double, seconds: Double, startMs: Long = 1_000L): Long {
        val frames = (rate * seconds).toInt()
        for (i in 0 until frames) {
            val sample = (amplitude * sin(2 * PI * hz * i / rate)).toFloat()
            feed(sample, rate, startMs + i * 1000L / rate)
        }
        return startMs + frames * 1000L / rate
    }

    @Test
    fun kickAfterQuietPartPulses() {
        val env = BassEnvelope()
        var t = env.sine(60.0, 0.05, 2.0)
        t = env.sine(60.0, 0.8, 0.1, t)
        assertTrue(env.levelAt(t, 0) > 0.8f)
    }

    @Test
    fun steadyBassDoesNotPulse() {
        val env = BassEnvelope()
        var t = env.sine(60.0, 0.5, 1.0)
        var maxSteady = 0f
        repeat(20) {
            t = env.sine(60.0, 0.5, 0.1, t)
            maxSteady = maxOf(maxSteady, env.levelAt(t, 0))
        }
        val t2 = env.sine(60.0, 0.15, 1.0, t)
        assertTrue(maxSteady < 0.1f)
        assertEquals(0f, env.levelAt(t2, 0), 0.01f)
    }

    @Test
    fun highFrequenciesBarelyCount() {
        val env = BassEnvelope()
        var t = env.sine(60.0, 0.6, 1.0)
        t = env.sine(60.0, 0.0, 1.0, t)
        t = env.sine(3_000.0, 0.8, 0.2, t)
        assertTrue(env.levelAt(t, 0) < 0.05f)
    }

    @Test
    fun releaseFadesOverAFewHundredMilliseconds() {
        val env = BassEnvelope()
        var t = env.sine(60.0, 0.05, 1.0)
        t = env.sine(60.0, 0.8, 0.1, t)
        val atKick = env.levelAt(t, 0)
        t = env.sine(60.0, 0.0, 0.18, t)
        val later = env.levelAt(t, 0)
        assertTrue(later < atKick * 0.5f)
        assertTrue(later > 0.05f)
    }

    @Test
    fun latencyReadsOlderValueAndStaleIsZero() {
        val env = BassEnvelope()
        var t = env.sine(60.0, 0.05, 1.0)
        t = env.sine(60.0, 0.8, 0.1, t)
        val kickEnd = t
        t = env.sine(60.0, 0.0, 0.7, t)
        // 700 ms later the silent part is current; the kick is what was heard 700 ms ago.
        assertTrue(env.levelAt(t, 0) < 0.05f)
        assertTrue(env.levelAt(t, t - kickEnd) > 0.8f)
        // Nothing fed for a second: stale → 0.
        assertEquals(0f, env.levelAt(t + 1_000, 0), 0f)
    }

    @Test
    fun resetClearsHistory() {
        val env = BassEnvelope()
        val t = env.sine(60.0, 0.8, 0.5)
        env.reset()
        assertEquals(0f, env.levelAt(t, 0), 0f)
    }

    @Test
    fun boxBlurKeepsAverageAndSmooths() {
        val w = 8
        val pixels = IntArray(w * w) { if (it % w < 4) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        BlurredCoverCache.boxBlur(pixels, w, w, 1)
        val row = (0 until w).map { pixels[it] and 0xFF }
        assertEquals(0, row[0])
        assertEquals(255, row[7])
        assertTrue(row[3] in 1..254 && row[4] in 1..254)
    }

    @Test
    fun processedAtMapsSongPositionToProcessingTime() {
        // Processed in a burst: song 10.000–10.500 s handled at wall clock 5000–5500 ms.
        val env = BassEnvelope()
        val frames = rate / 2
        for (i in 0 until frames) env.feed(0.1f, rate, 5_000L + i * 1000L / rate, 10_000L + i * 1000L / rate)
        assertEquals(5_200.0, env.processedAt(10_200L)!!.toDouble(), 11.0)
        assertEquals(null, env.processedAt(12_000L))   // not processed (yet)
        assertEquals(null, env.processedAt(9_000L))    // older than the ring / other song
        val unknown = BassEnvelope()
        repeat(frames) { unknown.feed(0.1f, rate, 5_000L + it * 1000L / rate) }
        assertEquals(null, unknown.processedAt(10_200L))
    }

    @Test
    fun latencySmoothingFollowsMeasurement() {
        var latency = ResonaBassMeter.LATENCY_MS
        repeat(12) { latency = ResonaBassMeter.nextLatency(latency, 880L) }
        assertEquals(880.0, latency.toDouble(), 20.0)
        // Small jitter moves it only a little.
        assertEquals(884L, ResonaBassMeter.nextLatency(880L, 900L))
    }
}
