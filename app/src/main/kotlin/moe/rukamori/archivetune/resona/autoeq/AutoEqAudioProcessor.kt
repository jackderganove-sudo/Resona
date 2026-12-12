/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.autoeq

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Round 16: the AutoEq profile of the current output, applied as the exact biquad
 * cascade AutoEq designed (low/high shelves + peaks) plus the preamp against
 * clipping. The system Equalizer (5 fixed bands) and DynamicsProcessing (band edges,
 * no Q) can only approximate those curves, so it runs here, in the player's own
 * audio chain (offload is off for it anyway). Costs ~10 biquads per channel and
 * frame; nothing when no profile is active.
 */
@OptIn(UnstableApi::class)
class AutoEqAudioProcessor : BaseAudioProcessor() {
    private var appliedVersion = -1
    private var appliedRate = 0
    private var coefficients = DoubleArray(0) // b0 b1 b2 a1 a2 per filter
    private var gain = 1.0
    private var state = DoubleArray(0) // x1 x2 y1 y2 per filter and channel
    private var active = false

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> inputAudioFormat
            else -> AudioFormat.NOT_SET
        }

    private fun refresh(rate: Int, channels: Int) {
        val setting = ResonaAutoEq.current
        if (setting.version == appliedVersion && rate == appliedRate && state.size == coefficients.size / 5 * 4 * channels) return
        appliedVersion = setting.version
        appliedRate = rate
        val profile = setting.profile
        if (profile == null || setting.strength <= 0.0 || rate <= 0) {
            active = false
            coefficients = DoubleArray(0)
            state = DoubleArray(0)
            gain = 1.0
            return
        }
        val chain = AutoEqMath.biquads(profile, setting.strength, rate.toDouble())
        coefficients = DoubleArray(chain.size * 5).also { c ->
            chain.forEachIndexed { i, b ->
                c[i * 5] = b.b0; c[i * 5 + 1] = b.b1; c[i * 5 + 2] = b.b2; c[i * 5 + 3] = b.a1; c[i * 5 + 4] = b.a2
            }
        }
        state = DoubleArray(chain.size * 4 * channels)
        gain = 10.0.pow(setting.preampDb / 20)
        active = true
    }

    private fun process(sample: Double, channel: Int): Double {
        var s = sample * gain
        val filters = coefficients.size / 5
        var k = channel * filters * 4
        for (f in 0 until filters) {
            val c = f * 5
            val y = coefficients[c] * s + coefficients[c + 1] * state[k] + coefficients[c + 2] * state[k + 1] -
                coefficients[c + 3] * state[k + 2] - coefficients[c + 4] * state[k + 3]
            state[k + 1] = state[k]; state[k] = s
            state[k + 3] = state[k + 2]; state[k + 2] = y
            s = y
            k += 4
        }
        return s
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val format = inputAudioFormat
        val channels = format.channelCount.coerceAtLeast(1)
        refresh(format.sampleRate, channels)
        val output = replaceOutputBuffer(remaining)
        if (!active) {
            output.put(inputBuffer)
            output.flip()
            return
        }
        var channel = 0
        if (format.encoding == C.ENCODING_PCM_16BIT) {
            while (inputBuffer.remaining() >= 2) {
                val y = process(inputBuffer.getShort() / 32_768.0, channel)
                output.putShort((y * 32_767.0).roundToInt().coerceIn(-32_768, 32_767).toShort())
                channel = if (channel + 1 == channels) 0 else channel + 1
            }
        } else {
            while (inputBuffer.remaining() >= 4) {
                output.putFloat(process(inputBuffer.getFloat().toDouble(), channel).toFloat())
                channel = if (channel + 1 == channels) 0 else channel + 1
            }
        }
        inputBuffer.position(inputBuffer.limit())
        output.flip()
    }

    override fun onFlush() {
        state.fill(0.0)
    }

    override fun onReset() {
        appliedVersion = -1
        appliedRate = 0
        coefficients = DoubleArray(0)
        state = DoubleArray(0)
        active = false
    }
}

/** The active AutoEq profile (set from the EQ preferences, read by every player's processor). */
object ResonaAutoEq {
    data class Setting(val profile: AutoEqProfile?, val strength: Double, val preampDb: Double, val version: Int)

    @Volatile
    var current = Setting(null, 0.0, 0.0, 0)
        private set

    @Synchronized
    fun set(profile: AutoEqProfile?, strengthPercent: Int) {
        val strength = (strengthPercent.coerceIn(0, 100)) / 100.0
        if (profile == current.profile && strength == current.strength) return
        val preamp = if (profile == null) 0.0 else AutoEqMath.preampDb(profile, strength)
        current = Setting(profile, strength, preamp, current.version + 1)
    }
}
