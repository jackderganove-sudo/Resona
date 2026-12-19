package moe.rukamori.archivetune.resona

import moe.rukamori.archivetune.playback.EqSettings
import moe.rukamori.archivetune.resona.boost.VolumeBoost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Volume booster: steps and the LoudnessEnhancer gain shared with the equalizer. */
class VolumeBoostTest {
    private fun eq(
        enabled: Boolean = false,
        outputGain: Boolean = false,
        outputGainMb: Int = 0,
        headroom: Boolean = false,
    ) = EqSettings(
        enabled = enabled,
        bandLevelsMb = emptyList(),
        outputGainEnabled = outputGain,
        outputGainMb = outputGainMb,
        bassBoostEnabled = false,
        bassBoostStrength = 0,
        virtualizerEnabled = false,
        virtualizerStrength = 0,
        autoHeadroomEnabled = headroom,
    )

    @Test
    fun clampsSteps() {
        assertEquals(0, VolumeBoost.clamp(-4))
        assertEquals(12, VolumeBoost.clamp(30))
        assertFalse(VolumeBoost.isOn(0))
        assertTrue(VolumeBoost.isOn(1))
    }

    @Test
    fun boostWorksWithEqualizerOff() {
        val off = eq(enabled = false, outputGain = true, outputGainMb = 900)
        assertEquals(600, VolumeBoost.targetGainMb(off, emptyList(), 6))
        assertTrue(VolumeBoost.enhancerEnabled(off, 6))
        assertFalse(VolumeBoost.enhancerEnabled(off, 0))
    }

    @Test
    fun boostAddsToEqualizerGain() {
        assertEquals(1100, VolumeBoost.targetGainMb(eq(enabled = true, outputGain = true, outputGainMb = 300), emptyList(), 8))
        // Automatic headroom subtracts the highest band boost first.
        assertEquals(200, VolumeBoost.targetGainMb(eq(enabled = true, headroom = true), listOf(-200, 400, 100), 6))
        assertTrue(VolumeBoost.enhancerEnabled(eq(enabled = true, headroom = true), 0))
    }
}
