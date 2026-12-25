/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.extras

import moe.rukamori.archivetune.db.entities.ArtistSongPlays
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class ExtrasTest {
    private val day = LocalDateTime.of(2026, 3, 1, 12, 0)

    private fun plays(id: String, first: LocalDateTime, full: Int, ms: Long, imported: Int = 0) =
        ArtistSongPlays(songId = id, firstPlayed = first, fullPlays = full, totalMs = ms, importedPlays = imported)

    @Test
    fun artistStoryPicksFirstAndMostPlayedSong() {
        val facts =
            ArtistStoryFacts.of(
                listOf(plays("a", day.plusDays(3), 9, 900_000), plays("b", day, 1, 100_000), plays("c", day.plusDays(1), 4, 2_000_000)),
            )!!
        assertEquals("b", facts.firstSongId)
        assertEquals(day, facts.firstPlayed)
        assertEquals("a", facts.favouriteSongId)
        assertEquals(9, facts.favouritePlays)
        assertEquals(3_000_000L, facts.totalMs)
        assertFalse(facts.timeIsEstimated)
    }

    @Test
    fun artistStoryBreaksTiesByTimeAndMarksImportedTime() {
        val facts = ArtistStoryFacts.of(listOf(plays("a", day, 3, 100), plays("b", day.plusDays(1), 3, 200, imported = 1)))!!
        assertEquals("b", facts.favouriteSongId)
        assertTrue(facts.timeIsEstimated)
    }

    @Test
    fun artistStoryNeedsPlaysAndARepeatedSongForTheFavourite() {
        assertNull(ArtistStoryFacts.of(emptyList()))
        assertNull(ArtistStoryFacts.of(listOf(plays("a", day, 1, 100)))!!.favouriteSongId)
    }

    /** Feeds [ms] of 50 Hz samples and counts recognised shakes. */
    private fun shakes(ms: Int, sample: (seconds: Double) -> Triple<Double, Double, Double>): Int {
        val detector = ShakeDetector()
        return (0 until ms step 20).count { at ->
            val (x, y, z) = sample(at / 1000.0)
            detector.onAcceleration(x.toFloat(), y.toFloat(), z.toFloat(), at.toLong())
        }
    }

    @Test
    fun shakingIsRecognisedOnceAndThenPauses() {
        val shake = { t: Double -> Triple(25 * sin(2 * PI * 4 * t), 3.0, 9.0) }
        assertEquals(1, shakes(2_000, shake))
        // Shaking on is still the same shake, shaking again after a rest is not.
        assertEquals(1, shakes(10_000, shake))
        assertEquals(2, shakes(8_000) { t -> if (t in 2.0..5.0) Triple(0.0, 3.0, 9.0) else shake(t) })
    }

    @Test
    fun undoGoesBackToBeforeTheFirstShake() {
        val undone = mutableListOf<Int>()
        val first = NextSongsRepick(1) { undone += 1 }.after(null)
        val second = NextSongsRepick(2) { undone += 2 }.after(first)
        val nothingFound = NextSongsRepick(3).after(second)
        assertEquals(3, nothingFound.message)
        nothingFound.undo!!()
        assertEquals(listOf(2, 1), undone)
        assertNull(NextSongsRepick(3).after(NextSongsRepick(4)).undo)
    }

    @Test
    fun runningAndKnocksAreNoShake() {
        // A runner's body: hard landing upwards, free fall downwards.
        assertEquals(0, shakes(20_000) { t -> Triple(0.0, maxOf(0.0, 9.81 + 25 * sin(2 * PI * 2.8 * t)), 0.0) })
        assertEquals(0, shakes(3_000) { t -> if (abs(t - 1.0) < 0.05) Triple(0.0, 0.0, 60.0) else Triple(0.0, 0.0, 9.81) })
        assertEquals(0, shakes(10_000) { Triple(0.0, 0.0, 9.81) })
    }

    @Test
    fun nfcLinkSurvivesTheSticker() {
        val links =
            listOf(
                NfcPlaylistLink("LPabcdefgh", "PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf", shuffle = true),
                NfcPlaylistLink("LP a&b=ü", null),
                NfcPlaylistLink(null, "PL123"),
            )
        links.forEach { assertEquals(it, NfcPlaylistLink.parse(it.toUri())) }
        // Room on the smallest usual sticker (NTAG213) after the NDEF header.
        assertTrue(links.first().toUri().length <= 130)
    }

    @Test
    fun otherNfcLinksAreIgnored() {
        listOf(null, "", "https://music.youtube.com/playlist?list=PL1", "resona://nfc/p", "resona://nfc/p?s=1", "resona://nfc/p?l=", "resona://together?l=x")
            .forEach { assertNull(NfcPlaylistLink.parse(it)) }
    }

    @Test
    fun alreadyInNamesOnlyForOneSong() {
        assertEquals(0, AlreadyIn(songCount = 1).count("x"))
        assertTrue(AlreadyIn(songCount = 3, songsPerPlaylist = mapOf("x" to 2)).names(emptyList()).isEmpty())
    }
}
