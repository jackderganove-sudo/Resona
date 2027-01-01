/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.shuffle

import moe.rukamori.archivetune.resona.queue.GuestDjRules
import moe.rukamori.archivetune.resona.queue.GuestDjRules.Candidate
import moe.rukamori.archivetune.resona.queue.GuestDjRules.Entry
import moe.rukamori.archivetune.resona.queue.GuestDjRules.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ShuffleAndGuestDjTest {
    private val hour = 3_600_000L
    private val now = 1_000 * hour

    private fun order(
        songs: List<ShuffleSong>,
        mode: ShuffleMode,
        facts: ShuffleFacts = ShuffleFacts(),
        last: Map<String, Long> = emptyMap(),
        current: ShuffleSong? = null,
        seed: Int = 1,
    ) = ShuffleOrders.order(songs, mode, { it }, facts, last, now, current, Random(seed)).map { it.id }

    private fun songs(count: Int) = List(count) { ShuffleSong("s$it", artist = "a${it % 4}") }

    @Test
    fun everyModeKeepsEverySongOnce() {
        val songs = List(60) { ShuffleSong("s$it", "a${it % 5}", if (it % 7 == 0) null else "al${it % 6}", track = it) }
        ShuffleMode.entries.forEach { mode ->
            listOf(null, songs[8], ShuffleSong("x", "a1", "elsewhere")).forEach { current ->
                val rest = songs - listOfNotNull(current).toSet()
                assertEquals(mode.name, rest.map { it.id }.sorted(), order(rest, mode, current = current).sorted())
            }
            assertEquals(emptyList<String>(), order(emptyList(), mode))
        }
    }

    @Test
    fun fewerRepeatsPutsRecentSongsLastAndMixesArtists() {
        val songs = songs(40)
        val today = songs.take(5).associate { it.id to now - hour }
        val thisWeek = songs.drop(5).take(5).associate { it.id to now - 50 * hour }
        val longAgo = mapOf("s20" to now - 400 * hour)
        val result = order(songs, ShuffleMode.FEWER_REPEATS, last = today + thisWeek + longAgo, current = ShuffleSong("x", "a2"))
        assertEquals(today.keys, result.takeLast(5).toSet())
        assertEquals(thisWeek.keys, result.dropLast(5).takeLast(5).toSet())
        val artists = result.take(20).map { id -> songs.first { it.id == id }.artist }
        assertNotEquals("a2", artists.first())
        assertTrue(artists.zipWithNext().none { (a, b) -> a == b })
    }

    @Test
    fun rarelyPlayedStartsWithUnheardSongsInAnotherOrderEachTime() {
        val plays = mapOf("s0" to 90, "s1" to 30, "s2" to 1, "s3" to 4)
        val facts = ShuffleFacts(plays = plays)
        val first = order(songs(20), ShuffleMode.RARELY_PLAYED, facts)
        assertEquals(listOf("s2", "s3"), first.drop(16).take(2))
        assertEquals(setOf("s0", "s1"), first.takeLast(2).toSet())
        assertNotEquals(first, order(songs(20), ShuffleMode.RARELY_PLAYED, facts, seed = 2))
    }

    @Test
    fun wholeAlbumsStayTogetherInTrackOrder() {
        val songs =
            listOf("a", "b", "c").flatMap { album -> listOf(3, 1, 2).map { ShuffleSong("$album$it", album = album, track = it) } } +
                ShuffleSong("single")
        val result = order(songs, ShuffleMode.ALBUMS)
        listOf("a", "b", "c").forEach { album ->
            val at = result.indexOf("${album}1")
            assertEquals(listOf("${album}1", "${album}2", "${album}3"), result.subList(at, at + 3))
        }
    }

    @Test
    fun wholeAlbumsFinishThePlayingAlbumFirst() {
        val songs = listOf("a", "b").flatMap { album -> (1..4).map { ShuffleSong("$album$it", album = album) } }
        val facts = ShuffleFacts(albumPositions = songs.associate { it.id to it.id.last().digitToInt() })
        val current = songs.first { it.id == "a2" }
        assertEquals(
            listOf("a3", "a4", "b1", "b2", "b3", "b4", "a1"),
            order(songs - current, ShuffleMode.ALBUMS, facts, current = current),
        )
        // Unknown track numbers: the album still goes on.
        assertEquals(listOf("a1", "a3", "a4"), order(songs - current, ShuffleMode.ALBUMS, current = current).take(3))
    }

    @Test
    fun oneSingleAlbumIsMixedNormally() {
        val album = List(30) { ShuffleSong("s$it", album = "one", track = it) }
        assertNotEquals(album.map { it.id }, order(album, ShuffleMode.ALBUMS))
        assertNotEquals(album.drop(1).map { it.id }, order(album.drop(1), ShuffleMode.ALBUMS, current = album.first()))
    }

    private fun queue(text: String) =
        text.map {
            when (it) {
                'G' -> Entry(Kind.GUEST)
                's' -> Entry(Kind.SUGGESTED)
                'w' -> Entry(Kind.WISH)
                'x' -> Entry(Kind.OWN, served = true)
                'u' -> Entry(Kind.OWN, unfit = true)
                else -> Entry(Kind.OWN)
            }
        }

    @Test
    fun partyWishesComeBeforeTheNextGuest() {
        // Not between the playing song and the wishes, nor between two wishes or right behind them.
        assertEquals(4, GuestDjRules.nextPlace(queue("oowwoooo"), 1))
        assertEquals(5, GuestDjRules.nextPlace(queue("ooowwooo"), 2))
        assertEquals(null, GuestDjRules.nextPlace(queue("oooww"), 2))
    }

    @Test
    fun guestsComeAfterEveryThirdSong() {
        assertEquals(2, GuestDjRules.nextPlace(queue("oooooooooo"), 0))
        assertEquals(6, GuestDjRules.nextPlace(queue("oooGoooooo"), 0))
        // Joining in late: right after the playing song.
        assertEquals(7, GuestDjRules.nextPlace(queue("oooooooooooo"), 7))
        // Only a few songs ahead.
        assertNull(GuestDjRules.nextPlace(queue("oooGoooGoooooo"), 0))
    }

    @Test
    fun guestsStayAwayFromTheEndSuggestionsAndOtherGuests() {
        assertNull(GuestDjRules.nextPlace(queue("ooo"), 0))
        assertNull(GuestDjRules.nextPlace(queue("ooossss"), 0))
        assertNull(GuestDjRules.nextPlace(queue("oooG"), 0))
        assertNull(GuestDjRules.nextPlace(queue(""), 0))
        assertNull(GuestDjRules.nextPlace(queue("oooo"), -1))
    }

    @Test
    fun removedGuestsAreNotReplacedAndUnfitSongsPassOn() {
        assertEquals(5, GuestDjRules.nextPlace(queue("ooxooooo"), 0))
        assertEquals(3, GuestDjRules.nextPlace(queue("oouooo"), 0))
    }

    @Test
    fun aGuestIsNewAndByAnotherArtistIfPossible() {
        val queue = listOf(Candidate("1", "Home", "Ann", 200), Candidate("2", "Sun", "Ben", 200))
        val offers =
            listOf(
                Candidate("1", "Home", "Ann", 200),
                Candidate("3", "Home (Live)", "Ann", 200),
                Candidate("4", "Long mix", "Cat", 4_000),
                Candidate("5", "Blocked", "Cat", 200),
                Candidate("6", "Other", "Ann", 200),
                Candidate("7", "New", "Dan", 200),
            )
        val pick = { list: List<Candidate> -> GuestDjRules.pick(list, queue, setOf("5"), setOf("Ann", "Ben"), Random(3))?.id }
        assertEquals("7", pick(offers))
        assertEquals("6", pick(offers.dropLast(1)))
        assertNull(pick(offers.take(4)))
    }

    @Test
    fun guestsAreSpreadAgainAfterShuffling() {
        assertEquals(listOf(1, 2, 3, 91, 4, 5, 6, 92, 7), GuestDjRules.spread((1..7).toList(), listOf(91, 92)))
        assertEquals(listOf(1, 91), GuestDjRules.spread(listOf(1), listOf(91)))
    }

    @Test
    fun theGuestDjOnlyJoinsPlaylists() {
        assertTrue(GuestDjRules.fits(listOf("a", "b")))
        assertTrue(GuestDjRules.fits(listOf(null, null)))
        assertFalse(GuestDjRules.fits(listOf("a", "a", "a")))
        assertFalse(GuestDjRules.fits(listOf("a")))
    }
}
