/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.karaoke

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/** Complex FFT for N = 3 · 2^k (the model's window is 6144), split re/im arrays, in place. */
internal class KaraokeFft(val size: Int) {
    private val part = size / 3
    private val bits = Integer.numberOfTrailingZeros(part)
    private val cosTable = FloatArray(size) { cos(2.0 * PI * it / size).toFloat() }
    private val sinTable = FloatArray(size) { sin(2.0 * PI * it / size).toFloat() }
    private val reversed = IntArray(part) { Integer.reverse(it) ushr (32 - bits) }
    private val re = Array(3) { FloatArray(part) }
    private val im = Array(3) { FloatArray(part) }

    init {
        require(size % 3 == 0 && part >= 2 && Integer.bitCount(part) == 1) { "unsupported size $size" }
    }

    /** Forward transform (e^-iωt); [inverse] uses e^+iωt without the 1/N factor. */
    fun transform(real: FloatArray, imag: FloatArray, inverse: Boolean) {
        val sign = if (inverse) 1f else -1f
        for (r in 0 until 3) {
            val a = re[r]
            val b = im[r]
            for (i in 0 until part) {
                val source = reversed[i] * 3 + r
                a[i] = real[source]
                b[i] = imag[source]
            }
            radix2(a, b, sign)
        }
        val half = (SQRT3 / 2 * sign)
        for (k in 0 until part) {
            val c1 = cosTable[k]
            val s1 = sinTable[k] * sign
            val c2 = cosTable[2 * k]
            val s2 = sinTable[2 * k] * sign
            val ar = re[0][k]
            val ai = im[0][k]
            val br = re[1][k] * c1 - im[1][k] * s1
            val bi = re[1][k] * s1 + im[1][k] * c1
            val cr = re[2][k] * c2 - im[2][k] * s2
            val ci = re[2][k] * s2 + im[2][k] * c2
            val sumR = br + cr
            val sumI = bi + ci
            val diffR = (br - cr) * half
            val diffI = (bi - ci) * half
            real[k] = ar + sumR
            imag[k] = ai + sumI
            val midR = ar - sumR / 2
            val midI = ai - sumI / 2
            real[k + part] = midR - diffI
            imag[k + part] = midI + diffR
            real[k + 2 * part] = midR + diffI
            imag[k + 2 * part] = midI - diffR
        }
    }

    private fun radix2(a: FloatArray, b: FloatArray, sign: Float) {
        var length = 2
        while (length <= part) {
            val half = length / 2
            val step = size / length
            var start = 0
            while (start < part) {
                var t = 0
                for (i in start until start + half) {
                    val c = cosTable[t]
                    val s = sinTable[t] * sign
                    val j = i + half
                    val xr = a[j] * c - b[j] * s
                    val xi = a[j] * s + b[j] * c
                    a[j] = a[i] - xr
                    b[j] = b[i] - xi
                    a[i] += xr
                    b[i] += xi
                    t += step
                }
                start += length
            }
            length *= 2
        }
    }

    private companion object {
        const val SQRT3 = 1.7320508f
    }
}

/** Band-limited (windowed sinc) reading of a signal at fractional positions. */
internal class SincInterpolator(cutoff: Double) {
    // Below 1 the kernel gets longer, so it still filters what the lower rate cannot hold.
    private val reach = ceil(ZERO_CROSSINGS / cutoff).toInt()
    val context: Int = reach + 1
    private val taps = 2 * reach
    private val table = Array(PHASES + 1) { phase ->
        val fraction = phase.toDouble() / PHASES
        val row = DoubleArray(taps) { tap ->
            val x = tap - (reach - 1) - fraction
            val window = if (abs(x) >= reach) 0.0 else 0.42 + 0.5 * cos(PI * x / reach) + 0.08 * cos(2 * PI * x / reach)
            val y = x * cutoff
            (if (abs(y) < 1e-9) 1.0 else sin(PI * y) / (PI * y)) * cutoff * window
        }
        val sum = row.sum()
        FloatArray(taps) { (row[it] / sum).toFloat() }
    }

    /** Value of [signal] at [position]; samples outside the array count as silence. */
    fun at(signal: FloatArray, position: Double): Float {
        val base = floor(position).toInt()
        val row = table[((position - base) * PHASES + 0.5).toInt()]
        var sum = 0f
        val first = base - reach + 1
        val from = (-first).coerceAtLeast(0)
        val to = min(taps, signal.size - first)
        for (tap in from until to) sum += signal[first + tap] * row[tap]
        return sum
    }

    private companion object {
        const val ZERO_CROSSINGS = 24
        const val PHASES = 2048
    }
}

/**
 * How the model cuts a song into pieces. The song is computed in chunks of [GENERATED]
 * samples at 44.1 kHz; the network sees [TRIM] more on each side, where its output is
 * weaker and thrown away.
 */
internal object KaraokeGrid {
    const val MODEL_RATE = 44_100
    const val FFT = 6_144
    const val HOP = 1_024
    const val BINS = 2_048

    /** Half of what the model was exported with: half the memory and wait, −0.3 dB on 50 test songs. */
    const val FRAMES = 128
    const val INPUT = HOP * (FRAMES - 1)
    const val TRIM = FFT / 2
    const val GENERATED = INPUT - 2 * TRIM

    /** First frame (at [rate]) that belongs to [chunk]. */
    fun startFrame(chunk: Int, rate: Int): Long {
        val numerator = chunk.toLong() * GENERATED * rate
        return (numerator + MODEL_RATE - 1) / MODEL_RATE
    }

    fun chunkOf(frame: Long, rate: Int): Int {
        var chunk = (frame * MODEL_RATE / (GENERATED.toLong() * rate)).toInt()
        while (startFrame(chunk + 1, rate) <= frame) chunk++
        while (chunk > 0 && startFrame(chunk, rate) > frame) chunk--
        return chunk
    }

    fun chunkCount(frames: Long, rate: Int): Int = if (frames <= 0) 0 else chunkOf(frames - 1, rate) + 1

    fun chunkSeconds(): Double = GENERATED.toDouble() / MODEL_RATE

    /**
     * The next chunk worth computing, or −1: the first missing one that will still be ahead of
     * the playhead when it is finished ([leadFrames] = frames played while computing one).
     */
    fun nextChunk(playhead: Long, leadFrames: Long, count: Int, rate: Int, ready: (Int) -> Boolean): Int {
        if (count <= 0) return -1
        var chunk = chunkOf(playhead.coerceAtLeast(0), rate)
        while (chunk < count) {
            if (!ready(chunk) && (chunk == count - 1 || startFrame(chunk + 1, rate) > playhead + leadFrames)) return chunk
            chunk++
        }
        return -1
    }
}
