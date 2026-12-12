/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona

import androidx.datastore.preferences.core.booleanPreferencesKey
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/** Setting: the player background pulses with the bass (round 15, off by default). */
val ResonaBassPulseKey = booleanPreferencesKey("resona_bass_pulse")

/**
 * Bass pulse of the app's own playback (never the microphone). The player's
 * audio processor feeds the mono mix through a two-stage 150 Hz low-pass; a
 * power follower (20 ms) gives the short-term bass level, sampled every
 * 10 ms. The pulse is the *rise* above the level of the last ~0.6 s
 * (ratio 1.3 → 0, 2.5 → 1), so kicks pulse and a steady bass line doesn't;
 * fast attack, ~180 ms release. Values are kept with their time so the
 * screen can read them [ResonaBassMeter.LATENCY_MS] later — the processor
 * runs ahead of the speaker by about the AudioTrack buffer.
 *
 * Same rules as the iPad's BassTimeline. Pure Kotlin (times passed in), so
 * it is unit-testable.
 */
class BassEnvelope(
    private val cutoffHz: Double = 150.0,
    private val chunkMs: Double = 10.0,
    private val ringSize: Int = 128,
) {
    private var sampleRate = 0
    private var alpha = 0.0
    private var beta = 0.0
    private var lp1 = 0.0
    private var lp2 = 0.0
    private var power = 0.0
    private var chunkFrames = 0
    private var frames = 0
    private var slow = 0.0
    private var envelope = 0.0

    private val times = LongArray(ringSize)
    private val values = FloatArray(ringSize)

    @Volatile
    private var writeIndex = 0

    private fun configure(rate: Int) {
        sampleRate = rate
        alpha = 1.0 - exp(-2.0 * PI * cutoffHz / rate)
        beta = 1.0 - exp(-1.0 / (rate * POWER_SECONDS))
        chunkFrames = max(1, (rate * chunkMs / 1000.0).toInt())
        frames = 0
    }

    /** One mono frame ([sample] in −1…1); [nowMs] stamps the chunk it completes. */
    fun feed(sample: Float, rate: Int, nowMs: Long) {
        if (rate <= 0) return
        if (rate != sampleRate) configure(rate)
        lp1 += alpha * (sample - lp1)
        lp2 += alpha * (lp1 - lp2)
        power += beta * (lp2 * lp2 - power)
        if (++frames >= chunkFrames) {
            push(sqrt(power), nowMs)
            frames = 0
        }
    }

    private fun push(fast: Double, nowMs: Long) {
        val chunkSeconds = chunkFrames.toDouble() / sampleRate
        val ratio = fast / max(slow, FLOOR)
        val target = ((ratio - RATIO_START) / (RATIO_FULL - RATIO_START)).coerceIn(0.0, 1.0)
        slow += (1.0 - exp(-chunkSeconds / SLOW_SECONDS)) * (fast - slow)
        envelope = if (target > envelope) target else envelope * exp(-chunkSeconds / RELEASE_SECONDS)
        val next = (writeIndex + 1) % ringSize
        times[next] = nowMs
        values[next] = envelope.toFloat()
        writeIndex = next
    }

    /** Level the listener hears at [nowMs] (value stamped at nowMs − latency), 0 when stale. */
    fun levelAt(nowMs: Long, latencyMs: Long): Float {
        val target = nowMs - latencyMs
        var index = writeIndex
        repeat(ringSize) {
            val t = times[index]
            if (t == 0L) return 0f
            if (t <= target) return if (target - t > STALE_MS) 0f else values[index]
            index = (index - 1 + ringSize) % ringSize
        }
        return 0f
    }

    /** Newest chunk stamp (0 = none yet); measure builds log how far it runs ahead. */
    fun newestStampMs(): Long = times[writeIndex]

    fun reset() {
        lp1 = 0.0
        lp2 = 0.0
        power = 0.0
        frames = 0
        slow = 0.0
        envelope = 0.0
        times.fill(0L)
        values.fill(0f)
    }

    companion object {
        const val POWER_SECONDS = 0.02
        const val SLOW_SECONDS = 0.6
        const val RATIO_START = 1.3
        const val RATIO_FULL = 2.5
        const val FLOOR = 0.01
        const val RELEASE_SECONDS = 0.18
        const val STALE_MS = 250L
    }
}

/**
 * Hub between the audio processors (one per ExoPlayer, two while a
 * crossfade runs) and the background. Processors only do the extra work
 * while a visible, moving background holds a [acquire] lease.
 */
object ResonaBassMeter {
    /** Roughly the AudioTrack buffer ExoPlayer keeps filled (~250 ms for PCM). */
    const val LATENCY_MS = 250L

    private val users = AtomicInteger(0)
    // Weak: a released player's processor (and its envelope) can be collected.
    private val envelopes = CopyOnWriteArrayList<WeakReference<BassEnvelope>>()

    val enabled: Boolean get() = users.get() > 0

    fun register(envelope: BassEnvelope) {
        envelopes.removeAll { it.get() == null }
        envelopes += WeakReference(envelope)
    }

    fun acquire() {
        users.incrementAndGet()
    }

    fun release() {
        if (users.decrementAndGet() <= 0) {
            users.set(0)
            envelopes.forEach { it.get()?.reset() }
        }
    }

    /** Measure builds: newest stamp minus now over all players (how far processing runs ahead). */
    fun leadMs(nowMs: Long): Long? =
        envelopes.mapNotNull { it.get()?.newestStampMs()?.takeIf { s -> s > 0L } }.maxOrNull()?.let { it - nowMs }

    /** Loudest bass of all players, as heard now. */
    fun level(nowMs: Long): Float {
        var best = 0f
        for (ref in envelopes) best = max(best, ref.get()?.levelAt(nowMs, LATENCY_MS) ?: 0f)
        return best
    }
}
