/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.files

import org.junit.Assert.assertEquals
import org.junit.Test

class StickSpaceTest {
    private val mb = 1024L * 1024

    private fun song(id: String, plays: Int, copies: Int = 1, lossless: Long = 20 * mb, compressed: Long = 5 * mb) =
        StickSpace.Song(id, copies, lossless, compressed, plays)

    private val songs = listOf(song("a", 9), song("b", 0), song("c", 3), song("d", 0))

    @Test
    fun everythingStaysLosslessWhenItFits() {
        assertEquals(emptySet<String>(), StickSpace.compressed(songs, 0, 100 * mb))
    }

    @Test
    fun leastPlayedGoFirstAndOnlyAsManyAsNeeded() {
        assertEquals(setOf("d"), StickSpace.compressed(songs, 0, 70 * mb))
        assertEquals(setOf("d", "b"), StickSpace.compressed(songs, 0, 55 * mb))
        assertEquals(setOf("d", "b", "c"), StickSpace.compressed(songs, 0, 40 * mb))
        // Songs without a choice take their share.
        assertEquals(setOf("d"), StickSpace.compressed(songs, 10 * mb, 80 * mb))
    }

    @Test
    fun copiesCountAndNoGainIsLeftAlone() {
        assertEquals(setOf("x"), StickSpace.compressed(listOf(song("y", 5), song("x", 1, copies = 3)), 0, 40 * mb))
        assertEquals(setOf("y"), StickSpace.compressed(listOf(song("x", 0, compressed = 20 * mb), song("y", 5)), 0, 30 * mb))
    }

    @Test
    fun tooSmallForAnythingCompressesAll() {
        assertEquals(setOf("a", "b", "c", "d"), StickSpace.compressed(songs, 0, 5 * mb))
    }
}
