package dev.jackderganove.resona.sync

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncProtocolTest {
    @Test
    fun codeFormatAndNormalisation() {
        val c = SyncCrypto.newCode()
        assertEquals(12, c.length)
        assertEquals(c, SyncCrypto.normalizeCode(SyncCrypto.formatCode(c).lowercase()))
        assertEquals("0123456789AB", SyncCrypto.normalizeCode("oI23-4567 89ab"))
        assertNull(SyncCrypto.normalizeCode("ABC"))
        assertNull(SyncCrypto.normalizeCode("UUUUUUUUUUUU"))
    }

    /** Fixed vector: the iPad (CommonCrypto) and Android must derive exactly these bytes. */
    @Test
    fun keyDerivationVector() {
        val key = SyncCrypto.deriveKey("0123456789AB", "desk-1")
        assertEquals(32, key.size)
        assertEquals(KEY_HEX, key.joinToString("") { "%02x".format(it) })
    }

    @Test
    fun sealOpenAndTamper() {
        val key = SyncCrypto.deriveKey("0123456789AB", "desk-1")
        val env = SyncCrypto.seal(key, "pixel", "/v1/sync", "hallo".toByteArray(), time = 5)
        assertArrayEquals("hallo".toByteArray(), SyncCrypto.open(key, "/v1/sync", env))
        assertTrue(runCatching { SyncCrypto.open(key, "/v1/hello", env) }.isFailure)
        assertTrue(runCatching { SyncCrypto.open(key, "/v1/sync", env.copy(time = 6)) }.isFailure)
        assertTrue(runCatching { SyncCrypto.open(key, "/v1/sync", env.copy(device = "ipad")) }.isFailure)
        val other = SyncCrypto.deriveKey("0123456789AC", "desk-1")
        assertTrue(runCatching { SyncCrypto.open(other, "/v1/sync", env) }.isFailure)
    }

    /** Fixed envelope (nonce 00..0b, made with Python's cryptography); the iPad opens the same one. */
    @Test
    fun opensFixedEnvelope() {
        val key = SyncCrypto.deriveKey("0123456789AB", "desk-1")
        val env = SyncEnvelope(device = "pixel", time = 5, nonce = "AAECAwQFBgcICQoL", data = "OwDxlbq4EaWrVnDO5EvWKoVMQ044")
        assertEquals("hallo", String(SyncCrypto.open(key, "/v1/sync", env)))
    }

    @Test
    fun gateRejectsReplayUnknownAndSkew() {
        val key = SyncCrypto.deriveKey("0123456789AB", "desk-1")
        val gate = SyncGate { if (it == "pixel") key else null }
        val now = 1_000_000_000L
        val body = SyncWire.seal(key, "pixel", "/v1/sync", "x", now)
        assertTrue(gate.check("/v1/sync", body, now) is SyncGate.Check.Ok)
        assertEquals(403, (gate.check("/v1/sync", body, now) as SyncGate.Check.Denied).status)
        assertEquals(401, (gate.check("/v1/sync", SyncWire.seal(key, "ipad", "/v1/sync", "x", now), now) as SyncGate.Check.Denied).status)
        val old = SyncWire.seal(key, "pixel", "/v1/sync", "x", now - 11 * 60_000)
        assertEquals(403, (gate.check("/v1/sync", old, now) as SyncGate.Check.Denied).status)
    }

    @Test
    fun pairingLinkRoundTrip() {
        val l = PairingLink("192.168.178.20", 47321, "desk-1", "Esprimo Küche", "0123456789AB")
        val uri = l.toUri()
        assertEquals(l, PairingLink.parse(uri))
        assertNull(PairingLink.parse("https://example.com"))
        assertNull(PairingLink.parse("resona-sync://pair?h=x&p=99999&d=a&c=0123456789AB"))
    }

    @Test
    fun deterministicIds() {
        assertEquals(SyncIds.eventUid("A", 1, 2), SyncIds.eventUid("A", 1, 2))
        assertTrue(SyncIds.eventUid("A", 1, 2) != SyncIds.skipUid("A", 1, 2))
        assertEquals(EVENT_UID, SyncIds.eventUid("AAAAAAAAAA1", 1_765_000_000_000, 200_000))
    }

    @Test
    fun jsonIsStable() {
        val r = SyncRequest(DeviceInfo("pixel", "Pixel", "android"), 0, SyncBundle(likes = listOf(SyncLike("S1", true, 5))))
        val text = SyncProtocol.json.encodeToString(SyncRequest.serializer(), r)
        assertEquals(JSON, text)
    }

    companion object {
        // Checked independently (Python hashlib); the Swift twin asserts the same values.
        const val KEY_HEX = "627808a0298e3ac338a5395599ec347174268881b96478610b101bf64404f76c"
        const val EVENT_UID = "d3f6f4a6873bc269af3006621adadf85"
        const val JSON =
            """{"device":{"id":"pixel","name":"Pixel","platform":"android","protocol":1},"since":0,"bundle":{"songs":[],"events":[],"skips":[],"likes":[{"songId":"S1","liked":true,"changedAt":5}],"playlists":[]}}"""
    }
}
