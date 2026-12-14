package dev.jackderganove.resona.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every device with every other (round 19): three nodes over real sockets, no central hub. */
class SyncMeshTest {
    private class Node(id: String) : AutoCloseable {
        val store = MemoryStore(id)
        val server: SyncSocketServer
        val node: SyncNode

        init {
            lateinit var n: SyncNode
            server = SyncSocketServer({ path, body, host -> n.serve(path, body, host) })
            val port = server.start(0)
            n = SyncNode({ store.device.copy(port = port) }, store, MemoryPeerStore())
            node = n
        }

        fun link(): PairingLink {
            val p = node.startPairing()
            return PairingLink("127.0.0.1", server.port, node.device.id, node.device.name, p.code)
        }

        override fun close() = server.close()
    }

    @Test
    fun historyAndLikesSpreadThroughTheMesh() {
        Node("pixel").use { pixel ->
            Node("ipad").use { ipad ->
                Node("desk").use { desk ->
                    pixel.store.play("AAAAAAAAAA1", 1_000_000, 200_000)
                    ipad.store.play("AAAAAAAAAA2", 2_000_000, 180_000)
                    desk.store.liked["AAAAAAAAAA1"] = 5L

                    // iPad pairs with the phone (phone shows the code), desk pairs with the iPad
                    ipad.node.pair(pixel.link())
                    assertNull("code is used up", pixel.node.pairing)
                    assertEquals(listOf("ipad"), pixel.node.peers().map { it.id })
                    assertEquals(ipad.server.port, pixel.node.peers().single().port)
                    desk.node.pair(ipad.link())

                    // a wrong code is rejected
                    val stranger = Node("x")
                    stranger.use {
                        val l = pixel.link().copy(code = "0000000000AA")
                        val err = runCatching { it.node.pair(l) }.exceptionOrNull() as SyncException
                        assertEquals(SyncException.Kind.BAD_KEY, err.kind)
                    }

                    ipad.node.syncAll() // ipad <-> pixel
                    desk.node.syncAll() // desk <-> ipad: gets the phone's play through the iPad
                    assertEquals(setOf("AAAAAAAAAA1", "AAAAAAAAAA2"), desk.store.events.map { it.second.songId }.toSet())

                    // the phone calls the iPad back (address learned from the pairing)
                    val r = pixel.node.syncAll().single().getOrThrow()
                    assertEquals(1, r.received.likes) // desk's like came via the iPad
                    assertTrue("AAAAAAAAAA1" in pixel.store.liked)
                    assertEquals(2, pixel.store.events.size)

                    // nothing doubles on further rounds
                    repeat(2) {
                        listOf(pixel, ipad, desk).forEach { n -> n.node.syncAll().forEach { it.getOrThrow() } }
                    }
                    listOf(pixel, ipad, desk).forEach { assertEquals(2, it.store.events.size) }
                }
            }
        }
    }
}
