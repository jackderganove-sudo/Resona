package dev.jackderganove.resona.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncEngineTest {
    private class Peer(val store: MemoryStore) {
        var hubCursor = 0L
        var localCursor = 0L

        fun sync(hub: MemoryStore, now: Long): SyncEngine.Result {
            val r = SyncEngine.syncWith(store, hubCursor, localCursor, now) { SyncEngine.handle(hub, it, now) }
            hubCursor = r.hubCursor
            localCursor = r.localCursor
            return r
        }
    }

    @Test
    fun historyFlowsThroughTheHubWithoutDuplicates() {
        val hub = MemoryStore("desk", "desktop")
        val pixel = Peer(MemoryStore("pixel", "android"))
        val ipad = Peer(MemoryStore("ipad", "ipad"))
        pixel.store.play("AAAAAAAAAA1", 1_000, 200_000)
        pixel.store.play("AAAAAAAAAA2", 2_000, 180_000)
        ipad.store.play("AAAAAAAAAA3", 3_000, 190_000)
        hub.play("AAAAAAAAAA4", 4_000, 100_000)

        assertEquals(2, pixel.sync(hub, 10).sent.events)
        assertEquals(1, ipad.sync(hub, 20).sent.events)
        pixel.sync(hub, 30)
        // a second round changes nothing
        pixel.sync(hub, 40)
        ipad.sync(hub, 50)

        for (s in listOf(hub, pixel.store, ipad.store)) {
            assertEquals(s.device.id, 4, s.events.size)
            assertEquals(4, s.events.map { it.second.uid }.toSet().size)
            assertTrue(s.songs.containsKey("AAAAAAAAAA4"))
        }
    }

    @Test
    fun likesLastWriterWinsAndUnlikePropagates() {
        val hub = MemoryStore("desk")
        val a = Peer(MemoryStore("a"))
        val b = Peer(MemoryStore("b"))
        a.store.songs["S1"] = SyncSong("S1", "Lichtung", "Nebelwald")
        a.store.liked["S1"] = 100
        a.sync(hub, 1_000)
        b.sync(hub, 1_100)
        assertTrue(b.store.liked.containsKey("S1"))
        assertTrue(b.store.songs.containsKey("S1"))

        // b unlikes later, a syncs afterwards: unlike wins everywhere
        b.store.liked.remove("S1")
        b.sync(hub, 2_000)
        a.sync(hub, 2_100)
        assertFalse(a.store.liked.containsKey("S1"))
        assertFalse(hub.liked.containsKey("S1"))

        // a likes again even later: wins again
        a.store.liked["S1"] = null
        a.sync(hub, 3_000)
        b.sync(hub, 3_100)
        assertTrue(b.store.liked.containsKey("S1"))
    }

    @Test
    fun playlistsSyncRenameAndDelete() {
        val hub = MemoryStore("desk")
        val a = Peer(MemoryStore("a"))
        val b = Peer(MemoryStore("b"))
        listOf("S1", "S2").forEach { a.store.songs[it] = SyncSong(it, "Titel $it", "Velvet Static") }
        a.store.playlists["P1"] = "Vor einem Jahr · 14.12.2026" to listOf("S1", "S2")
        a.sync(hub, 1_000)
        b.sync(hub, 1_100)
        assertEquals(listOf("S1", "S2"), b.store.playlists["P1"]?.second)

        b.store.playlists["P1"] = "Umbenannt" to listOf("S2")
        b.sync(hub, 2_000)
        a.sync(hub, 2_100)
        assertEquals("Umbenannt" to listOf("S2"), a.store.playlists["P1"])

        a.store.playlists.remove("P1")
        a.sync(hub, 3_000)
        b.sync(hub, 3_100)
        assertFalse(b.store.playlists.containsKey("P1"))
        assertFalse(hub.playlists.containsKey("P1"))
    }
}
