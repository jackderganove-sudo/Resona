package dev.jackderganove.resona.desktop

import dev.jackderganove.resona.desktop.audio.AudioChain
import dev.jackderganove.resona.desktop.audio.AutoEqBundle
import dev.jackderganove.resona.desktop.audio.EqSetting
import dev.jackderganove.resona.desktop.audio.OutputDevices
import dev.jackderganove.resona.desktop.audio.Tempo
import dev.jackderganove.resona.desktop.data.Track
import dev.jackderganove.resona.desktop.lyrics.AISync
import dev.jackderganove.resona.desktop.lyrics.LyricsParser
import dev.jackderganove.resona.desktop.lyrics.SyncLevel
import dev.jackderganove.resona.desktop.lyrics.Translator
import dev.jackderganove.resona.desktop.player.PlayQueue
import dev.jackderganove.resona.desktop.ui.SystemColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round 19 completion: desktop features that mirror Android (made-up lyrics only). */
class ParityTest {
    @Test
    fun eqChainFlatIsEmpty() {
        assertEquals("", AudioChain.af(EqSetting(), Tempo(), rubberband = true))
        assertEquals("", AudioChain.af(EqSetting(enabled = false, bandsDb = List(10) { 3.0 }), Tempo(), true))
    }

    @Test
    fun eqChainBandsAutoEqAndPitch() {
        val profile = "Test Phone|oratory1990|-4.5|P 100.0 3.0 0.7,L 105.0 5.0 0.7,H 10000.0 -2.0 0.7"
        val eq = EqSetting(enabled = true, bandsDb = listOf(2.0) + List(9) { 0.0 }, autoEq = profile, autoEqStrength = 0.5)
        val af = AudioChain.af(eq, Tempo(1.0, 1.25), rubberband = true)
        assertTrue(af, af.startsWith("lavfi=[volume=-4.25dB,"))
        assertTrue(af, af.contains("equalizer=f=100:t=q:w=0.7:g=1.5"))
        assertTrue(af, af.contains("lowshelf=f=105:t=q:w=0.7:g=2.5"))
        assertTrue(af, af.contains("highshelf=f=10000:t=q:w=0.7:g=-1"))
        assertTrue(af, af.contains("equalizer=f=31:t=o:w=1:g=2"))
        assertTrue(af, af.endsWith(",rubberband=pitch-scale=1.25"))
        assertTrue(AudioChain.af(EqSetting(), Tempo(), true, pulse = true).startsWith("@pulse:lavfi=[astats"))
    }

    @Test
    fun pitchWithoutRubberbandFallsBackToSpeed() {
        assertEquals(1.5 to false, AudioChain.speedFor(Tempo(1.25, 1.2), rubberband = false))
        assertEquals(1.25 to true, AudioChain.speedFor(Tempo(1.25, 1.2), rubberband = true))
        assertEquals(-18.25, AudioChain.pulseDb("""{"lavfi.astats.Overall.RMS_level":"-18.25"}""")!!, 0.0)
        assertEquals(-120.0, AudioChain.pulseDb("""{"lavfi.astats.Overall.RMS_level":"-inf"}""")!!, 0.0)
    }

    @Test
    fun outputDevicesPreferPipewire() {
        val json =
            """[{"name":"auto","description":"Autoselect device"},
            {"name":"pipewire","description":"Default (pipewire)"},
            {"name":"pipewire/alsa_output.pci.analog-stereo","description":"Built-in Audio Analog Stereo"},
            {"name":"pipewire/bluez_output.AA_BB.1","description":"soundcore Space One"},
            {"name":"pulse/alsa_output.pci.analog-stereo","description":"Built-in Audio Analog Stereo"},
            {"name":"alsa","description":"Default (alsa)"}]"""
        val list = OutputDevices.parse(json)
        assertEquals(listOf("auto", "pipewire/alsa_output.pci.analog-stereo", "pipewire/bluez_output.AA_BB.1"), list.map { it.name })
        assertEquals("bluez_output.AA_BB.1", OutputDevices.key("pipewire/bluez_output.AA_BB.1"))
        assertEquals(OutputDevices.key("pulse/x"), OutputDevices.key("pipewire/x"))
    }

    @Test
    fun outputDevicesOnMac() {
        val json =
            """[{"name":"auto","description":"Autoselect device"},
            {"name":"coreaudio/BuiltInSpeakerDevice","description":"MacBook Speakers"},
            {"name":"avfoundation/BuiltInSpeakerDevice","description":"MacBook Speakers"}]"""
        assertEquals(listOf("auto", "coreaudio/BuiltInSpeakerDevice"), OutputDevices.parse(json).map { it.name })
    }

    @Test
    fun autoEqBundleMatchesHeadphones() {
        assertTrue(AutoEqBundle.profiles.size > 1000)
        assertNotNull(AutoEqBundle.match("soundcore Space One"))
        assertFalse(AutoEqBundle.isHeadphoneLike("Built-in Audio Analog Stereo"))
        assertTrue(AutoEqBundle.isHeadphoneLike("soundcore Space One"))
    }

    @Test
    fun parsesLineAndWordSyncedLyrics() {
        val lrc = "[ti:Test]\n[00:01.00]la la la\n[00:04.50]na na\n[00:08.00]\n"
        val l = LyricsParser.parse(lrc, "Test")
        assertEquals(SyncLevel.LINE, l.level)
        assertEquals(3, l.lines.size)
        assertTrue(l.wordsEstimated)
        assertEquals(3, l.lines[0].words.size)
        assertEquals(1.0, l.lines[0].words[0].start, 1e-9)
        assertTrue(l.lines[0].words.last().end <= 4.5)
        assertEquals(1, l.indexAt(5.0))
        assertEquals(-1, l.indexAt(0.5))

        val enhanced = "[00:10.00]<00:10.00>oh <00:10.40>yeah <00:11.00>yo\n[00:12.00]<00:12.00>hey"
        val e = LyricsParser.parse(enhanced, "Test")
        assertEquals(SyncLevel.WORD, e.level)
        assertEquals(listOf("oh", "yeah", "yo"), e.lines[0].words.map { it.text })
        assertEquals(10.4, e.lines[0].words[1].start, 1e-9)
        assertEquals(11.0, e.lines[0].words[1].end, 1e-9)

        val plain = LyricsParser.parse("la\nna", "Test")
        assertEquals(SyncLevel.NONE, plain.level)
        assertEquals(-1, plain.indexAt(3.0))
    }

    @Test
    fun parsesTtmlWithWords() {
        val ttml =
            """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:itunes="http://music.apple.com/lyric-ttml-internal"><body><div>
            <p begin="00:01.000" end="00:03.000"><span begin="00:01.000" end="00:01.500">la</span> <span begin="00:01.500" end="00:02.200">li</span></p>
            <p begin="00:04.000" end="00:05.000"><span begin="00:04.000" end="00:05.000">lo</span></p>
            </div></body></tt>"""
        val l = LyricsParser.parse(ttml, "Test")
        assertEquals(SyncLevel.WORD, l.level)
        assertEquals(2, l.lines.size)
        assertEquals(listOf("la", "li"), l.lines[0].words.map { it.text })
    }

    @Test
    fun lrcRoundTripAndShift() {
        val l = LyricsParser.parse("[00:01.00]la\n[01:02.50]na", "x")
        assertEquals("[00:01.00]la\n[01:02.50]na", LyricsParser.toLrc(l.lines))
        val shifted = LyricsParser.shift(l, -0.2)
        assertEquals(0.8, shifted.lines[0].start, 1e-9)
        assertEquals("[00:00.80]la\n[01:02.30]na", LyricsParser.toLrc(shifted.lines))
    }

    @Test
    fun whisperJsonAndTranslation() {
        val json = """{"transcription":[{"offsets":{"from":1000,"to":1400},"text":" la"},{"offsets":{"from":1400,"to":1900},"text":"[MUSIC]"},{"offsets":{"from":2000,"to":2300},"text":" na"}]}"""
        val w = AISync.parseWhisperJson(json)
        assertEquals(listOf("la", "na"), w.map { it.text })
        assertEquals(1.0, w[0].start, 1e-9)
        assertEquals("hallo\nwelt", Translator.parse("""[[["hallo\n","hello\n",null,null,10],["welt","world",null,null,10]],null,"en"]"""))
    }

    @Test
    fun queueExtras() {
        val t = (1..4).map { Track("v$it", "t$it", "a", durationMs = 100_000) }
        val q = PlayQueue(t, 1)
        val ins = q.insertAt(Track("x", "x", "a"), 1)
        assertEquals("x", ins.tracks[0].id)
        assertEquals(2, ins.index)
        assertEquals("v2", ins.current!!.id)
        assertEquals(listOf("v1", "v2"), q.clearUpcoming().tracks.map { it.id })
        // 50 s left of the current one + 2 × 100 s, at double speed.
        assertEquals(125_000L, q.remainingMs(50.0, 100.0, 2.0))
    }

    @Test
    fun caelestiaAndMatugenColours() {
        val cae = """{"name":"dynamic","flavour":"default","mode":"dark","colours":{"primary":"c4c0ff","onPrimary":"2a2275","surface":"131318","surfaceContainer":"1f1f25"}}"""
        val a = SystemColors.parse(cae)!!
        assertEquals(0xFFC4C0FF.toInt(), a.primary.value.toLong().ushr(32).toInt())
        val mat = """{"colors":{"light":{"primary":"#111111"},"dark":{"primary":"#abcdef","on_primary":"#000000"}}}"""
        val b = SystemColors.parse(mat)!!
        assertEquals(0xFFABCDEF.toInt(), b.primary.value.toLong().ushr(32).toInt())
        assertNull(SystemColors.parse("""{"foo":1}"""))
    }
}
