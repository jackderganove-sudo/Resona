package dev.jackderganove.resona.sync

import kotlinx.serialization.Serializable

/**
 * A paired device. Every device can pair with every other (Emil's choice, round 19): each one
 * is server and client. Cursors per direction: [theirCursor] = how far we received the peer's
 * own sequence, [myCursor] = how far we sent ours to it (only for syncs we start).
 */
@Serializable
data class SyncPeer(
    val id: String,
    val name: String,
    val platform: String,
    val keyHex: String,
    val host: String? = null,
    val port: Int? = null,
    val pairedAt: Long = 0,
    val lastSync: Long? = null,
    val theirCursor: Long = 0,
    val myCursor: Long = 0,
) {
    val key: ByteArray get() = ByteArray(keyHex.length / 2) { keyHex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    companion object {
        fun hex(key: ByteArray) = key.joinToString("") { "%02x".format(it) }
    }
}

/** Where a platform keeps its paired devices (SQLite table, SharedPreferences, …). */
interface SyncPeerStore {
    fun peers(): List<SyncPeer>

    fun save(peer: SyncPeer)

    fun remove(id: String)

    fun peer(id: String): SyncPeer? = peers().firstOrNull { it.id == id }
}

/** Peer list in memory (tests; JSON-backed stores build on it). */
open class MemoryPeerStore(initial: List<SyncPeer> = emptyList()) : SyncPeerStore {
    protected val map = LinkedHashMap<String, SyncPeer>().apply { initial.forEach { put(it.id, it) } }

    @Synchronized override fun peers(): List<SyncPeer> = map.values.toList()

    @Synchronized override fun save(peer: SyncPeer) {
        map[peer.id] = peer
        changed()
    }

    @Synchronized override fun remove(id: String) {
        map.remove(id)
        changed()
    }

    protected open fun changed() {}
}

/**
 * One device in the sync mesh: answers /v1/info, /v1/hello and /v1/sync ([serve], called by the
 * platform's HTTP server) and syncs with its peers ([pair], [syncWith], [syncAll]).
 * Platform-free; the transport is plain HTTP with an AES-GCM body (SyncWire).
 */
class SyncNode(
    private val deviceInfo: () -> DeviceInfo,
    private val store: SyncStore,
    private val peers: SyncPeerStore,
    private val clientFactory: (host: String, port: Int, key: ByteArray, deviceId: String) -> SyncClientApi = { h, p, k, d -> SyncHttpClient(h, p, k, d) },
    private val infoLookup: (host: String, port: Int) -> DeviceInfo = { h, p -> SyncHttpClient.info(h, p) },
) {
    interface SyncClientApi {
        fun hello(info: DeviceInfo): DeviceInfo

        fun sync(request: SyncRequest): SyncResponse
    }

    data class Pairing(val code: String, val expiresAt: Long)

    data class Outcome(val peer: SyncPeer, val sent: SyncCounts, val received: SyncCounts)

    val device: DeviceInfo get() = deviceInfo()

    private val gate = SyncGate(::keyFor)
    private val lock = Any()

    @Volatile var pairing: Pairing? = null
        private set
    private var pendingKey: ByteArray? = null

    /** Called after anything changed (incoming sync, pairing, peers). */
    @Volatile var onChange: (String) -> Unit = {}

    /**
     * Called after another device synced with this one (server side), for the sync log:
     * [sent] = what went back to it (bundle size), [received] = what was applied here.
     */
    @Volatile var onServed: (peer: SyncPeer, sent: SyncCounts, received: SyncCounts) -> Unit = { _, _, _ -> }

    fun peers(): List<SyncPeer> = peers.peers()

    /** New pairing code (valid 10 minutes); another device types it or scans the QR link. */
    fun startPairing(now: Long = System.currentTimeMillis()): Pairing {
        val code = SyncCrypto.newCode()
        pendingKey = SyncCrypto.deriveKey(code, device.id)
        return Pairing(code, now + 10 * 60_000).also { pairing = it }
    }

    fun cancelPairing() {
        pendingKey = null
        pairing = null
    }

    fun unpair(id: String) {
        peers.remove(id)
        onChange("unpair")
    }

    private fun keyFor(deviceId: String): ByteArray? {
        peers.peer(deviceId)?.let { return it.key }
        val p = pairing ?: return null
        if (System.currentTimeMillis() > p.expiresAt) return null
        return pendingKey
    }

    /** Server side. Returns HTTP status and body. [remoteHost] = address the request came from. */
    fun serve(
        path: String,
        body: String,
        remoteHost: String?,
    ): Pair<Int, String> {
        // Home network only: requests from public addresses are refused before anything else.
        if (remoteHost != null && !SyncNet.isLocal(remoteHost)) return 403 to "not local"
        if (path == SyncProtocol.PATH_INFO) return 200 to SyncProtocol.json.encodeToString(DeviceInfo.serializer(), device)
        if (path != SyncProtocol.PATH_HELLO && path != SyncProtocol.PATH_SYNC) return 404 to "not found"
        return try {
            when (val c = gate.check(path, body)) {
                is SyncGate.Check.Denied -> c.status to c.reason
                is SyncGate.Check.Ok ->
                    if (path == SyncProtocol.PATH_HELLO) {
                        val info = SyncProtocol.json.decodeFromString(DeviceInfo.serializer(), String(c.plain))
                        if (info.id != c.device) return 400 to "device mismatch"
                        val old = peers.peer(info.id)
                        peers.save(
                            SyncPeer(
                                id = info.id,
                                name = info.name,
                                platform = info.platform,
                                keyHex = SyncPeer.hex(c.key),
                                host = remoteHost ?: old?.host,
                                port = info.port ?: old?.port,
                                pairedAt = old?.pairedAt ?: System.currentTimeMillis(),
                                lastSync = old?.lastSync,
                                theirCursor = if (old?.keyHex == SyncPeer.hex(c.key)) old.theirCursor else 0,
                                myCursor = if (old?.keyHex == SyncPeer.hex(c.key)) old.myCursor else 0,
                            ),
                        )
                        // A used code is gone: the next device needs a new one.
                        if (pendingKey?.contentEquals(c.key) == true) cancelPairing()
                        onChange("paired")
                        200 to SyncWire.seal(c.key, device.id, path, device)
                    } else {
                        val req = SyncProtocol.json.decodeFromString(SyncRequest.serializer(), String(c.plain))
                        val peer = peers.peer(c.device)
                        if (req.device.id != c.device || peer == null) return 401 to "not paired"
                        val res = synchronized(lock) { SyncEngine.handle(store, req, since = peer.lastSync ?: 0L) }
                        val updated =
                            peer.copy(
                                name = req.device.name,
                                host = remoteHost ?: peer.host,
                                port = req.device.port ?: peer.port,
                                lastSync = System.currentTimeMillis(),
                            )
                        peers.save(updated)
                        val b = res.bundle
                        runCatching { onServed(updated, SyncCounts(b.events.size, b.skips.size, b.likes.size, b.playlists.size), res.applied) }
                        onChange("synced")
                        200 to SyncWire.seal(c.key, device.id, path, res)
                    }
            }
        } catch (t: Throwable) {
            500 to "error"
        }
    }

    /** Client side pairing with a code shown on another device. Returns the new peer. */
    fun pair(link: PairingLink): SyncPeer {
        if (!SyncNet.isLocalTarget(link.host)) throw SyncException(SyncException.Kind.REJECTED, "not local")
        val hubId = link.hubId.ifBlank { infoLookup(link.host, link.port).id }
        val key = SyncCrypto.deriveKey(link.code, hubId)
        val me = device
        val info = clientFactory(link.host, link.port, key, me.id).hello(me)
        val peer =
            SyncPeer(
                id = info.id,
                name = info.name,
                platform = info.platform,
                keyHex = SyncPeer.hex(key),
                host = link.host,
                port = link.port,
                pairedAt = System.currentTimeMillis(),
            )
        peers.save(peer)
        onChange("paired")
        return peer
    }

    /** One sync round with [peer] (we are the client). Updates cursors and address. */
    fun syncWith(
        peer: SyncPeer,
        now: Long = System.currentTimeMillis(),
    ): Outcome {
        val host = peer.host ?: throw SyncException(SyncException.Kind.UNREACHABLE, "no address")
        if (!SyncNet.isLocalTarget(host)) throw SyncException(SyncException.Kind.REJECTED, "not local")
        val port = peer.port ?: SyncProtocol.DEFAULT_PORT
        val client = clientFactory(host, port, peer.key, device.id)
        val r =
            synchronized(lock) {
                SyncEngine.syncWith(store, peer.theirCursor, peer.myCursor, now, since = peer.lastSync ?: 0L) { client.sync(it.copy(device = device)) }
            }
        val updated =
            (peers.peer(peer.id) ?: peer).copy(
                name = r.hub.name,
                platform = r.hub.platform,
                // end of the round (local clock): what the peer stamped during it is not "newer"
                lastSync = maxOf(now, System.currentTimeMillis()),
                theirCursor = r.hubCursor,
                myCursor = r.localCursor,
            )
        peers.save(updated)
        onChange("synced")
        return Outcome(updated, r.sent, r.received)
    }

    /** Syncs with every peer that has an address; failures are collected, not thrown. */
    fun syncAll(): List<Result<Outcome>> =
        peers.peers().filter { it.host != null }.map { p -> runCatching { syncWith(p) } }
}
