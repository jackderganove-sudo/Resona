package moe.rukamori.archivetune.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** Same cases as HistoryImportTests.swift. Test files are made up, never real exports. */
class HistoryImportTest {
    private fun file(name: String): String =
        javaClass.classLoader!!.getResource("history-import/$name")!!.readText()

    private fun utc(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test
    fun lastFmCsvWithHeader() {
        val p = HistoryImport.parseLastFmCsv(file("lastfm-ghan.csv"))
        assertEquals(4, p.entries.size)
        assertEquals(0, p.ignored)
        assertEquals("Kupferregen", p.entries[0].title)
        assertEquals("Nebelwald", p.entries[0].artist)
        assertEquals("Graue Stunden", p.entries[0].album)
        assertEquals(1_765_656_000_000L, p.entries[0].timeMs)
        assertEquals("Laterne, leise", p.entries[1].title)
        assertNull(p.entries[2].album)
        // No uts: falls back to utc_time.
        assertEquals(utc("2025-12-13T20:12:00Z"), p.entries[3].timeMs)
    }

    @Test
    fun lastFmCsvWithoutHeader() {
        val p = HistoryImport.parseLastFmCsv(file("lastfm-nohead.csv"))
        assertEquals(2, p.entries.size)
        assertEquals("Midnight Pier", p.entries[1].title)
        assertEquals("Velvet Static", p.entries[1].artist)
        assertEquals(utc("2026-01-01T09:30:00Z"), p.entries[1].timeMs)
    }

    @Test
    fun lastFmApiPage() {
        val text = file("lastfm-page.json")
        val p = HistoryImport.parseLastFmJson(text)
        assertEquals(2, p.entries.size) // "now playing" left out
        assertEquals(1_767_259_800_000L, p.entries[0].timeMs)
        assertEquals("Neon Bay", p.entries[0].album)
        assertNull(p.entries[1].album)
        assertEquals(3, HistoryImport.lastFmTotalPages(text))
    }

    @Test
    fun spotifyExtendedHistory() {
        val p = HistoryImport.parseSpotify(file("spotify-extended.json"))
        assertEquals(3, p.entries.size)
        assertEquals(1, p.ignored) // podcast
        val first = p.entries[0]
        assertEquals("Kupferregen", first.title)
        assertEquals(utc("2025-06-01T10:00:00Z"), first.timeMs) // ts minus ms_played
        assertEquals(210_000L, first.playedMs)
        assertFalse(first.skipped)
        assertTrue(p.entries[1].skipped) // skipped=true, 12 s
        assertFalse(p.entries[2].skipped) // skipped=null, 95 s
    }

    @Test
    fun takeoutJsonOnlyMusic() {
        val p = HistoryImport.parseTakeoutJson(file("takeout-watch-history.json"))
        assertEquals(2, p.entries.size)
        assertEquals(3, p.ignored) // plain YouTube video, ad, removed video
        assertEquals("DDDDDDDDDD4", p.entries[0].videoId)
        assertEquals("Midnight Pier", p.entries[0].title)
        assertEquals("AAAAAAAAAA1", p.entries[1].videoId)
        assertEquals("Kupferregen", p.entries[1].title)
        assertEquals("Nebelwald", p.entries[1].artist)
        assertEquals(utc("2025-12-13T20:00:00.123Z"), p.entries[1].timeMs)
    }

    @Test
    fun takeoutHtmlOnlyMusic() {
        val p = HistoryImport.parseTakeoutHtml(file("takeout-watch-history.html"), ZoneId.of("Europe/Berlin"))
        assertEquals(2, p.entries.size)
        assertEquals(1, p.ignored)
        assertEquals("DDDDDDDDDD4", p.entries[0].videoId)
        assertEquals("Midnight Pier & Co", p.entries[0].title)
        assertEquals("Velvet Static", p.entries[0].artist)
        assertEquals(utc("2025-12-12T08:15:00Z"), p.entries[0].timeMs)
        assertEquals("Nebelwald", p.entries[1].artist)
        assertEquals(utc("2025-12-13T20:00:00Z"), p.entries[1].timeMs)
    }

    @Test
    fun detectsFormats() {
        assertEquals(HistoryImport.Format.SPOTIFY_JSON, HistoryImport.detect("Streaming_History_Audio_2025.json", file("spotify-extended.json").take(2048)))
        assertEquals(HistoryImport.Format.TAKEOUT_JSON, HistoryImport.detect("watch-history.json", file("takeout-watch-history.json").take(2048)))
        assertEquals(HistoryImport.Format.TAKEOUT_HTML, HistoryImport.detect("watch-history.html", file("takeout-watch-history.html").take(2048)))
        assertEquals(HistoryImport.Format.LASTFM_JSON, HistoryImport.detect("page.json", file("lastfm-page.json").take(2048)))
        assertEquals(HistoryImport.Format.LASTFM_CSV, HistoryImport.detect("scrobbles.csv", file("lastfm-ghan.csv").take(2048)))
        assertNull(HistoryImport.detect("bild.png", "\u0089PNG"))
    }
}
