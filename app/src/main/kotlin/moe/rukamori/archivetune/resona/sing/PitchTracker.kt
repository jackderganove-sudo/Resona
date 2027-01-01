/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.sing

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Pitches are looked at every 20 ms, for the song and for the own voice. */
internal const val FRAME_MS = 20

/**
 * Finds the sung pitch (YIN algorithm) in a short piece of audio. Works on about 16 kHz,
 * which is plenty for voices and cheap enough to run beside the vocal separation.
 * Not thread-safe.
 */
internal class PitchTracker(rate: Int, private val minLoudness: Float) {
    /** This many source samples are averaged into one. */
    val step = max(1, (rate / 16_000.0).roundToInt())
    private val workRate = rate.toDouble() / step
    private val maxLag = (workRate / LOWEST_HZ).toInt()
    private val minLag = (workRate / HIGHEST_HZ).toInt().coerceAtLeast(2)
    private val compared = (workRate * 0.032).toInt()

    /** Averaged samples needed for one look. */
    val window = compared + maxLag + 1
    private val difference = FloatArray(maxLag + 1)

    /** Averages [source] from [offset] on into [target], [count] values. */
    fun reduce(source: FloatArray, offset: Int, target: FloatArray, targetOffset: Int, count: Int) {
        for (i in 0 until count) {
            var sum = 0f
            for (j in 0 until step) sum += source[offset + i * step + j]
            target[targetOffset + i] = sum / step
        }
    }

    /** MIDI note number with fraction (69 = A4), or NaN if nothing with a clear pitch is heard. */
    fun pitch(samples: FloatArray, offset: Int): Float {
        var energy = 0f
        for (i in offset until offset + window) energy += samples[i] * samples[i]
        if (sqrt(energy / window) < minLoudness) return Float.NaN
        var running = 0f
        difference[0] = 1f
        for (lag in 1..maxLag) {
            var sum = 0f
            for (i in offset until offset + compared) {
                val d = samples[i] - samples[i + lag]
                sum += d * d
            }
            running += sum
            difference[lag] = if (running > 0f) sum * lag / running else 1f
        }
        var best = -1
        var lag = minLag
        while (lag < maxLag) {
            if (difference[lag] < CLEAR) {
                while (lag + 1 < maxLag && difference[lag + 1] < difference[lag]) lag++
                best = lag
                break
            }
            lag++
        }
        if (best < 0) {
            for (candidate in minLag until maxLag) {
                if (best < 0 || difference[candidate] < difference[best]) best = candidate
            }
            if (difference[best] > ACCEPTABLE) return Float.NaN
        }
        // The true minimum lies between the samples: parabola through the three values around it.
        val a = difference[best - 1]
        val b = difference[best]
        val c = difference[best + 1]
        val curve = a - 2 * b + c
        val exact = best + if (curve > 1e-9f) ((a - c) / (2 * curve)).coerceIn(-1f, 1f) else 0f
        return midi(workRate / exact)
    }

    companion object {
        private const val LOWEST_HZ = 70.0
        private const val HIGHEST_HZ = 1_100.0
        private const val CLEAR = 0.15f
        private const val ACCEPTABLE = 0.25f

        fun midi(hertz: Double): Float = (69 + 12 * ln(hertz / 440.0) / ln(2.0)).toFloat()
    }
}
