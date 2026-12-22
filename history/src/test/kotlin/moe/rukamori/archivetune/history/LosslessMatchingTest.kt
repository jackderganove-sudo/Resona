package moe.rukamori.archivetune.history

import moe.rukamori.archivetune.history.LosslessMatching.LocalFile
import moe.rukamori.archivetune.history.LosslessMatching.State
import moe.rukamori.archivetune.history.LosslessMatching.Wanted
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Same cases as LosslessMatchingTests.swift. */
class LosslessMatchingTest {
    private val pier = LocalFile("flac1", "Midnight Pier", listOf("Velvet Static"), 214, lossless = true)

    private fun state(
        song: Wanted,
        vararg files: LocalFile,
    ) = LosslessMatching.Index(files.toList()).match(song).state

    private fun song(
        title: String,
        artist: String = "Velvet Static",
        seconds: Int = 214,
        video: Boolean = false,
    ) = Wanted(title, listOf(artist), seconds, video)

    @Test
    fun findsImportedSong() {
        assertEquals(State.LOSSLESS, state(song("Midnight Pier"), pier))
        assertEquals(State.LOSSLESS, state(song("midnight pier (Remastered 2011)", "VELVET STATIC & Mira Holt", 218), pier))
        assertEquals(State.LOSSLESS, state(song("Midnight Pier", seconds = 0), pier))
        assertEquals("flac1", LosslessMatching.Index(listOf(pier)).match(song("Midnight Pier")).fileId)
    }

    @Test
    fun reportsMissing() {
        assertEquals(State.MISSING, state(song("Midnight Pier")))
        assertEquals(State.MISSING, state(song("Midnight Pier", "Nebelwald"), pier))
        assertEquals(State.MISSING, state(song("Midnight Pier 2"), pier))
        assertEquals(State.MISSING, state(song("Midnight Pier", seconds = 260), pier))
        assertEquals(State.MISSING, state(song(""), pier))
    }

    @Test
    fun versionsMustAgree() {
        assertEquals(State.MISSING, state(song("Midnight Pier (Live)"), pier))
        assertEquals(State.MISSING, state(song("Midnight Pier - Acoustic"), pier))
        val live = pier.copy(title = "Midnight Pier - Live in Bonn")
        assertEquals(State.LOSSLESS, state(song("Midnight Pier (Live)"), live))
        val remix = pier.copy(title = "Midnight Pier (Nebelwald Remix)")
        assertEquals(State.LOSSLESS, state(song("Midnight Pier - Nebelwald Remix"), remix))
        assertEquals(State.MISSING, state(song("Midnight Pier (Mira Holt Remix)"), remix))
        // "Live" as part of the real title is no version.
        assertEquals(State.LOSSLESS, state(song("Live Wire (Remaster)"), pier.copy(title = "Live Wire")))
    }

    @Test
    fun videosIgnoreLengthAndLeadingArtist() {
        assertEquals(State.LOSSLESS, state(song("Velvet Static - Midnight Pier (Official Video)", seconds = 260, video = true), pier))
    }

    @Test
    fun accentsAreEqual() {
        assertEquals(State.LOSSLESS, state(song("Café Noir", "Zoë"), pier.copy(title = "Cafe Noir", artists = listOf("Zoe"))))
    }

    @Test
    fun losslessWinsOverLossy() {
        val mp3 = pier.copy(id = "mp3", lossless = false)
        assertEquals(State.LOSSY, state(song("Midnight Pier"), mp3))
        assertEquals("flac1", LosslessMatching.Index(listOf(mp3, pier)).match(song("Midnight Pier")).fileId)
    }

    @Test
    fun filesWithoutArtistNeedSameLength() {
        val untagged = pier.copy(artists = listOf("<unknown>"))
        assertEquals(State.LOSSLESS, state(song("Midnight Pier"), untagged))
        assertEquals(State.MISSING, state(song("Midnight Pier", seconds = 218), untagged))
        assertEquals(State.MISSING, state(song("Midnight Pier", seconds = 0), untagged.copy(artists = emptyList())))
    }

    @Test
    fun losslessFormats() {
        assertTrue(LosslessMatching.isLossless("audio/flac", 0, 0))
        assertTrue(LosslessMatching.isLossless("WAV", 0, 0))
        assertFalse(LosslessMatching.isLossless("audio/mpeg", 90_000_000, 200))
        assertTrue(LosslessMatching.isLossless("m4a", 25_000_000, 200)) // ALAC, 1000 kbit/s
        assertFalse(LosslessMatching.isLossless("audio/mp4", 6_400_000, 200)) // AAC, 256 kbit/s
    }
}
