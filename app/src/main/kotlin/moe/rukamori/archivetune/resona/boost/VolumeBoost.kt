package moe.rukamori.archivetune.resona.boost

import moe.rukamori.archivetune.playback.EqSettings

/**
 * Volume booster: amplifies Resona's own output beyond the system volume
 * (Off, +1 … +12 dB). Applied through the system LoudnessEnhancer on the
 * player's audio session, which compresses peaks instead of clipping. Shares
 * that effect with the equalizer's output gain / automatic headroom, so both
 * add up. Same steps and texts as the iPad's VolumeBoost.swift.
 */
object VolumeBoost {
    const val MAX_DB = 12

    fun clamp(db: Int): Int = db.coerceIn(0, MAX_DB)

    fun isOn(db: Int): Boolean = clamp(db) >= 1

    /** Equalizer part of the LoudnessEnhancer gain (as before the booster existed). */
    fun eqGainMb(settings: EqSettings, bandLevelsMb: List<Int>): Int {
        if (!settings.enabled) return 0
        return when {
            settings.autoHeadroomEnabled -> -(bandLevelsMb.maxOrNull()?.coerceAtLeast(0) ?: 0)
            settings.outputGainEnabled -> settings.outputGainMb.coerceIn(-1500, 1500)
            else -> 0
        }
    }

    /** Whether the equalizer alone wants the LoudnessEnhancer on. */
    fun eqWantsEnhancer(settings: EqSettings): Boolean =
        settings.enabled && (settings.autoHeadroomEnabled || settings.outputGainEnabled)

    /** Total LoudnessEnhancer target gain in millibel. */
    fun targetGainMb(
        settings: EqSettings,
        bandLevelsMb: List<Int>,
        boostDb: Int,
    ): Int = eqGainMb(settings, bandLevelsMb) + clamp(boostDb) * 100

    fun enhancerEnabled(
        settings: EqSettings,
        boostDb: Int,
    ): Boolean = eqWantsEnhancer(settings) || isOn(boostDb)
}
