/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.karaoke

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos

/** The network alone: spectrogram [1, 4, BINS, FRAMES] in, vocal spectrogram of the same shape out. */
internal fun interface VocalNetwork {
    /** [output] receives the result; both buffers hold 4 · BINS · FRAMES floats. */
    fun run(input: FloatBuffer, output: FloatArray)
}

/** The ONNX model on the CPU (measured on a Pixel: faster than NNAPI and XNNPACK). */
internal class OnnxVocalNetwork(modelPath: String) : VocalNetwork, Closeable {
    private val environment = OrtEnvironment.getEnvironment()
    private val session: OrtSession =
        OrtSession.SessionOptions().use { options ->
            // Two threads on the fastest cores beat four or six; see KaraokeCpu.
            options.setIntraOpNumThreads(2)
            // Without ONNX Runtime's arena the peak is about 40 % lower at the same speed.
            options.setCPUArenaAllocator(false)
            options.setMemoryPatternOptimization(false)
            environment.createSession(modelPath, options)
        }
    private val inputName = session.inputNames.first()

    override fun run(input: FloatBuffer, output: FloatArray) {
        input.rewind()
        val shape = longArrayOf(1, 4, KaraokeGrid.BINS.toLong(), KaraokeGrid.FRAMES.toLong())
        OnnxTensor.createTensor(environment, input, shape).use { tensor ->
            session.run(mapOf(inputName to tensor)).use { result ->
                (result[0] as OnnxTensor).floatBuffer.get(output)
            }
        }
    }

    override fun close() = session.close()
}

/** STFT → network → inverse STFT for one chunk (MDX-Net). Not thread-safe. */
internal class KaraokeSeparator(private val network: VocalNetwork) {
    private val fft = KaraokeFft(KaraokeGrid.FFT)
    private val window = FloatArray(KaraokeGrid.FFT) { (0.5 - 0.5 * cos(2.0 * PI * it / KaraokeGrid.FFT)).toFloat() }
    private val spectrum = 4 * KaraokeGrid.BINS * KaraokeGrid.FRAMES
    private val input: FloatBuffer = ByteBuffer.allocateDirect(spectrum * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val output = FloatArray(spectrum)
    private val re = FloatArray(KaraokeGrid.FFT)
    private val im = FloatArray(KaraokeGrid.FFT)
    private val windowSum = FloatArray(KaraokeGrid.INPUT + KaraokeGrid.FFT).also { sum ->
        for (t in 0 until KaraokeGrid.FRAMES) for (i in window.indices) sum[t * KaraokeGrid.HOP + i] += window[i] * window[i]
    }

    /**
     * [left]/[right]: INPUT samples at 44.1 kHz. The vocals replace them in place;
     * only the samples TRIM … INPUT − TRIM are meant to be used.
     */
    fun vocals(left: FloatArray, right: FloatArray) {
        val n = KaraokeGrid.FFT
        val bins = KaraokeGrid.BINS
        val frames = KaraokeGrid.FRAMES
        for (t in 0 until frames) {
            // Both channels in one complex transform: left = real, right = imaginary part.
            for (i in 0 until n) {
                val at = mirrored(t * KaraokeGrid.HOP + i - n / 2)
                re[i] = left[at] * window[i]
                im[i] = right[at] * window[i]
            }
            fft.transform(re, im, inverse = false)
            for (k in 0 until bins) {
                // The model was trained with the three lowest bins set to zero.
                val mirror = if (k == 0) 0 else n - k
                val keep = if (k < 3) 0f else 0.5f
                input.put(k * frames + t, (re[k] + re[mirror]) * keep)
                input.put((bins + k) * frames + t, (im[k] - im[mirror]) * keep)
                input.put((2 * bins + k) * frames + t, (im[k] + im[mirror]) * keep)
                input.put((3 * bins + k) * frames + t, (re[mirror] - re[k]) * keep)
            }
        }
        network.run(input, output)
        val outLeft = FloatArray(windowSum.size)
        val outRight = FloatArray(windowSum.size)
        for (t in 0 until frames) {
            re.fill(0f)
            im.fill(0f)
            for (k in 0 until bins) {
                val lr = output[k * frames + t]
                val li = if (k == 0) 0f else output[(bins + k) * frames + t]
                val rr = output[(2 * bins + k) * frames + t]
                val ri = if (k == 0) 0f else output[(3 * bins + k) * frames + t]
                re[k] = lr - ri
                im[k] = li + rr
                if (k > 0) {
                    re[n - k] = lr + ri
                    im[n - k] = rr - li
                }
            }
            fft.transform(re, im, inverse = true)
            val start = t * KaraokeGrid.HOP
            for (i in 0 until n) {
                outLeft[start + i] += re[i] * window[i]
                outRight[start + i] += im[i] * window[i]
            }
        }
        for (i in left.indices) {
            val at = i + n / 2
            val scale = COMPENSATE / (n * windowSum[at].coerceAtLeast(1e-6f))
            left[i] = outLeft[at] * scale
            right[i] = outRight[at] * scale
        }
    }

    private fun mirrored(index: Int): Int =
        when {
            index < 0 -> -index
            index >= KaraokeGrid.INPUT -> 2 * KaraokeGrid.INPUT - 2 - index
            else -> index
        }

    private companion object {
        /** The model's own loudness correction (UVR model data). */
        const val COMPENSATE = 1.035f
    }
}

/** Stereo PCM of the song at its own sample rate; frames outside the song are silent. */
internal interface SongPcm {
    val rate: Int

    /** Fills [left]/[right] completely, starting at [start] (may be negative). */
    fun read(start: Long, left: FloatArray, right: FloatArray)
}

/** One chunk of the song split into music and vocals, at the song's own sample rate. */
internal class SeparatedChunk(
    val startFrame: Long,
    val musicLeft: FloatArray,
    val musicRight: FloatArray,
    val vocalLeft: FloatArray,
    val vocalRight: FloatArray,
)

internal class ChunkSeparator(network: VocalNetwork) {
    private val separator = KaraokeSeparator(network)
    private var down: Pair<Int, SincInterpolator>? = null
    private var up: Pair<Int, SincInterpolator>? = null

    fun separate(song: SongPcm, chunk: Int): SeparatedChunk {
        val rate = song.rate
        val ratio = rate.toDouble() / KaraokeGrid.MODEL_RATE
        // Position of the network's first sample, in model samples from the song's start.
        val origin = chunk.toLong() * KaraokeGrid.GENERATED - KaraokeGrid.TRIM
        val left = FloatArray(KaraokeGrid.INPUT)
        val right = FloatArray(KaraokeGrid.INPUT)
        val start = KaraokeGrid.startFrame(chunk, rate)
        val length = (KaraokeGrid.startFrame(chunk + 1, rate) - start).toInt()
        val sourceStart: Long
        val sourceLeft: FloatArray
        val sourceRight: FloatArray
        if (rate == KaraokeGrid.MODEL_RATE) {
            sourceStart = origin
            sourceLeft = FloatArray(KaraokeGrid.INPUT)
            sourceRight = FloatArray(KaraokeGrid.INPUT)
            song.read(sourceStart, sourceLeft, sourceRight)
            sourceLeft.copyInto(left)
            sourceRight.copyInto(right)
        } else {
            val interpolator = down?.takeIf { it.first == rate }?.second
                ?: SincInterpolator(minOf(1.0, 1 / ratio) * 0.97).also { down = rate to it }
            sourceStart = Math.floorDiv(origin * rate, KaraokeGrid.MODEL_RATE.toLong()) - interpolator.context
            val size = (KaraokeGrid.INPUT * ratio).toInt() + 2 * interpolator.context + 2
            sourceLeft = FloatArray(size)
            sourceRight = FloatArray(size)
            song.read(sourceStart, sourceLeft, sourceRight)
            for (i in left.indices) {
                val position = (origin + i) * ratio - sourceStart
                left[i] = interpolator.at(sourceLeft, position)
                right[i] = interpolator.at(sourceRight, position)
            }
        }
        separator.vocals(left, right)
        val interpolator = if (rate == KaraokeGrid.MODEL_RATE) {
            null
        } else {
            up?.takeIf { it.first == rate }?.second ?: SincInterpolator(minOf(1.0, ratio) * 0.97).also { up = rate to it }
        }
        val result = SeparatedChunk(start, FloatArray(length), FloatArray(length), FloatArray(length), FloatArray(length))
        for (i in 0 until length) {
            val at = (start - sourceStart).toInt() + i
            val vocalLeft: Float
            val vocalRight: Float
            if (interpolator == null) {
                vocalLeft = left[at]
                vocalRight = right[at]
            } else {
                val position = (start + i) / ratio - origin
                vocalLeft = interpolator.at(left, position)
                vocalRight = interpolator.at(right, position)
            }
            result.vocalLeft[i] = vocalLeft
            result.vocalRight[i] = vocalRight
            // Subtracting from the untouched song keeps everything the model does not hear (highs).
            result.musicLeft[i] = sourceLeft[at] - vocalLeft
            result.musicRight[i] = sourceRight[at] - vocalRight
        }
        return result
    }
}
