package moe.rukamori.archivetune.resona.party

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PartyRoomTest {
    private fun song(id: String) = PartySong(id, "Title $id", "Artist", null, 200)

    private fun PartyRoom.queue(
        guest: String,
        id: String,
    ): PartyWish = add(guest, guest, song(id))!!.also { assertTrue(queued(it.id, "entry-$id")) }

    private fun spot(id: String) = QueueSpot("entry-$id", id)

    @Test
    fun everyGuestHasTheirOwnLimit() {
        val room = PartyRoom(limit = 2)
        room.queue("anna", "a")
        room.queue("anna", "b")
        assertEquals(WishAnswer.TOO_MANY, room.refuses("anna", song("c")))
        assertNull(room.add("anna", "", song("c")))
        assertNull(room.refuses("ben", song("c")))
        // Her first song plays: room for the next one.
        room.onQueue(emptyList(), spot("a"), listOf(spot("b")))
        assertNull(room.refuses("anna", song("c")))
        room.limit = 0
        repeat(20) { assertNotNull(room.add("anna", "", song("many$it"))) }
    }

    @Test
    fun aSongIsOnlyWishedOnceAtATime() {
        val room = PartyRoom()
        room.queue("anna", "a")
        assertEquals(WishAnswer.ALREADY_WISHED, room.refuses("ben", song("a")))
        room.onQueue(listOf(spot("a")), QueueSpot("x", "x"), emptyList())
        assertEquals(WishState.PLAYED, room.all().single().state)
        assertNull(room.refuses("ben", song("a")))
    }

    @Test
    fun wishesFollowTheQueue() {
        val room = PartyRoom()
        val a = room.queue("anna", "a")
        val b = room.queue("ben", "b")
        room.onQueue(emptyList(), QueueSpot("x", "x"), listOf(QueueSpot("y", "y"), spot("b"), spot("a")))
        assertEquals(2, room.find(a.id)!!.songsBefore)
        assertEquals(listOf(b.id, a.id), PartyRoom.sorted(room.all()).map { it.id })
        assertEquals(setOf("entry-a", "entry-b"), room.queuedEntryIds())
        assertEquals(listOf("entry-b", "entry-a"), PartyRoom.upcomingEntryIds(room.all()))
        room.onQueue(emptyList(), spot("b"), listOf(spot("a")))
        assertEquals(WishState.PLAYING, room.find(b.id)!!.state)
        assertNull(room.find(b.id)!!.songsBefore)
        // The host starts another queue.
        room.onQueue(emptyList(), QueueSpot("z", "z"), emptyList())
        assertEquals(WishState.PLAYED, room.find(b.id)!!.state)
        assertEquals(WishState.REMOVED, room.find(a.id)!!.state)
    }

    @Test
    fun theSameSongOfTheHostIsNotTheWish() {
        val room = PartyRoom()
        val a = room.queue("anna", "a")
        room.onQueue(emptyList(), QueueSpot("host", "a"), listOf(spot("a")))
        assertEquals(WishState.QUEUED, room.find(a.id)!!.state)
        // Without ids only the song is left to compare.
        room.onQueue(emptyList(), QueueSpot(null, "a"), emptyList())
        assertEquals(WishState.PLAYING, room.find(a.id)!!.state)
    }

    @Test
    fun onlyTheGuestTakesAWishBackAndOnlyBeforeItPlays() {
        val room = PartyRoom()
        val a = room.queue("anna", "a")
        assertNull(room.takeBack(a.id, "ben"))
        room.onQueue(emptyList(), spot("a"), emptyList())
        assertNull(room.takeBack(a.id, "anna"))
        val b = room.add("anna", "", song("b"))!!
        assertNotNull(room.takeBack(b.id, "anna"))
        assertFalse("taken back before the host said yes", room.queued(b.id, "late"))
        assertEquals(WishState.REMOVED, room.find(b.id)!!.state)
    }

    @Test
    fun declinedWishesAreNoLongerOpen() {
        val room = PartyRoom(limit = 1)
        val a = room.add("anna", "", song("a"))!!
        assertTrue(room.decline(a.id))
        assertFalse(room.decline(a.id))
        assertNull(room.refuses("anna", song("a")))
    }

    @Test
    fun namesAreOneShortLine() {
        assertEquals("Anna B", PartyRoom.cleanName("  Anna\n\u202E  B\u0000 "))
        assertEquals(24, PartyRoom.cleanName("x".repeat(99)).length)
        assertEquals("🎉".repeat(24), PartyRoom.cleanName("🎉".repeat(30)))
    }

    @Test
    fun rateLimitForgetsOldCalls() {
        var time = 0L
        val limit = PartyRateLimit(max = 2, windowMs = 1_000) { time }
        assertTrue(limit.allows("a"))
        assertTrue(limit.allows("a"))
        assertFalse(limit.allows("a"))
        assertTrue(limit.allows("b"))
        time = 1_000
        assertTrue(limit.allows("a"))
    }
}
