package dev.jackderganove.resona.desktop

import dev.jackderganove.resona.desktop.data.Database
import dev.jackderganove.resona.desktop.data.DesktopSyncStore
import dev.jackderganove.resona.desktop.data.Track
import dev.jackderganove.resona.desktop.sync.SyncHub
import dev.jackderganove.resona.sync.DeviceInfo
import dev.jackderganove.resona.sync.SyncCrypto
import dev.jackderganove.resona.sync.SyncEngine
import dev.jackderganove.resona.sync.SyncException
import dev.jackderganove.resona.sync.SyncHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Real HTTP round trip: a second desktop database acts as the phone. */
class SyncHubTest {
    private fun db() = Database(File(Files.createTempDirectory("resona-sync").toFile(), "r.db"))

    private val a = Track("AAAAAAAAAA1", "Lichtung", "Nebelwald", null, 200_000, null)
    private val b = Track("AAAAAAAAAA2", "Kaltes Glas", "Velvet Static", null, 180_000, null)

    @Test
    fun pairAndSyncOverHttp() {
        val hubDb = db()
        val phoneDb = db()
        SyncHub(hubDb).use { hub ->
            hub.start(port = 0, autoSync = false)
            val port = hub.state.value.port
            assertTrue(hub.state.value.running)
            if (hub.state.value.host == null) return // no network interface in this sandbox
            val pairing = assertNotNull(hub.startPairing()).let { hub.state.value.pairing!! }

            // phone: library + history
            phoneDb.insertEvent(a, 1_000_000, 200_000, 200_000, false)
            phoneDb.setLiked(b, true, now = 5_000)
            hubDb.insertEvent(b, 2_000_000, 180_000, 180_000, false)

            val phone = DeviceInfo("pixel-test", "Pixel", "android")
            // typed code without the QR link: the hub id comes from the public info endpoint
            assertEquals(hub.device.id, SyncHttpClient.info("127.0.0.1", port).id)
            val key = SyncCrypto.deriveKey(pairing.code, SyncHttpClient.info("127.0.0.1", port).id)
            val client = SyncHttpClient("127.0.0.1", port, key, phone.id)

            // wrong code is rejected
            val bad = SyncHttpClient("127.0.0.1", port, SyncCrypto.deriveKey("0000000000AA", hub.device.id), phone.id)
            val err = runCatching { bad.hello(phone) }.exceptionOrNull() as SyncException
            assertEquals(SyncException.Kind.BAD_KEY, err.kind)

            assertEquals(hub.device.id, client.hello(phone).id)
            assertNull("code is used up", hub.state.value.pairing)
            assertEquals(listOf("pixel-test"), hub.state.value.peers.map { it.id })

            val store = DesktopSyncStore(phoneDb, phone)
            val r1 = SyncEngine.syncWith(store, 0, 0) { client.sync(it) }
            assertEquals(1, r1.sent.events)
            assertEquals(1, r1.sent.likes)
            assertEquals(1, r1.received.events)
            // second round: nothing new, cursors advance
            val r2 = SyncEngine.syncWith(store, r1.hubCursor, r1.localCursor) { client.sync(it) }
            assertEquals(0, r2.sent.events)

            assertEquals(2 to 0, hubDb.counts())
            assertEquals(2 to 0, phoneDb.counts())
            assertTrue(hubDb.isLiked(b.id))
            assertNotNull(hub.state.value.peers.single().lastSync)
        }
    }

    /** Two desktops: the second pairs with the first by typed address + code and both sync. */
    @Test
    fun desktopPairsWithDesktop() {
        val db1 = db()
        val db2 = db()
        SyncHub(db1).use { one ->
            SyncHub(db2).use { two ->
                one.start(port = 0, autoSync = false)
                two.start(port = 0, autoSync = false)
                if (one.state.value.host == null) return
                db1.insertEvent(a, 1_000_000, 200_000, 200_000, false)
                db2.insertEvent(b, 2_000_000, 180_000, 180_000, false)
                val pairing = one.startPairing()!!
                assertNull(two.pairWith("127.0.0.1:${one.state.value.port}", SyncCrypto.formatCode(pairing.code)))
                assertEquals(2 to 0, db1.counts())
                assertEquals(2 to 0, db2.counts())
                // the first one knows the second's address now and can call it back
                assertEquals("127.0.0.1:${two.state.value.port}", one.peers().single().address)
                db1.insertEvent(a, 3_000_000, 200_000, 200_000, false)
                one.syncAllBlocking()
                assertTrue(one.state.value.unreachable.isEmpty())
                assertEquals(3 to 0, db2.counts())
            }
        }
    }
}
