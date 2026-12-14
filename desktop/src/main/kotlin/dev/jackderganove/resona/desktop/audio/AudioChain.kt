package dev.jackderganove.resona.desktop.audio

import kotlinx.serialization.Serializable
import moe.rukamori.archivetune.resona.autoeq.AutoEqFilterType
import moe.rukamori.archivetune.resona.autoeq.AutoEqProfile
import java.util.Locale

/**
 * Equaliser setting of one output device: 10-band graphic EQ (same bands as Android's
 * built-in EQ preset view), optional AutoEq profile (parametric, bundle line format) and
 * its strength, plus a preamp. Everything becomes an mpv `af` chain of lavfi filters.
 */
@Serializable
data class EqSetting(
    val enabled: Boolean = false,
    val bandsDb: List<Double> = List(BANDS.size) { 0.0 },
    val preampDb: Double = 0.0,
    /** AutoEqProfile.toLine(), or null. */
    val autoEq: String? = null,
    val autoEqStrength: Double = 1.0,
) {
    val profile: AutoEqProfile? get() = autoEq?.let(AutoEqProfile::parseLine)

    val isFlat: Boolean get() = !enabled || (bandsDb.all { it == 0.0 } && preampDb == 0.0 && autoEq == null)

    companion object {
        val BANDS = listOf(31.0, 62.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)

        val PRESETS: Map<String, List<Double>> =
            linkedMapOf(
                "flat" to List(10) { 0.0 },
                "bass" to listOf(6.0, 5.0, 4.0, 2.0, 0.5, 0.0, 0.0, 0.0, 0.0, 0.0),
                "treble" to listOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.5, 2.0, 3.5, 4.5, 5.0),
                "vocal" to listOf(-2.0, -2.0, -1.0, 1.0, 3.0, 3.5, 3.0, 1.5, 0.0, -1.0),
                "loudness" to listOf(5.0, 4.0, 2.0, 0.0, -1.0, 0.0, 0.0, 1.0, 3.0, 4.0),
                "electronic" to listOf(4.5, 4.0, 1.0, 0.0, -2.0, 1.5, 0.5, 1.0, 4.0, 5.0),
            )
    }
}

/** Speed and pitch (1.0 = unchanged); pitch is applied with rubberband when mpv has it. */
data class Tempo(val speed: Double = 1.0, val pitch: Double = 1.0) {
    val isDefault get() = speed == 1.0 && pitch == 1.0
}

object AudioChain {
    private fun f(v: Double) = String.format(Locale.ROOT, "%.3f", v).trimEnd('0').trimEnd('.').ifEmpty { "0" }

    /** lavfi filters for [eq] (empty when flat). Order: preamp, AutoEq, graphic bands. */
    fun eqFilters(eq: EqSetting): List<String> {
        if (eq.isFlat) return emptyList()
        val out = ArrayList<String>()
        val profile = eq.profile
        val strength = eq.autoEqStrength.coerceIn(0.0, 1.0)
        // Headroom instead of a limiter (alimiter stalls mpv's audio chain): the largest boost of
        // the graphic bands is taken off up front, like Android's built-in EQ does.
        val headroom = eq.bandsDb.maxOrNull()?.coerceAtLeast(0.0) ?: 0.0
        val pre = eq.preampDb + (profile?.preampDb ?: 0.0) * strength - headroom
        if (pre != 0.0) out += "volume=${f(pre)}dB"
        if (profile != null && strength > 0) {
            for (flt in profile.filters) {
                val g = flt.gainDb * strength
                if (g == 0.0) continue
                out +=
                    when (flt.type) {
                        AutoEqFilterType.PEAK -> "equalizer=f=${f(flt.frequencyHz)}:t=q:w=${f(flt.q)}:g=${f(g)}"
                        AutoEqFilterType.LOW_SHELF -> "lowshelf=f=${f(flt.frequencyHz)}:t=q:w=${f(flt.q)}:g=${f(g)}"
                        AutoEqFilterType.HIGH_SHELF -> "highshelf=f=${f(flt.frequencyHz)}:t=q:w=${f(flt.q)}:g=${f(g)}"
                    }
            }
        }
        EqSetting.BANDS.forEachIndexed { i, fc ->
            val g = eq.bandsDb.getOrElse(i) { 0.0 }
            if (g != 0.0) out += "equalizer=f=${f(fc)}:t=o:w=1:g=${f(g)}"
        }
        return out
    }

    /**
     * Full mpv `af` value. Speed is set via mpv's `speed` property (scaletempo2 keeps the pitch);
     * a pitch change adds rubberband (pitch-scale), which mpv on Arch is built with.
     */
    fun af(eq: EqSetting, tempo: Tempo, rubberband: Boolean, pulse: Boolean = false): String {
        val parts = ArrayList<String>()
        val eqf = eqFilters(eq)
        if (eqf.isNotEmpty()) parts += "lavfi=[" + eqf.joinToString(",") + "]"
        if (tempo.pitch != 1.0 && rubberband) parts += "rubberband=pitch-scale=${f(tempo.pitch)}"
        // Level meter for the cover pulse: astats passes the audio through unchanged and
        // publishes the RMS level per frame (read via af-metadata/pulse).
        if (pulse) parts += "@pulse:lavfi=[$PULSE]"
        return parts.joinToString(",")
    }

    const val PULSE = "astats=metadata=1:reset=1:measure_perchannel=none:measure_overall=RMS_level"

    /** RMS level in dB from `af-metadata/pulse` ({"lavfi.astats.Overall.RMS_level":"-18.2"}). */
    fun pulseDb(meta: String?): Double? {
        if (meta == null) return null
        val v = Regex("""RMS_level"\s*:\s*"(-?[0-9.]+|-inf)""").find(meta)?.groupValues?.get(1) ?: return null
        return if (v == "-inf") -120.0 else v.toDoubleOrNull()
    }

    /**
     * Without rubberband the pitch is faked by speed (like a turntable): pitch × speed,
     * then pitch correction off. Returns (mpv speed, audio-pitch-correction).
     */
    fun speedFor(tempo: Tempo, rubberband: Boolean): Pair<Double, Boolean> =
        if (tempo.pitch == 1.0 || rubberband) tempo.speed to true else (tempo.speed * tempo.pitch) to false
}
