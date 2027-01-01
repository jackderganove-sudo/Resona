package moe.rukamori.archivetune.resona.dropfeed

import moe.rukamori.archivetune.resona.livelyrics.LiveLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Invented placeholder lines only (no real song texts). */
class DropFeedTest {
    private fun lines(vararg texts: String) = texts.mapIndexed { index, text -> LiveLine(index * 10_000L, text, emptyList()) }

    private val song =
        lines(
            "Erste Strophe Anfang",
            "Erste Strophe Ende",
            "Refrain beginnt hier",
            "Refrain geht weiter",
            "Refrain hört auf",
            "Zweite Strophe Anfang",
            "Zweite Strophe Ende",
            "Refrain beginnt hier!",
            "Refrain geht weiter",
            "Refrain hört auf",
            "Ganz anderer Schluss",
        )

    @Test
    fun chorusStartsAtItsFirstLine() = assertEquals(20_000L, BestPart.chorusStartMs(song))

    @Test
    fun chorusIsFoundAlsoWhenOnlyItsEndComesBackMoreOften() {
        val endless = song + lines("Refrain geht weiter", "Refrain hört auf").map { it.copy(startMs = it.startMs + 110_000L) }
        // The pair occurs three times; the line before it is not always the same.
        assertEquals(30_000L, BestPart.chorusStartMs(endless))
    }

    @Test
    fun noChorusWithoutRepetition() {
        assertNull(BestPart.chorusStartMs(emptyList()))
        assertNull(BestPart.chorusStartMs(lines("Nur eine Zeile")))
        assertNull(BestPart.chorusStartMs(lines("Alles ist neu", "Nichts kommt wieder", "Bis zum Schluss")))
        // One line sung three times in a row is not a chorus that comes back.
        assertNull(BestPart.chorusStartMs(lines("Immer das Gleiche", "Immer das Gleiche", "Immer das Gleiche")))
        assertNull(BestPart.chorusStartMs(lines("la", "la", "so", "la", "la")))
    }

    @Test
    fun songThatOnlyRepeatsStartsAtTheBeginning() {
        assertEquals(0L, BestPart.chorusStartMs(lines("Zeile Nummer A", "Zeile Nummer B", "Zeile Nummer A", "Zeile Nummer B")))
    }

    @Test
    fun replayDataWinsOverLyricsAndGuess() {
        assertEquals(63_000L, BestPart.startMs(63.0, song, 200_000L))
        assertEquals(18_500L, BestPart.startMs(null, song, 200_000L))
        assertEquals(60_000L, BestPart.startMs(null, emptyList(), 200_000L))
        assertEquals(0L, BestPart.startMs(null, emptyList(), -1000L))
    }

    @Test
    fun enoughOfTheSongIsLeft() {
        assertEquals(160_000L, BestPart.startMs(195.0, emptyList(), 200_000L))
        assertEquals(0L, BestPart.startMs(20.0, emptyList(), 30_000L))
        assertEquals(195_000L, BestPart.startMs(195.0, emptyList(), 0L))
    }

    @Test
    fun seenSongsAreKeptOnceAndLimited() {
        assertEquals("a", addSeen(null, "a"))
        assertEquals("b,a", addSeen("a,b", "a"))
        val full = (1..DROP_FEED_SEEN_LIMIT).joinToString(",") { "s$it" }
        val next = decodeSeen(addSeen(full, "new"))
        assertEquals(DROP_FEED_SEEN_LIMIT, next.size)
        assertEquals("s2", next.first())
        assertEquals("new", next.last())
        assertEquals(emptyList<String>(), decodeSeen(""))
    }
}
