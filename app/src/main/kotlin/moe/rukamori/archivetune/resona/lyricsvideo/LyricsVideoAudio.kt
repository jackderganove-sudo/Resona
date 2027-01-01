/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.lyricsvideo

import kotlin.math.roundToInt

/** Sound helpers of the lyrics video, without Android so that they can be tested. */
internal object LyricsVideoAudio {
    private const val FADE_IN_SECONDS = 0.15f
    private const val FADE_OUT_SECONDS = 0.6f

    /** Straight lines between the samples; only needed for the rare songs with other rates. */
    fun resample(samples: FloatArray, from: Int, to: Int): FloatArray {
        if (from == to || samples.isEmpty()) return samples
        return FloatArray((samples.size.toLong() * to / from).toInt()) { i ->
            val position = i.toDouble() * from / to
            val index = position.toInt().coerceAtMost(samples.lastIndex)
            val next = samples[(index + 1).coerceAtMost(samples.lastIndex)]
            (samples[index] + (next - samples[index]) * (position - index)).toFloat()
        }
    }

    /** The passage starts and ends in the middle of a song, so it fades in and out. */
    fun fade(samples: FloatArray, rate: Int) {
        val fadeIn = (FADE_IN_SECONDS * rate).toInt().coerceAtMost(samples.size)
        for (i in 0 until fadeIn) samples[i] *= i.toFloat() / fadeIn
        val fadeOut = (FADE_OUT_SECONDS * rate).toInt().coerceAtMost(samples.size)
        for (i in 0 until fadeOut) samples[samples.lastIndex - i] *= i.toFloat() / fadeOut
    }

    fun toPcm16(sample: Float): Short = (sample * 32_767f).roundToInt().coerceIn(-32_768, 32_767).toShort()
}
