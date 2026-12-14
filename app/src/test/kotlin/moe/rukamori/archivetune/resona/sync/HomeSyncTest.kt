package moe.rukamori.archivetune.resona.sync

import dev.jackderganove.resona.sync.PairingLink
import dev.jackderganove.resona.sync.SyncProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId

class HomeSyncTest {
    @Test
    fun parsesQrLink() {
        val link = PairingLink("192.168.1.20", 47321, "desk-1", "Esprimo", "0123456789AB")
        assertEquals(link, HomeSync.parseInput(link.toUri(), null))
    }

    @Test
    fun parsesAddressAndCode() {
        val p = HomeSync.parseInput(" 192.168.1.20:5000 ", "0123-4567-89ab")!!
        assertEquals("192.168.1.20", p.host)
        assertEquals(5000, p.port)
        assertEquals("0123456789AB", p.code)
        assertEquals("", p.hubId) // asked from the hub (/v1/info) when pairing
        assertEquals(SyncProtocol.DEFAULT_PORT, HomeSync.parseInput("192.168.1.20", "0123456789AB")!!.port)
    }

    @Test
    fun rejectsIncompleteInput() {
        assertNull(HomeSync.parseInput("192.168.1.20", ""))
        assertNull(HomeSync.parseInput("", "0123456789AB"))
        assertNull(HomeSync.parseInput("192.168.1.20", "short"))
    }

    @Test
    fun roomTimeRoundTrip() {
        val berlin = ZoneId.of("Europe/Berlin")
        val real = 1_765_000_000_000L // December: UTC+1
        val stored = SyncTime.realToStored(real, berlin)
        assertEquals(real + 3_600_000L, stored)
        assertEquals(real, SyncTime.storedToReal(stored, berlin))
        val summer = 1_752_000_000_000L // July: UTC+2
        assertEquals(summer + 7_200_000L, SyncTime.realToStored(summer, berlin))
    }
}
