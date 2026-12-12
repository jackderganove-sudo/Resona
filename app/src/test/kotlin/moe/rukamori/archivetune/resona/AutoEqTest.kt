package moe.rukamori.archivetune.resona

import moe.rukamori.archivetune.resona.autoeq.AutoEqFilter
import moe.rukamori.archivetune.resona.autoeq.AutoEqFilterType
import moe.rukamori.archivetune.resona.autoeq.AutoEqMatcher
import moe.rukamori.archivetune.resona.autoeq.AutoEqMath
import moe.rukamori.archivetune.resona.autoeq.AutoEqProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** Round 16: AutoEq name matching and filter maths. */
class AutoEqTest {
    private val profiles: List<AutoEqProfile> by lazy {
        File("src/main/assets/autoeq/profiles.txt").readLines().mapNotNull(AutoEqProfile::parseLine)
    }

    private fun match(device: String): String? =
        AutoEqMatcher.best(device, profiles, { it.name }, limit = 1).firstOrNull()?.first?.name

    @Test
    fun bundleParsesCompletely() {
        val lines = File("src/main/assets/autoeq/profiles.txt").readLines().filter { !it.startsWith("#") && it.isNotBlank() }
        assertEquals(lines.size, profiles.size)
        assertTrue("bundle has ${profiles.size} profiles", profiles.size > 5_000)
    }

    @Test
    fun soundcoreSpaceOneIsRecognised() {
        assertEquals("Anker Soundcore Space One", match("Soundcore Space One"))
        assertEquals("Anker Soundcore Space One", match("soundcore space one"))
        assertEquals("Anker Soundcore Space One", match("LE_Soundcore Space One"))
        val profile = profiles.first { it.name == "Anker Soundcore Space One" }
        assertEquals("oratory1990", profile.source)
        assertTrue(profile.filters.isNotEmpty())
    }

    @Test
    fun commonBluetoothNamesFindTheirModel() {
        assertEquals("Sony WH-1000XM5", match("WH-1000XM5"))
        assertEquals("Sony WH-1000XM4", match("LE_WH-1000XM4"))
        assertEquals("Samsung Galaxy Buds2 Pro", match("Galaxy Buds2 Pro (1A2B)"))
        assertEquals("Sennheiser Momentum 4 Wireless", match("MOMENTUM 4"))
        assertEquals("Apple AirPods Pro", match("AirPods Pro"))
        assertEquals("Bose QuietComfort Ultra Headphones", match("Bose QC Ultra Headphones"))
    }

    @Test
    fun speakersAndUnknownDevicesGetNoProfile() {
        assertNull(match("Echo Dot"))
        assertNull(match("Pixel 11 Pro"))
        assertNull(match("Phone speaker"))
        assertNull(match("Car Multimedia"))
        // Digits must match: an XM3 is not an XM4.
        assertTrue(AutoEqMatcher.score("WH-1000XM3", "Sony WH-1000XM4") < 0.7)
    }

    @Test
    fun searchFindsByWords() {
        val hits = AutoEqMatcher.search("space one", profiles, { it.name })
        assertEquals("Anker Soundcore Space One", hits.first().name)
        assertTrue(AutoEqMatcher.search("", profiles, { it.name }).isEmpty())
    }

    @Test
    fun parsesAutoEqText() {
        // Invented values in AutoEq's file format.
        val text = "Preamp: -3.5 dB\nFilter 1: ON LSC Fc 105 Hz Gain 3.0 dB Q 0.70\nFilter 2: ON PK Fc 1000 Hz Gain -2.5 dB Q 1.41\n" +
            "Filter 3: ON HSC Fc 10000 Hz Gain 1.0 dB Q 0.70\n"
        val p = AutoEqProfile.parseParametricEqText("Test Model", "test", text)
        assertNotNull(p)
        assertEquals(-3.5, p!!.preampDb, 1e-9)
        assertEquals(listOf(AutoEqFilterType.LOW_SHELF, AutoEqFilterType.PEAK, AutoEqFilterType.HIGH_SHELF), p.filters.map { it.type })
        assertEquals(AutoEqProfile.parseLine("Test Model|test|-3.5|L 105 3 0.7,P 1000 -2.5 1.41,H 10000 1 0.7"), p)
        assertNull(AutoEqProfile.parseLine("broken|line"))
        assertEquals(p, AutoEqProfile.parseLine(p.toLine()))
    }

    @Test
    fun peakFilterHasItsGainAtCentreAndIsFlatFarAway() {
        val filter = AutoEqFilter(AutoEqFilterType.PEAK, 1_000.0, 6.0, 1.41)
        val bq = AutoEqMath.biquad(filter, 6.0, 48_000.0)
        assertEquals(6.0, bq.magnitudeDb(1_000.0, 48_000.0), 0.01)
        assertEquals(0.0, bq.magnitudeDb(20.0, 48_000.0), 0.05)
        assertEquals(0.0, bq.magnitudeDb(20_000.0, 48_000.0), 0.2)
    }

    @Test
    fun shelvesReachTheirGain() {
        val low = AutoEqMath.biquad(AutoEqFilter(AutoEqFilterType.LOW_SHELF, 105.0, -4.0, 0.7), -4.0, 48_000.0)
        assertEquals(-4.0, low.magnitudeDb(20.0, 48_000.0), 0.3)
        assertEquals(-2.0, low.magnitudeDb(105.0, 48_000.0), 0.05) // half the gain at fc
        assertEquals(0.0, low.magnitudeDb(5_000.0, 48_000.0), 0.05)
        val high = AutoEqMath.biquad(AutoEqFilter(AutoEqFilterType.HIGH_SHELF, 10_000.0, 3.0, 0.7), 3.0, 48_000.0)
        assertEquals(1.5, high.magnitudeDb(10_000.0, 48_000.0), 0.05)
        assertEquals(0.0, high.magnitudeDb(100.0, 48_000.0), 0.05)
    }

    @Test
    fun strengthScalesTheCurve() {
        val p = profiles.first { it.name == "Anker Soundcore Space One" }
        for (f in listOf(100.0, 494.0, 1_335.0, 3_318.0)) {
            val full = AutoEqMath.responseDb(p, 1.0, f)
            assertEquals(0.0, AutoEqMath.responseDb(p, 0.0, f), 1e-9)
            // Half strength ≈ half the dB (exact for a single filter, close for a cascade).
            assertEquals(full / 2, AutoEqMath.responseDb(p, 0.5, f), 0.35)
        }
        assertEquals(0.0, AutoEqMath.preampDb(p, 0.0), 1e-9)
        assertTrue(AutoEqMath.preampDb(p, 0.5) > AutoEqMath.preampDb(p, 1.0))
    }

    @Test
    fun preampMatchesAutoEqs() {
        // AutoEq's own preamp is minus the curve's highest boost; ours must agree.
        val sample = profiles.filterIndexed { i, _ -> i % 25 == 0 }
        val off = sample.count { abs(AutoEqMath.preampDb(it, 1.0) - it.preampDb) > 1.0 }
        assertTrue("$off of ${sample.size} preamps differ by more than 1 dB", off <= sample.size / 20)
        val space = profiles.first { it.name == "Anker Soundcore Space One" }
        assertEquals(space.preampDb, AutoEqMath.preampDb(space, 1.0), 0.6)
    }

    @Test
    fun biquadProcessingMatchesTheComputedResponse() {
        // Run a 1 kHz sine through the cascade (direct form I) and compare the level.
        val p = profiles.first { it.name == "Anker Soundcore Space One" }
        val rate = 48_000.0
        val chain = AutoEqMath.biquads(p, 1.0, rate)
        val x1 = DoubleArray(chain.size); val x2 = DoubleArray(chain.size)
        val y1 = DoubleArray(chain.size); val y2 = DoubleArray(chain.size)
        var sumIn = 0.0; var sumOut = 0.0
        val n = 48_000
        for (i in 0 until n) {
            val input = 0.25 * sin(2 * PI * 1_000.0 * i / rate)
            var s = input
            chain.forEachIndexed { k, b ->
                val y = b.b0 * s + b.b1 * x1[k] + b.b2 * x2[k] - b.a1 * y1[k] - b.a2 * y2[k]
                x2[k] = x1[k]; x1[k] = s; y2[k] = y1[k]; y1[k] = y
                s = y
            }
            if (i > n / 4) { sumIn += input * input; sumOut += s * s }
        }
        val measured = 10 * log10(sumOut / sumIn)
        assertEquals(AutoEqMath.responseDb(p, 1.0, 1_000.0, rate), measured, 0.1)
        assertTrue(sqrt(sumOut) > 0)
    }

    @Test
    fun onlineIndexLinesParse() {
        val entries = moe.rukamori.archivetune.resona.autoeq.AutoEqLibrary.parseIndex(
            "# Index\n- [Test Model (ANC On)](./Some%20Source/GRAS%20rig/Test%20Model%20(ANC%20On)) by Some Source on GRAS rig\n" +
                "- [Other](./src/in-ear/Other) by src\n",
        )
        assertEquals(2, entries.size)
        assertEquals("Test Model (ANC On)", entries[0].name)
        assertEquals("Some Source/GRAS rig/Test Model (ANC On)", entries[0].path)
        assertEquals("Some Source", entries[0].source)
        assertEquals("src", entries[1].source)
    }
}
