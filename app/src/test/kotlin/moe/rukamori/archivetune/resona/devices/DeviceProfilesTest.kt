/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.devices

import android.view.KeyEvent
import moe.rukamori.archivetune.resona.speakers.AudioOutput
import moe.rukamori.archivetune.resona.speakers.OutputKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceProfilesTest {
    private val spaceOne = AudioOutput(OutputKind.BLUETOOTH, "Soundcore Space One")
    private val echo = AudioOutput(OutputKind.BLUETOOTH, "Echo Dot-6QU")

    private val profiles =
        DeviceProfileRules
            .update(emptyMap(), spaceOne) { it.copy(next = DeviceButtonAction.LIKE, autostart = DeviceAutostart.ON) }
            .let { all -> DeviceProfileRules.update(all, echo) { it.copy(lyricsDelayMs = 400, autostart = DeviceAutostart.OFF) } }

    @Test
    fun eachDeviceHasItsOwnSettings() {
        assertEquals(0, DeviceProfileRules.profileFor(profiles, spaceOne)?.lyricsDelayMs)
        assertEquals(400, DeviceProfileRules.profileFor(profiles, echo)?.lyricsDelayMs)
        assertNull(DeviceProfileRules.profileFor(profiles, AudioOutput(OutputKind.BLUETOOTH, "T25")))
        assertNull(DeviceProfileRules.profileFor(profiles, AudioOutput.BUILT_IN))
    }

    @Test
    fun savedSettingsSurviveAndUnknownValuesFallBack() {
        assertEquals(profiles, DeviceProfileRules.decode(DeviceProfileRules.encode(profiles)))
        assertEquals(emptyMap<String, DeviceProfile>(), DeviceProfileRules.decode(null))
        assertEquals(emptyMap<String, DeviceProfile>(), DeviceProfileRules.decode("broken"))
        val newer = """{"bluetooth:x":{"name":"X","next":"DANCE","later":1,"lyricsDelayMs":100}}"""
        assertEquals(DeviceProfile("X", lyricsDelayMs = 100), DeviceProfileRules.decode(newer)["bluetooth:x"])
    }

    @Test
    fun resetForgetsTheDevice() {
        val reset = DeviceProfileRules.update(profiles, echo) { DeviceProfile(it.name, it.kind) }
        assertEquals(setOf("bluetooth:soundcore space one"), reset.keys)
    }

    @Test
    fun delayStaysInRange() {
        val all = DeviceProfileRules.update(emptyMap(), echo) { it.copy(lyricsDelayMs = 99_999) }
        assertEquals(DeviceProfileRules.MAX_DELAY_MS, all.values.single().lyricsDelayMs)
    }

    @Test
    fun onlyNextAndPreviousChange() {
        val profile = DeviceProfileRules.profileFor(profiles, spaceOne)
        assertEquals(DeviceButtonAction.LIKE, DeviceProfileRules.actionFor(profile, KeyEvent.KEYCODE_MEDIA_NEXT))
        assertEquals(DeviceButtonAction.DEFAULT, DeviceProfileRules.actionFor(profile, KeyEvent.KEYCODE_MEDIA_PREVIOUS))
        assertEquals(DeviceButtonAction.DEFAULT, DeviceProfileRules.actionFor(profile, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        assertEquals(DeviceButtonAction.DEFAULT, DeviceProfileRules.actionFor(null, KeyEvent.KEYCODE_MEDIA_NEXT))
    }

    @Test
    fun autostartPerDevice() {
        assertEquals(DeviceAutostart.ON, DeviceProfileRules.autostart(profiles, listOf("Soundcore Space One")))
        // Renamed in Android's settings: either name finds it.
        assertEquals(DeviceAutostart.OFF, DeviceProfileRules.autostart(profiles, listOf("Küche", "Echo Dot-6QU")))
        assertEquals(DeviceAutostart.DEFAULT, DeviceProfileRules.autostart(profiles, listOf("T25")))
        assertEquals(DeviceAutostart.DEFAULT, DeviceProfileRules.autostart(profiles, emptyList()))
    }

    @Test
    fun listensOnlyWhenSomethingCanStart() {
        assertTrue(DeviceProfileRules.listensForDevices(profiles, defaultAutostart = false))
        assertTrue(DeviceProfileRules.listensForDevices(emptyMap(), defaultAutostart = true))
        assertFalse(DeviceProfileRules.listensForDevices(profiles - "bluetooth:soundcore space one", defaultAutostart = false))
    }

    @Test
    fun pageShowsCurrentFirstAndEveryDeviceOnce() {
        val shown = DeviceProfileRules.devices(echo, listOf("T25", "Echo Dot-6QU", "soundcore Space One"), profiles)
        assertEquals(listOf("Echo Dot-6QU", "soundcore Space One", "T25"), shown.map { it.name })
        assertEquals(emptyList<AudioOutput>(), DeviceProfileRules.devices(AudioOutput.BUILT_IN, emptyList(), emptyMap()))
    }
}
