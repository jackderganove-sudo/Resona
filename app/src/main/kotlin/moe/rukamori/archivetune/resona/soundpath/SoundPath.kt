/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.soundpath

import moe.rukamori.archivetune.resona.speakers.EqSnapshot
import moe.rukamori.archivetune.resona.speakers.OutputKind
import kotlin.math.abs
import kotlin.math.log10

/** Everything that can change the sound, read at one moment. */
data class SoundPathInput(
    val sourceName: String,
    val downloaded: Boolean = false,
    val quality: String? = null,
    val lossless: Boolean = false,
    val sampleRate: Int = 0,
    val channels: Int = 0,
    val casting: Boolean = false,
    val bitPerfect: BitPerfect? = null,
    /** Loudness of the vocals in percent while karaoke plays the separated song. */
    val karaokeVocals: Int? = null,
    val autoEq: String? = null,
    val autoEqStrength: Int = 0,
    val skipSilence: Boolean = false,
    val speed: Float = 1f,
    val pitch: Float = 1f,
    val normalize: Boolean = false,
    val normalizeFactor: Float = 1f,
    val appVolume: Float = 1f,
    val eq: EqSnapshot = EqSnapshot(),
    val boostDb: Int = 0,
    val crossfadeSeconds: Int = 0,
    val systemVolume: Int = 0,
    val systemVolumeMax: Int = 0,
    val outputRate: Int = 0,
    val outputKind: OutputKind = OutputKind.BUILT_IN,
    val outputName: String = "",
) {
    data class BitPerfect(val device: String, val exact: Boolean, val sampleRate: Int, val bits: Int)
}

/** A station between the source and the ear. [changes] = the sound leaves it different than it came. */
sealed interface SoundStep {
    val changes: Boolean get() = true

    data class Source(val name: String, val downloaded: Boolean, val quality: String?, val lossless: Boolean) : SoundStep {
        override val changes get() = false
    }

    data class Decoded(val sampleRate: Int, val channels: Int) : SoundStep {
        override val changes get() = false
    }

    data class Karaoke(val vocals: Int) : SoundStep

    data class AutoEq(val profile: String, val strength: Int) : SoundStep

    data object SkipSilence : SoundStep

    data class TempoPitch(val speed: Float, val pitch: Float) : SoundStep

    data class Normalize(val db: Float) : SoundStep

    data class AppVolume(val percent: Int) : SoundStep

    /** Strongest cut and boost of the bands, and the level set together with them, in dB. */
    data class Equalizer(val lowestDb: Float, val highestDb: Float, val levelDb: Float) : SoundStep

    data class BassBoost(val percent: Int) : SoundStep

    data class Surround(val percent: Int) : SoundStep

    data class VolumeBoost(val db: Int) : SoundStep

    /** Only where two songs meet. */
    data class Crossfade(val seconds: Int) : SoundStep {
        override val changes get() = false
    }

    data class SystemVolume(val level: Int, val max: Int) : SoundStep {
        override val changes get() = false
    }

    data class Resampled(val from: Int, val to: Int) : SoundStep

    data class BitPerfect(val exact: Boolean, val sampleRate: Int, val bits: Int) : SoundStep {
        override val changes get() = !exact
    }

    data class Output(val kind: OutputKind, val name: String) : SoundStep {
        /** Bluetooth compresses the sound once more. */
        override val changes get() = kind == OutputKind.BLUETOOTH
    }

    /** Speakers in the network fetch the song themselves. */
    data object Cast : SoundStep {
        override val changes get() = false
    }
}

/** What could change the sound but does not right now. */
enum class SoundEffectOff { KARAOKE, AUTO_EQ, SKIP_SILENCE, TEMPO_PITCH, NORMALIZE, EQUALIZER, VOLUME_BOOST, CROSSFADE }

data class SoundPath(
    val steps: List<SoundStep>,
    val off: List<SoundEffectOff>,
) {
    val changes: Int get() = steps.count { it.changes }

    companion object {
        /** Stations in the order the sound passes them. */
        fun of(input: SoundPathInput): SoundPath {
            val source = SoundStep.Source(input.sourceName, input.downloaded, input.quality, input.lossless)
            // Neither of the two passes through the app's or the phone's effects.
            if (input.casting) return SoundPath(listOf(source, SoundStep.Cast), emptyList())
            input.bitPerfect?.let {
                return SoundPath(
                    listOf(source, SoundStep.BitPerfect(it.exact, it.sampleRate, it.bits), SoundStep.Output(OutputKind.HEADPHONES, it.device)),
                    emptyList(),
                )
            }

            val steps = mutableListOf<SoundStep>(source)
            val off = mutableListOf<SoundEffectOff>()
            fun add(effect: SoundEffectOff, vararg found: SoundStep?) {
                val active = found.filterNotNull()
                if (active.isEmpty()) off += effect else steps += active
            }
            if (input.sampleRate > 0) steps += SoundStep.Decoded(input.sampleRate, input.channels)
            add(SoundEffectOff.KARAOKE, input.karaokeVocals?.let(SoundStep::Karaoke))
            add(SoundEffectOff.AUTO_EQ, input.autoEq?.takeIf { input.autoEqStrength > 0 }?.let { SoundStep.AutoEq(it, input.autoEqStrength) })
            add(SoundEffectOff.SKIP_SILENCE, SoundStep.SkipSilence.takeIf { input.skipSilence })
            add(
                SoundEffectOff.TEMPO_PITCH,
                SoundStep.TempoPitch(input.speed, input.pitch).takeIf { abs(input.speed - 1f) > 0.001f || abs(input.pitch - 1f) > 0.001f },
            )
            add(SoundEffectOff.NORMALIZE, normalization(input))
            if (input.appVolume < 0.995f) steps += SoundStep.AppVolume((input.appVolume * 100).toInt().coerceIn(0, 100))
            add(SoundEffectOff.EQUALIZER, *equalizer(input.eq).toTypedArray())
            add(SoundEffectOff.VOLUME_BOOST, SoundStep.VolumeBoost(input.boostDb).takeIf { input.boostDb > 0 })
            add(SoundEffectOff.CROSSFADE, SoundStep.Crossfade(input.crossfadeSeconds).takeIf { input.crossfadeSeconds > 0 })
            if (input.systemVolumeMax > 0) steps += SoundStep.SystemVolume(input.systemVolume, input.systemVolumeMax)
            if (input.sampleRate > 0 && input.outputRate > 0 && input.sampleRate != input.outputRate) {
                steps += SoundStep.Resampled(input.sampleRate, input.outputRate)
            }
            steps += SoundStep.Output(input.outputKind, input.outputName)
            return SoundPath(steps, off)
        }

        /** Null also when the song already has the wanted loudness. */
        private fun normalization(input: SoundPathInput): SoundStep.Normalize? {
            if (!input.normalize || input.normalizeFactor <= 0f) return null
            val db = 20f * log10(input.normalizeFactor)
            return SoundStep.Normalize(db).takeIf { abs(db) >= 0.05f }
        }

        private fun equalizer(eq: EqSnapshot): List<SoundStep> {
            if (!eq.enabled) return emptyList()
            val lowest = (eq.bandLevelsMb.minOrNull() ?: 0).coerceAtMost(0)
            val highest = (eq.bandLevelsMb.maxOrNull() ?: 0).coerceAtLeast(0)
            val level =
                when {
                    eq.autoHeadroomEnabled -> -highest
                    eq.outputGainEnabled -> eq.outputGainMb
                    else -> 0
                }
            return listOfNotNull(
                SoundStep.Equalizer(lowest / 100f, highest / 100f, level / 100f).takeIf { lowest != 0 || highest != 0 || level != 0 },
                SoundStep.BassBoost(eq.bassBoostStrength / 10).takeIf { eq.bassBoostEnabled && eq.bassBoostStrength > 0 },
                SoundStep.Surround(eq.virtualizerStrength / 10).takeIf { eq.virtualizerEnabled && eq.virtualizerStrength > 0 },
            )
        }
    }
}
