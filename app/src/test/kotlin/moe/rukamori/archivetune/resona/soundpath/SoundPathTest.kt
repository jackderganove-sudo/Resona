package moe.rukamori.archivetune.resona.soundpath

import moe.rukamori.archivetune.resona.speakers.EqSnapshot
import moe.rukamori.archivetune.resona.speakers.OutputKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundPathTest {
    private val plain = SoundPathInput(sourceName = "YouTube Music", sampleRate = 48_000, channels = 2, outputRate = 48_000, outputName = "Pixel")

    private inline fun <reified T : SoundStep> SoundPath.step() = steps.filterIsInstance<T>().single()

    @Test
    fun `nothing switched on changes nothing`() {
        val path = SoundPath.of(plain)
        assertEquals(0, path.changes)
        assertEquals(SoundEffectOff.entries, path.off)
        assertTrue(path.steps.first() is SoundStep.Source)
        assertTrue(path.steps.last() is SoundStep.Output)
    }

    @Test
    fun `counts what changes the sound, in order`() {
        val path =
            SoundPath.of(
                plain.copy(
                    sampleRate = 44_100,
                    speed = 1.25f,
                    normalize = true,
                    normalizeFactor = 0.5f,
                    boostDb = 6,
                    outputKind = OutputKind.BLUETOOTH,
                ),
            )
        assertEquals(
            listOf(
                SoundStep.TempoPitch(1.25f, 1f),
                SoundStep.Normalize(-6.0206f),
                SoundStep.VolumeBoost(6),
                SoundStep.Resampled(44_100, 48_000),
                SoundStep.Output(OutputKind.BLUETOOTH, "Pixel"),
            ).map { it::class },
            path.steps.filter { it.changes }.map { it::class },
        )
        assertEquals(-6.02f, path.step<SoundStep.Normalize>().db, 0.01f)
    }

    @Test
    fun `a flat equalizer has no effect`() {
        val path = SoundPath.of(plain.copy(eq = EqSnapshot(enabled = true, bandLevelsMb = listOf(0, 0, 0), bassBoostEnabled = true)))
        assertTrue(SoundEffectOff.EQUALIZER in path.off)
        assertEquals(0, path.changes)
    }

    @Test
    fun `equalizer with headroom, bass and surround`() {
        val eq =
            EqSnapshot(
                enabled = true,
                bandLevelsMb = listOf(600, 0, -300),
                autoHeadroomEnabled = true,
                bassBoostEnabled = true,
                bassBoostStrength = 400,
                virtualizerEnabled = true,
                virtualizerStrength = 1_000,
            )
        val path = SoundPath.of(plain.copy(eq = eq))
        assertEquals(SoundStep.Equalizer(-3f, 6f, -6f), path.step<SoundStep.Equalizer>())
        assertEquals(SoundStep.BassBoost(40), path.step<SoundStep.BassBoost>())
        assertEquals(SoundStep.Surround(100), path.step<SoundStep.Surround>())
        assertFalse(SoundEffectOff.EQUALIZER in path.off)
        assertEquals(0, SoundPath.of(plain.copy(eq = eq.copy(enabled = false))).changes)
    }

    @Test
    fun `bit-perfect and casting skip the effects`() {
        val loud = plain.copy(boostDb = 6, speed = 2f)
        val exact = SoundPath.of(loud.copy(bitPerfect = SoundPathInput.BitPerfect("DAC", true, 96_000, 24)))
        assertEquals(0, exact.changes)
        assertEquals(3, exact.steps.size)
        assertEquals(1, SoundPath.of(loud.copy(bitPerfect = SoundPathInput.BitPerfect("DAC", false, 96_000, 24))).changes)
        assertEquals(SoundStep.Cast, SoundPath.of(loud.copy(casting = true)).steps.last())
    }
}
