package moe.rukamori.archivetune.resona.lyricsvideo

import moe.rukamori.archivetune.lyrics.LyricsEntry
import moe.rukamori.archivetune.lyrics.WordTimestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsVideoTest {
    private val lines =
        listOf(
            LyricsEntry.HEAD_LYRICS_ENTRY,
            LyricsEntry(10_000, "One"),
            LyricsEntry(13_000, "Two"),
            LyricsEntry(15_000, ""),
            LyricsEntry(16_000, "Three"),
            LyricsEntry(60_000, "Late"),
        )

    private fun clip(vararg times: Long, offsetMs: Int = 0) = LyricsVideoClip.of("id", lines, times.toList(), offsetMs)!!

    @Test
    fun takesEverythingBetweenFirstAndLastSelectedLine() {
        val clip = clip(16_000, 10_000)
        assertEquals(listOf("One", "Two", "Three"), clip.lines.map { it.text })
        assertEquals(9_400, clip.startMs)
        // "Three" is followed by a long solo, which is not part of the video.
        assertEquals(24_700, clip.endMs)
        assertFalse(clip.shortened)
    }

    @Test
    fun offsetMovesTheSoundNotTheText() {
        val clip = clip(10_000, offsetMs = 500)
        assertEquals(9_500, clip.lines.single().startMs)
        assertEquals(8_900, clip.startMs)
    }

    @Test
    fun longPassagesAreCut() {
        val clip = clip(10_000, 60_000)
        assertTrue(clip.shortened)
        assertEquals(LyricsVideoClip.MAX_MS, clip.durationMs)
        assertEquals(listOf("One", "Two", "Three"), clip.lines.map { it.text })
    }

    @Test
    fun nothingSelectedOrUntimed() {
        assertNull(LyricsVideoClip.of("id", lines, emptyList(), 0))
        assertNull(LyricsVideoClip.of("id", listOf(LyricsEntry(-1, "x")), listOf(-1L), 0))
    }

    @Test
    fun wordsFillTheLineOneByOne() {
        val words = listOf(WordTimestamp("la ", 1.0, 2.0), WordTimestamp("la", 3.0, 4.0), WordTimestamp("ooh", 3.0, 9.0, isBackground = true))
        val line = LyricsVideoClip.of("id", listOf(LyricsEntry(1_000, "la la", words)), listOf(1_000L), 0)!!.lines.single()
        assertEquals(4_000, line.endMs)
        assertEquals(0f, line.sungCharacters(1_000))
        assertEquals(1f, line.sungCharacters(1_500))
        assertEquals(2f, line.sungCharacters(2_500))
        assertEquals(4f, line.sungCharacters(3_500))
        assertEquals(5f, line.sungCharacters(5_000))
    }

    @Test
    fun wordsThatDoNotFitTheTextLightTheWholeLine() {
        val words = listOf(WordTimestamp("other", 1.0, 2.0))
        val line = LyricsVideoClip.of("id", listOf(LyricsEntry(1_000, "la la", words)), listOf(1_000L), 0)!!.lines.single()
        assertEquals(5f, line.sungCharacters(1_000))
    }

    @Test
    fun glidesFromLineToLine() {
        val clip = clip(10_000, 16_000)
        assertEquals(0f, clip.linePosition(clip.startMs))
        assertEquals(0f, clip.linePosition(12_000))
        assertEquals(0.5f, clip.linePosition(13_025), 0.01f)
        assertEquals(1f, clip.linePosition(14_000))
        assertEquals(2f, clip.linePosition(clip.endMs))
        var last = 0f
        for (t in clip.startMs..clip.endMs step 33) {
            val now = clip.linePosition(t)
            assertTrue("jump at $t", now >= last && now - last < 0.25f)
            last = now
        }
    }

    @Test
    fun oneLineIsLitAtATime() {
        val clip = clip(10_000, 16_000)
        assertEquals(listOf(1f, 0f, 0f), List(3) { clip.brightness(it, 12_000) })
        assertEquals(listOf(0f, 1f, 0f), List(3) { clip.brightness(it, 14_000) })
        assertEquals(1f, clip.brightness(2, clip.endMs))
    }

    @Test
    fun resamplesAndFades() {
        val ramp = FloatArray(960) { it / 960f }
        val half = LyricsVideoAudio.resample(ramp, 96_000, 48_000)
        assertEquals(480, half.size)
        assertEquals(ramp[200], half[100], 1e-4f)
        val ones = FloatArray(48_000) { 1f }
        LyricsVideoAudio.fade(ones, 48_000)
        assertEquals(0f, ones.first())
        assertEquals(1f, ones[10_000])
        assertEquals(0f, ones.last())
        assertEquals(32_767.toShort(), LyricsVideoAudio.toPcm16(1.5f))
        assertEquals((-32_768).toShort(), LyricsVideoAudio.toPcm16(-1.5f))
    }
}
