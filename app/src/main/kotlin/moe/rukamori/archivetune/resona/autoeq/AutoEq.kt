/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.autoeq

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * AutoEq headphone profiles (round 16, data: github.com/jaakkopasanen/AutoEq, MIT – see
 * CREDITS.md). Only parametric EQ results: low shelf, peaking and high shelf filters
 * plus a preamp. Same rules as the iPad's AutoEq.swift. Pure Kotlin, unit-tested.
 */
enum class AutoEqFilterType(val code: Char) {
    LOW_SHELF('L'),
    PEAK('P'),
    HIGH_SHELF('H'),
    ;

    companion object {
        fun of(code: Char): AutoEqFilterType? = entries.firstOrNull { it.code == code }
    }
}

data class AutoEqFilter(val type: AutoEqFilterType, val frequencyHz: Double, val gainDb: Double, val q: Double)

data class AutoEqProfile(
    val name: String,
    val source: String,
    val preampDb: Double,
    val filters: List<AutoEqFilter>,
) {
    /** Bundle line format (stored in the EQ preferences, per output device). */
    fun toLine(): String =
        "${name.replace('|', '/')}|${source.replace('|', '/')}|$preampDb|" +
            filters.joinToString(",") { "${it.type.code} ${it.frequencyHz} ${it.gainDb} ${it.q}" }

    companion object {
        /** One bundle line: `name|source|preamp|T fc gain q,T fc gain q,...` (null if malformed). */
        fun parseLine(line: String): AutoEqProfile? {
            if (line.isBlank() || line.startsWith("#")) return null
            val parts = line.split('|')
            if (parts.size != 4) return null
            val filters = parts[3].split(',').mapNotNull { spec ->
                val f = spec.trim().split(' ')
                if (f.size != 4 || f[0].length != 1) return@mapNotNull null
                val type = AutoEqFilterType.of(f[0][0]) ?: return@mapNotNull null
                val fc = f[1].toDoubleOrNull() ?: return@mapNotNull null
                val gain = f[2].toDoubleOrNull() ?: return@mapNotNull null
                val q = f[3].toDoubleOrNull() ?: return@mapNotNull null
                if (fc <= 0 || q <= 0) null else AutoEqFilter(type, fc, gain, q)
            }
            if (filters.isEmpty()) return null
            return AutoEqProfile(parts[0], parts[1], parts[2].toDoubleOrNull() ?: 0.0, filters)
        }

        /** AutoEq's own ParametricEQ.txt (online fetch for models missing from the bundle). */
        fun parseParametricEqText(name: String, source: String, text: String): AutoEqProfile? {
            val preamp = Regex("""Preamp:\s*(-?[\d.]+)\s*dB""").find(text)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
            val filters = Regex("""Filter\s+\d+:\s+ON\s+(LSC|PK|HSC|LS|HS|PEQ)\s+Fc\s+([\d.]+)\s+Hz\s+Gain\s+(-?[\d.]+)\s+dB\s+Q\s+([\d.]+)""")
                .findAll(text).mapNotNull { m ->
                    val (kind, fc, gain, q) = m.destructured
                    val type = when (kind) {
                        "LSC", "LS" -> AutoEqFilterType.LOW_SHELF
                        "HSC", "HS" -> AutoEqFilterType.HIGH_SHELF
                        else -> AutoEqFilterType.PEAK
                    }
                    AutoEqFilter(type, fc.toDouble(), gain.toDouble(), q.toDouble()).takeIf { it.frequencyHz > 0 && it.q > 0 }
                }.toList()
            return if (filters.isEmpty()) null else AutoEqProfile(name, source, preamp, filters)
        }
    }
}

/** Normalised biquad (a0 = 1): y = b0·x + b1·x1 + b2·x2 − a1·y1 − a2·y2. */
data class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
    /** Magnitude in dB at [frequencyHz] for [sampleRate]. */
    fun magnitudeDb(frequencyHz: Double, sampleRate: Double): Double {
        val w = 2 * PI * frequencyHz / sampleRate
        val c1 = cos(w)
        val s1 = sin(w)
        val c2 = cos(2 * w)
        val s2 = sin(2 * w)
        val nr = b0 + b1 * c1 + b2 * c2
        val ni = -(b1 * s1 + b2 * s2)
        val dr = 1 + a1 * c1 + a2 * c2
        val di = -(a1 * s1 + a2 * s2)
        val num = nr * nr + ni * ni
        val den = dr * dr + di * di
        return 10 * log10(max(num, 1e-30) / max(den, 1e-30))
    }
}

object AutoEqMath {
    /** RBJ Audio EQ Cookbook coefficients (the filters AutoEq designs for). */
    fun biquad(filter: AutoEqFilter, gainDb: Double, sampleRate: Double): Biquad {
        val fc = min(filter.frequencyHz, sampleRate * 0.45)
        val a = 10.0.pow(gainDb / 40)
        val w0 = 2 * PI * fc / sampleRate
        val cw = cos(w0)
        val alpha = sin(w0) / (2 * filter.q)
        val b0: Double
        val b1: Double
        val b2: Double
        val a0: Double
        val a1: Double
        val a2: Double
        when (filter.type) {
            AutoEqFilterType.PEAK -> {
                b0 = 1 + alpha * a; b1 = -2 * cw; b2 = 1 - alpha * a
                a0 = 1 + alpha / a; a1 = -2 * cw; a2 = 1 - alpha / a
            }
            AutoEqFilterType.LOW_SHELF -> {
                val k = 2 * sqrt(a) * alpha
                b0 = a * ((a + 1) - (a - 1) * cw + k)
                b1 = 2 * a * ((a - 1) - (a + 1) * cw)
                b2 = a * ((a + 1) - (a - 1) * cw - k)
                a0 = (a + 1) + (a - 1) * cw + k
                a1 = -2 * ((a - 1) + (a + 1) * cw)
                a2 = (a + 1) + (a - 1) * cw - k
            }
            AutoEqFilterType.HIGH_SHELF -> {
                val k = 2 * sqrt(a) * alpha
                b0 = a * ((a + 1) + (a - 1) * cw + k)
                b1 = -2 * a * ((a - 1) + (a + 1) * cw)
                b2 = a * ((a + 1) + (a - 1) * cw - k)
                a0 = (a + 1) - (a - 1) * cw + k
                a1 = 2 * ((a - 1) - (a + 1) * cw)
                a2 = (a + 1) - (a - 1) * cw - k
            }
        }
        return Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    /** Filters of [profile] at [strength] (0…1): every gain scaled, so 0 % is flat. */
    fun biquads(profile: AutoEqProfile, strength: Double, sampleRate: Double): List<Biquad> {
        val s = strength.coerceIn(0.0, 1.0)
        return profile.filters.map { biquad(it, it.gainDb * s, sampleRate) }
    }

    /** Combined response in dB at [frequencyHz] (without preamp). */
    fun responseDb(profile: AutoEqProfile, strength: Double, frequencyHz: Double, sampleRate: Double = 48_000.0): Double =
        biquads(profile, strength, sampleRate).sumOf { it.magnitudeDb(frequencyHz, sampleRate) }

    /** Log-spaced frequencies 20 Hz … 20 kHz, [perOctave] points per octave. */
    fun frequencyGrid(perOctave: Int = 24): List<Double> {
        val octaves = ln(20_000.0 / 20.0) / ln(2.0)
        val n = (octaves * perOctave).toInt()
        return (0..n).map { 20.0 * 2.0.pow(it.toDouble() / perOctave) }
    }

    /**
     * Preamp against clipping: minus the highest boost of the combined curve (never
     * positive). At 100 % this matches AutoEq's own preamp within a fraction of a dB.
     */
    fun preampDb(profile: AutoEqProfile, strength: Double, sampleRate: Double = 48_000.0): Double {
        val peak = frequencyGrid().maxOf { responseDb(profile, strength, it, sampleRate) }
        return -max(0.0, peak)
    }
}

/**
 * Finds the AutoEq model for an output name ("Soundcore Space One", "LE_WH-1000XM5",
 * "Galaxy Buds2 Pro (1A2B)") by fuzzy matching on normalised names.
 */
object AutoEqMatcher {
    private val fillers = setOf(
        "le", "bt", "ble", "tws", "the", "my", "headphones", "headphone", "headset", "earbuds",
        "earphones", "wireless", "bluetooth", "stereo", "audio", "hands", "free", "handsfree",
    )
    private val variant = Regex("""\(([^)]*)\)""")

    /** Short forms in device names → AutoEq's spelling. */
    private val aliases = mapOf("qc" to "quietcomfort", "mtw" to "momentumtruewireless")

    /** Lower-case alphanumeric tokens; "WH-1000XM5" → "wh1000xm5", "Buds2" stays one token. */
    fun tokens(name: String): List<String> =
        name.lowercase()
            .replace(variant, " ")
            .replace(Regex("""(?<=[a-z0-9])[-.](?=[a-z0-9])"""), "")
            .split(Regex("""[^a-z0-9]+"""))
            .filter { it.isNotEmpty() && it !in fillers }
            .map { aliases[it] ?: it }

    private fun collapsed(tokens: List<String>) = tokens.joinToString("")

    /**
     * Score 0…1: every device token must occur in the model (equal, or the model's
     * collapsed name contains the device's collapsed name); extra model words (brand,
     * variants) lower the score a little so the closest name wins.
     */
    fun score(deviceName: String, model: String): Double {
        val device = tokens(deviceName)
        if (device.isEmpty()) return 0.0
        val modelTokens = tokens(model)
        if (modelTokens.isEmpty()) return 0.0
        val deviceCollapsed = collapsed(device)
        val modelCollapsed = collapsed(modelTokens)
        var fuzzy = 0
        val matched = if (modelCollapsed.contains(deviceCollapsed)) {
            device.size
        } else {
            device.count { token ->
                // Prefixes count ("quietcomfort" for "quiet…") only with the same digits: "buds2" is not "buds".
                val exact = modelTokens.any {
                    it == token || (
                        token.length >= 4 && it.length >= 4 && (it.startsWith(token) || token.startsWith(it)) &&
                            it.filter(Char::isDigit) == token.filter(Char::isDigit)
                        )
                }
                val typo = !exact && token.length >= 5 && modelTokens.any { near(it, token) }
                if (typo) fuzzy++
                exact || typo
            }
        }
        val coverage = matched.toDouble() / device.size
        if (coverage < 1.0) return coverage * 0.5
        // Extra length in the model name (brand, "(ANC On)") costs a little, a typo more.
        val extra = max(0, modelCollapsed.length - deviceCollapsed.length).toDouble()
        val variantPenalty = if (variant.containsMatchIn(model)) 0.02 else 0.0
        val formPenalty = if (formFactor(deviceName) != null && formFactor(model) != null && formFactor(deviceName) != formFactor(model)) 0.1 else 0.0
        return 1.0 - min(0.3, extra / 100.0) - variantPenalty - 0.1 * fuzzy - formPenalty
    }

    /** "Headphones" vs "Earbuds" in a name (filler words for matching, but they must not contradict). */
    private fun formFactor(name: String): Char? {
        val lower = name.lowercase()
        return when {
            Regex("""\b(headphones?|headset|over-ear)\b""").containsMatchIn(lower) -> 'H'
            Regex("""\b(earbuds?|earphones?|in-ear|iem)\b""").containsMatchIn(lower) -> 'E'
            else -> null
        }
    }

    /** Edit distance ≤ 1 (typos, "xm5" vs "xm4" is NOT near because digits must match). */
    private fun near(a: String, b: String): Boolean {
        if (abs(a.length - b.length) > 1) return false
        if (a.filter(Char::isDigit) != b.filter(Char::isDigit)) return false
        var i = 0
        var j = 0
        var edits = 0
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) { i++; j++; continue }
            if (++edits > 1) return false
            when {
                a.length > b.length -> i++
                a.length < b.length -> j++
                else -> { i++; j++ }
            }
        }
        return edits + (a.length - i) + (b.length - j) <= 1
    }

    /** Best matches (score ≥ [minScore]), best first. */
    fun <T> best(deviceName: String, models: List<T>, name: (T) -> String, limit: Int = 5, minScore: Double = 0.7): List<Pair<T, Double>> =
        models.asSequence()
            .map { it to score(deviceName, name(it)) }
            .filter { it.second >= minScore }
            .sortedByDescending { it.second }
            .take(limit)
            .toList()

    /** Search box: every typed word must occur (prefix) in the model name, shortest name first. */
    fun <T> search(query: String, models: List<T>, name: (T) -> String, limit: Int = 50): List<T> {
        val words = query.lowercase().split(Regex("""\s+""")).map { it.replace(Regex("""[^a-z0-9]"""), "") }.filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return models.asSequence()
            .filter { model ->
                val lower = name(model).lowercase()
                val collapsedName = lower.replace(Regex("""[^a-z0-9]"""), "")
                words.all { collapsedName.contains(it) }
            }
            .sortedBy { name(it).length }
            .take(limit)
            .toList()
    }
}
