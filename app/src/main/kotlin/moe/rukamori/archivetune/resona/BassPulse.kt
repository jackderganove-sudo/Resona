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
 * screen can read them as late as the speaker plays them — the processor
 * runs ahead by the AudioTrack buffer and the device's output path. Round 16:
 * each value also carries its song position, and [ResonaBassMeter] measures
 * that delay against the player's position instead of assuming 250 ms
 * (the Pixel's screen recording showed the pulse ~0.6 s ahead of the kick).
 *
 * Same rules as the iPad's BassTimeline. Pure Kotlin (times passed in), so
 * it is unit-testable.
 */
class BassEnvelope(
    private val cutoffHz: Double = 150.0,
    private val chunkMs: Double = 10.0,
    private val ringSize: Int = 400,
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
    private val media = LongArray(ringSize)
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

    /** One mono frame ([sample] in −1…1); [nowMs] (and the song position [mediaMs], −1 = unknown) stamp the chunk it completes. */
    fun feed(sample: Float, rate: Int, nowMs: Long, mediaMs: Long = -1L) {
        if (rate <= 0) return
        if (rate != sampleRate) configure(rate)
        lp1 += alpha * (sample - lp1)
        lp2 += alpha * (lp1 - lp2)
        power += beta * (lp2 * lp2 - power)
        if (++frames >= chunkFrames) {
            push(sqrt(power), nowMs, mediaMs)
            frames = 0
        }
    }

    private fun push(fast: Double, nowMs: Long, mediaMs: Long) {
        val chunkSeconds = chunkFrames.toDouble() / sampleRate
        val ratio = fast / max(slow, FLOOR)
        val target = ((ratio - RATIO_START) / (RATIO_FULL - RATIO_START)).coerceIn(0.0, 1.0)
        slow += (1.0 - exp(-chunkSeconds / SLOW_SECONDS)) * (fast - slow)
        envelope = if (target > envelope) target else envelope * exp(-chunkSeconds / RELEASE_SECONDS)
        val next = (writeIndex + 1) % ringSize
        times[next] = nowMs
        media[next] = mediaMs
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

    /**
     * When this envelope processed song position [mediaMs] (wall clock), or null if the
     * ring doesn't hold it (other song, gapless switch, not playing).
     */
    fun processedAt(mediaMs: Long): Long? {
        var index = writeIndex
        repeat(ringSize) {
            val t = times[index]
            val m = media[index]
            if (t == 0L || m < 0L) return null
            // Newest chunk at or before the position; it must be close (no gap, same song).
            if (m <= mediaMs) return if (mediaMs - m <= MATCH_GAP_MS) t + (mediaMs - m) else null
            index = (index - 1 + ringSize) % ringSize
        }
        return null
    }

    fun reset() {
        lp1 = 0.0
        lp2 = 0.0
        power = 0.0
        frames = 0
        slow = 0.0
        envelope = 0.0
        times.fill(0L)
        media.fill(-1L)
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
        const val MATCH_GAP_MS = 40L
    }
}

/**
 * Hub between the audio processors (one per ExoPlayer, two while a
 * crossfade runs) and the background. Processors only do the extra work
 * while a visible, moving background holds a [acquire] lease.
 */
object ResonaBassMeter {
    /** Start value: roughly the AudioTrack buffer ExoPlayer keeps filled; measured once playing. */
    const val LATENCY_MS = 250L
    const val MAX_LATENCY_MS = 3_000L

    /** Processing → speaker delay, measured against the player's position (see [calibrate]). */
    @Volatile
    var latencyMs: Long = LATENCY_MS
        private set

    /** The main player's position while it plays (set by MusicService, read on the main thread). */
    @Volatile
    var positionProvider: (() -> Long?)? = null

    private var lastCalibrationMs = 0L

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

    /**
     * Every 0.5 s: the player says which song position the speaker plays now; the envelope
     * knows when it processed that position. The difference is the delay (smoothed; a
     * crossfade's second player shares the same output path, so one value serves both).
     */
    fun calibrate(nowMs: Long) {
        if (nowMs - lastCalibrationMs < CALIBRATION_INTERVAL_MS) return
        lastCalibrationMs = nowMs
        val position = positionProvider?.invoke() ?: return
        val measured = envelopes.mapNotNull { ref ->
            ref.get()?.processedAt(position)?.let { nowMs - it }?.takeIf { it in 0L..MAX_LATENCY_MS }
        }.minOrNull() ?: return
        latencyMs = nextLatency(latencyMs, measured)
    }

    /** Smoothing: big jumps (first measurement, output switch) are taken over faster. */
    fun nextLatency(current: Long, measured: Long): Long {
        val weight = if (kotlin.math.abs(measured - current) > 150L) 0.5 else 0.2
        return (current + (measured - current) * weight).toLong()
    }

    /** Loudest bass of all players, as heard now (or [aheadMs] later, for an output that reacts slowly). */
    fun level(nowMs: Long, aheadMs: Long = 0L): Float {
        calibrate(nowMs)
        val latency = latencyMs
        var best = 0f
        for (ref in envelopes) best = max(best, ref.get()?.levelAt(nowMs + aheadMs, latency) ?: 0f)
        return best
    }

    private const val CALIBRATION_INTERVAL_MS = 500L
}
