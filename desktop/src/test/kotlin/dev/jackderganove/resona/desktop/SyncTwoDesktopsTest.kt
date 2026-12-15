package dev.jackderganove.resona.desktop

import dev.jackderganove.resona.desktop.data.Database
import dev.jackderganove.resona.desktop.data.Track
import dev.jackderganove.resona.desktop.sync.SyncHub
import dev.jackderganove.resona.sync.SyncCrypto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.Socket
import java.nio.file.Files

/**
 * Round 19 point 3 between two desktop instances over real HTTP (stands in for Pixel/iPad until
 * the device test): like, new playlist, history, conflict, delete, offline, removal, sync off.
 */
class SyncTwoDesktopsTest {
    private fun db() = Database(File(Files.createTempDirectory("resona-sync2").toFile(), "r.db"))

    private val s1 = Track("AAAAAAAAAA1", "Lichtung", "Nebelwald", null, 200_000, null)
    private val s2 = Track("AAAAAAAAAA2", "Kaltes Glas", "Velvet Static", null, 180_000, null)
    private val s3 = Track("AAAAAAAAAA3", "Morgenfrost", "Nebelwald", null, 210_000, null)
    private val s4 = Track("AAAAAAAAAA4", "Signalfeuer", "Velvet Static", null, 190_000, null)

    private fun ids(db: Database, name: String) = db.playlists().firstOrNull { it.name == name }?.let { p -> db.playlistTracks(p.id).map { it.id } }

    @Test
    fun fullRoundBetweenTwoDesktops() {
        val db1 = db()
        val db2 = db()
        val one = SyncHub(db1, listenPort = 0)
        val two = SyncHub(db2, listenPort = 0)
        try {
            // sync starts switched off: no port
            one.startIfEnabled()
            assertFalse(one.state.value.running)
            one.setEnabled(true)
            two.setEnabled(true)
            assertTrue(one.state.value.running && two.state.value.running)
            val port1 = one.state.value.port
            if (one.state.value.host == null) return // no network interface in this sandbox

            // pair (typed address + code)
            val code = one.node.startPairing().code
            assertNull(two.pairWith("127.0.0.1:$port1", SyncCrypto.formatCode(code)))

            // like, new playlist and history on one device → appear on the other
            db1.setLiked(s1, true)
            val pid = db1.createPlaylist("Abendrunde", listOf(s1, s2))
            db1.insertEvent(s2, 1_000_000, 180_000, 180_000, false)
            two.syncAllBlocking()
            assertTrue(db2.isLiked(s1.id))
            assertEquals(listOf(s1.id, s2.id), ids(db2, "Abendrunde"))
            assertEquals(1, db2.counts().first)
            assertTrue(two.state.value.lastSync != null)
            Thread.sleep(10)

            // conflict: both change the playlist before the next sync → merged, nothing lost
            db1.addToPlaylist(pid, s3)
            db2.addToPlaylist(pid, s4)
            two.syncAllBlocking()
            one.syncAllBlocking()
            val merged = setOf(s1.id, s2.id, s3.id, s4.id)
            assertEquals(merged, ids(db1, "Abendrunde")!!.toSet())
            assertEquals(ids(db1, "Abendrunde"), ids(db2, "Abendrunde"))
            val conflicts = (db1.syncLog() + db2.syncLog()).filter { it.kind == "conflict" }
            assertEquals(1, conflicts.size)
            assertTrue(conflicts.single().detail.startsWith("playlist|merged|"))
            assertTrue(one.state.value.log.isNotEmpty() || two.state.value.log.isNotEmpty())
            Thread.sleep(10)

            // delete is transferred
            db1.deletePlaylist(pid)
            db1.setLiked(s1, false)
            one.syncAllBlocking()
            assertNull(ids(db2, "Abendrunde"))
            assertFalse(db2.isLiked(s1.id))

            // device offline, later back: catches up
            two.setEnabled(false)
            db1.insertEvent(s3, 2_000_000, 200_000, 200_000, false)
            one.syncAllBlocking()
            assertTrue(one.state.value.unreachable.isNotEmpty())
            assertEquals("error", db1.syncLog().first().kind)
            two.setEnabled(true)
            two.syncAllBlocking()
            assertEquals(2, db2.counts().first)

            // remove device: the removed one is rejected
            one.unpair(two.device.id)
            assertEquals("removed", db1.syncLog().first().kind)
            two.syncAllBlocking()
            // a refusal is not "not reachable", it is logged as rejected
            assertTrue(two.state.value.unreachable.isEmpty())
            assertEquals("error", db2.syncLog().first().kind)
            assertTrue(db2.syncLog().first().detail in setOf("BAD_KEY", "REJECTED"))

            // sync off: the port is closed
            one.setEnabled(false)
            assertTrue(runCatching { Socket("127.0.0.1", port1).close() }.isFailure)
            assertFalse(one.state.value.running)
        } finally {
            one.close()
            two.close()
            db1.close()
            db2.close()
        }
    }
}
