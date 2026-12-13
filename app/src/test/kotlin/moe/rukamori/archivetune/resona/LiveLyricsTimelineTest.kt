package moe.rukamori.archivetune.resona

import moe.rukamori.archivetune.lyrics.LyricsEntry
import moe.rukamori.archivetune.lyrics.WordTimestamp
import moe.rukamori.archivetune.resona.livelyrics.LiveLyricsTimeline
import moe.rukamori.archivetune.resona.livelyrics.ResonaLiveLyrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Invented placeholder lines only (no real song texts). */
class LiveLyricsTimelineTest {
    private val wordSynced =
        listOf(
            LyricsEntry(
                1_000L,
                "Platzhalter eins zwei",
                words =
                    listOf(
                        WordTimestamp("Platzhalter", 1.0, 1.6),
                        WordTimestamp("eins", 1.6, 2.0),
                        WordTimestamp("zwei", 2.0, 2.5),
                    ),
            ),
            LyricsEntry(4_000L, "", isInstrumental = true),
            LyricsEntry(6_000L, "Testzeile drei vier"),
            LyricsEntry(9_000L, "Ende der Probe"),
        )

    @Test
    fun buildsLinesWithSourceAndEstimatedWords() {
        val lines = LiveLyricsTimeline.build(wordSynced)
        assertEquals(listOf(1_000L, 6_000L, 9_000L), lines.map { it.startMs })
        assertEquals(listOf(1_000L, 1_600L, 2_000L), lines[0].words.map { it.startMs })
        // Line-synced line: estimated words, starting at the line, ordered, before the next line.
        val estimated = lines[1].words
        assertEquals("Testzeile drei vier", estimated.joinToString("") { it.text }.trim())
        assertEquals(6_000L, estimated.first().startMs)
        assertTrue(estimated.zipWithNext().all { (a, b) -> a.startMs < b.startMs })
        assertTrue(estimated.last().endMs <= 9_000L)
    }

    @Test
    fun unsyncedTextGivesNothing() {
        assertTrue(LiveLyricsTimeline.build(listOf(LyricsEntry(0L, "Nur Text ohne Zeiten"))).isEmpty())
        assertTrue(LiveLyricsTimeline.build(emptyList()).isEmpty())
    }

    @Test
    fun lineWordAndNextChange() {
        val lines = LiveLyricsTimeline.build(wordSynced)
        assertEquals(-1, LiveLyricsTimeline.lineAt(lines, 500L))
        assertEquals(1_000L, LiveLyricsTimeline.nextChangeMs(lines, 500L))
        val s = LiveLyricsTimeline.state("x", lines, 1_700L, playing = true)
        assertEquals(0, s.lineIndex)
        assertEquals(1, s.wordIndex)
        assertEquals("Testzeile drei vier", s.nextText)
        assertEquals(2_000L, LiveLyricsTimeline.nextChangeMs(lines, 1_700L))
        // After the last word of a line the next change is the next line.
        assertEquals(6_000L, LiveLyricsTimeline.nextChangeMs(lines, 3_000L))
        // Past the last word of the last line nothing changes any more.
        assertNull(LiveLyricsTimeline.nextChangeMs(lines, 60_000L))
    }

    @Test
    fun sleepIsBoundedAndFollowsSpeed() {
        assertEquals(500L, LiveLyricsTimeline.sleepMs(1_000L, 1_500L, 1f))
        assertEquals(250L, LiveLyricsTimeline.sleepMs(1_000L, 1_500L, 2f))
        assertEquals(LiveLyricsTimeline.MIN_SLEEP_MS, LiveLyricsTimeline.sleepMs(1_000L, 1_001L, 1f))
        assertEquals(LiveLyricsTimeline.MAX_SLEEP_MS, LiveLyricsTimeline.sleepMs(1_000L, 60_000L, 1f))
        assertEquals(LiveLyricsTimeline.MAX_SLEEP_MS, LiveLyricsTimeline.sleepMs(1_000L, null, 1f))
    }

    @Test
    fun ttmlFromTheCacheBecomesWordTimedLines() {
        // Cached BetterLyrics results are TTML; LRC parsing alone found no lines (Pixel test).
        val ttml =
            """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:itunes="http://music.apple.com/lyric-ttml-internal" itunes:timing="Word" xml:lang="de">""" +
                """<body dur="1:00.000"><div begin="1.000" end="30.000">""" +
                """<p begin="1.000" end="3.000"><span begin="1.0" end="2.0">Erste</span> <span begin="2.0" end="3.0">Probe</span></p>""" +
                """<p begin="4.000" end="6.000"><span begin="4.0" end="5.0">Zweite</span> <span begin="5.0" end="6.0">Probe</span></p>""" +
                """</div></body></tt>"""
        val lines = ResonaLiveLyrics.parseLines(ttml)
        assertEquals(2, lines.size)
        assertEquals(1_000L, lines[0].startMs)
        assertEquals(2, lines[1].words.size)
        assertEquals("Zweite Probe", lines[1].words.joinToString("") { it.text }.trim())
        assertEquals(2, ResonaLiveLyrics.parseLines("[00:01.00]Erste Probe\n[00:04.00]Zweite Probe").size)
    }
}
