package dev.jackderganove.resona.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket

/**
 * Round 19 completion: concurrent changes, deletes, offline devices, removing a device and the
 * security rules, over real sockets between two or three nodes (like desktop ↔ desktop).
 */
class SyncConflictTest {
    private class Node(id: String) : AutoCloseable {
        val store = MemoryStore(id)
        var server = SyncSocketServer({ path, body, host -> node.serve(path, body, host) })
        var port = server.start(0)
        val node: SyncNode = SyncNode({ store.device.copy(port = port) }, store, MemoryPeerStore())

        fun link(): PairingLink = PairingLink("127.0.0.1", port, node.device.id, node.device.name, node.startPairing().code)

        fun goOffline() = server.close()

        fun comeBack() {
            server = SyncSocketServer({ path, body, host -> node.serve(path, body, host) })
            port = server.start(port)
        }

        fun syncAll() = node.syncAll().forEach { it.getOrThrow() }

        override fun close() = server.close()
    }

    private fun pairAndSync(a: Node, b: Node) {
        a.node.pair(b.link())
        a.syncAll()
    }

    @Test
    fun concurrentPlaylistEditsAreMergedAndNothingIsLost() {
        Node("desk").use { desk ->
            Node("desk2").use { desk2 ->
                desk.store.playlists["P1"] = "Abendrunde" to listOf("S1", "S2")
                pairAndSync(desk2, desk)
                assertEquals(listOf("S1", "S2"), desk2.store.playlists["P1"]!!.second)
                Thread.sleep(5)

                // both change the same playlist before the next sync
                desk.store.playlists["P1"] = "Abendrunde" to listOf("S1", "S2", "S3")
                desk2.store.playlists["P1"] = "Abendrunde" to listOf("S4", "S1", "S2")
                desk2.syncAll()
                desk2.syncAll()

                val a = desk.store.playlists["P1"]!!.second
                val b = desk2.store.playlists["P1"]!!.second
                assertEquals(a, b)
                assertEquals(setOf("S1", "S2", "S3", "S4"), a.toSet())
                assertEquals(4, a.size)
                // logged once, on the device that merged it
                val log = desk.store.conflictLog + desk2.store.conflictLog
                assertEquals(1, log.size)
                assertEquals("merged", log.single().second.resolution)
                assertEquals("Abendrunde", log.single().second.name)
            }
        }
    }

    @Test
    fun deleteIsTransferredButDeleteAgainstEditKeepsThePlaylist() {
        Node("desk").use { desk ->
            Node("desk2").use { desk2 ->
                desk.store.playlists["P1"] = "Weg damit" to listOf("S1")
                desk.store.playlists["P2"] = "Umstritten" to listOf("S1")
                pairAndSync(desk2, desk)
                Thread.sleep(5)

                // plain delete: desk deletes, desk2 did nothing → gone everywhere
                desk.store.playlists.remove("P1")
                // conflict: desk deletes P2, desk2 adds a song to it at the same time
                desk.store.playlists.remove("P2")
                desk2.store.playlists["P2"] = "Umstritten" to listOf("S1", "S5")
                desk2.syncAll()
                desk2.syncAll()

                for (s in listOf(desk.store, desk2.store)) {
                    assertFalse(s.device.id, "P1" in s.playlists)
                    assertEquals(s.device.id, listOf("S1", "S5"), s.playlists["P2"]?.second)
                }
                assertEquals(listOf("kept"), (desk.store.conflictLog + desk2.store.conflictLog).map { it.second.resolution })
            }
        }
    }

    @Test
    fun likeConflictIsLoggedAndNewestWins() {
        Node("desk").use { desk ->
            Node("desk2").use { desk2 ->
                desk.store.songs["S1"] = SyncSong("S1", "Lichtung", "Nebelwald")
                desk.store.liked["S1"] = 1L
                pairAndSync(desk2, desk)
                Thread.sleep(5)
                // desk2 unlikes, desk unlikes and likes again later; neither synced in between
                desk2.store.liked.remove("S1")
                desk2.store.refreshTracking(System.currentTimeMillis())
                Thread.sleep(5)
                desk.store.liked.remove("S1")
                desk.store.refreshTracking(System.currentTimeMillis())
                Thread.sleep(5)
                desk.store.liked["S1"] = System.currentTimeMillis()
                desk2.syncAll()
                assertEquals(listOf("liked"), (desk.store.conflictLog + desk2.store.conflictLog).map { it.second.resolution })
                assertTrue(desk2.store.liked.containsKey("S1"))
                assertTrue(desk.store.liked.containsKey("S1"))
            }
        }
    }

    @Test
    fun offlineDeviceCatchesUpLater() {
        Node("desk").use { desk ->
            Node("desk2").use { desk2 ->
                pairAndSync(desk2, desk)
                desk.goOffline()
                desk2.store.play("AAAAAAAAAA1", 1_000_000, 200_000)
                desk2.store.playlists["P9"] = "Unterwegs" to listOf("AAAAAAAAAA1")
                val r = desk2.node.syncAll().single()
                assertEquals(SyncException.Kind.UNREACHABLE, (r.exceptionOrNull() as SyncException).kind)
                desk.comeBack()
                desk2.syncAll()
                assertEquals(1, desk.store.events.size)
                assertEquals("Unterwegs", desk.store.playlists["P9"]?.first)
            }
        }
    }

    @Test
    fun removedDeviceIsRejectedAndCanPairAgain() {
        Node("desk").use { desk ->
            Node("desk2").use { desk2 ->
                pairAndSync(desk2, desk)
                desk.node.unpair(desk2.node.device.id)
                assertTrue(desk.node.peers().isEmpty())
                val err = desk2.node.syncAll().single().exceptionOrNull() as SyncException
                assertTrue(err.kind == SyncException.Kind.BAD_KEY || err.kind == SyncException.Kind.REJECTED)
                desk2.node.unpair(desk.node.device.id)
                pairAndSync(desk2, desk)
                assertEquals(1, desk.node.peers().size)
            }
        }
    }

    @Test
    fun pairingCodeIsShortLivedAndSingleUse() {
        Node("desk").use { desk ->
            Node("desk2").use { desk2 ->
                // a code from 11 minutes ago is expired
                val old = desk.node.startPairing(System.currentTimeMillis() - 11 * 60_000)
                val link = PairingLink("127.0.0.1", desk.port, desk.node.device.id, "", old.code)
                assertTrue(runCatching { desk2.node.pair(link) }.isFailure)
                // a fresh code works once, then it is gone
                val fresh = desk.link()
                desk2.node.pair(fresh)
                Node("third").use { third -> assertTrue(runCatching { third.node.pair(fresh) }.isFailure) }
            }
        }
    }

    @Test
    fun onlyHomeNetworkAndNoPortWhenOff() {
        Node("desk").use { desk ->
            assertEquals(403, desk.node.serve(SyncProtocol.PATH_INFO, "", "8.8.8.8").first)
            assertEquals(403, desk.node.serve(SyncProtocol.PATH_INFO, "", "2001:4860::8888").first)
            assertEquals(200, desk.node.serve(SyncProtocol.PATH_INFO, "", "192.168.178.20").first)
            for (h in listOf("10.0.0.2", "172.16.5.1", "169.254.1.1", "127.0.0.1", "fd12::1", "fe80::1%wlan0", "::ffff:192.168.1.4")) assertTrue(h, SyncNet.isLocal(h))
            for (h in listOf("100.100.1.1", "1.1.1.1", "example.org", "::ffff:8.8.8.8")) assertFalse(h, SyncNet.isLocal(h))
            val err = runCatching { Node("x").use { it.node.pair(PairingLink("1.1.1.1", 47321, "id", "", "ABCDEFGHJKLM")) } }.exceptionOrNull() as SyncException
            assertEquals(SyncException.Kind.REJECTED, err.kind)
            // sync off = server closed: the port no longer accepts connections
            val port = desk.port
            desk.goOffline()
            // A free port in the ephemeral range can "connect" to itself (Linux TCP self-connect when
            // the client gets the same port as source port): that is not a listener, so it counts as refused.
            fun accepted(): Boolean =
                runCatching { java.net.Socket("127.0.0.1", port).use { it.localPort != port } }.getOrDefault(false)
            val refused = (1..20).any { !accepted() || run { Thread.sleep(100); false } }
            assertTrue("port $port still accepts connections after sync off", refused)
            ServerSocket(port).close() // and is free again
        }
    }
}
