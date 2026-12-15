package dev.jackderganove.resona.desktop.sync

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.jackderganove.resona.desktop.data.Database
import dev.jackderganove.resona.desktop.data.DesktopSyncStore
import dev.jackderganove.resona.sync.DeviceInfo
import dev.jackderganove.resona.sync.PairingLink
import dev.jackderganove.resona.sync.SyncCrypto
import dev.jackderganove.resona.sync.SyncException
import dev.jackderganove.resona.sync.SyncNode
import dev.jackderganove.resona.sync.SyncPeer
import dev.jackderganove.resona.sync.SyncPeerStore
import dev.jackderganove.resona.sync.SyncProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo

/**
 * The desktop in the home network sync (round 19): one device among equals ("every device with
 * every other", Emil's choice). It answers syncs over HTTP on port 47321 (announced via mDNS as
 * _resona-sync._tcp), can show a pairing code and pair with a code shown on another device,
 * and syncs with all paired devices on start, every 15 minutes and by button.
 */
class SyncHub(
    private val db: Database,
    /** Port used by the switch (tests: 0 = any free port). */
    private val listenPort: Int = SyncProtocol.DEFAULT_PORT,
    private val onSynced: () -> Unit = {},
) : AutoCloseable {
    data class Peer(
        val id: String,
        val name: String,
        val platform: String,
        val pairedAt: Long,
        val lastSync: Long?,
        val address: String?,
    )

    data class Pairing(val code: String, val link: PairingLink, val expiresAt: Long)

    enum class Problem { UNREACHABLE, BAD_KEY, REJECTED, PROTOCOL, INPUT, OTHER }

    data class State(
        val running: Boolean = false,
        val port: Int = 0,
        val host: String? = null,
        val peers: List<Peer> = emptyList(),
        val pairing: Pairing? = null,
        val error: String? = null,
        val busy: Boolean = false,
        val problem: Problem? = null,
        /** Peers that were not reachable in the last round (ids). */
        val unreachable: Set<String> = emptySet(),
        /** Switch in the settings: off = no server, no open port, no mDNS, no auto sync. */
        val enabled: Boolean = false,
        /** Newest successful round with any device (either direction). */
        val lastSync: Long? = null,
        /** Sync rounds, failures and merged conflicts, newest first. */
        val log: List<Database.SyncLogRow> = emptyList(),
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val deviceId: String = db.meta("device_id") ?: UUID.randomUUID().toString().also { db.setMeta("device_id", it) }
    private val deviceName: String = runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("Desktop")

    val device: DeviceInfo get() = DeviceInfo(deviceId, deviceName, "desktop", port = _state.value.port.takeIf { it > 0 })

    private val peerStore = DesktopPeerStore(db)
    private val store = DesktopSyncStore(db, DeviceInfo(deviceId, deviceName, "desktop"))
    val node =
        SyncNode({ device }, store, peerStore).also { n ->
            n.onChange = { what -> changed(what) }
            // Rounds another device started (Pixel/iPad syncing with this desktop) are logged too.
            // Only what arrived here is known (the full like/playlist state always goes back, so its
            // size says nothing about what the other device took over).
            n.onServed = { peer, _, r -> db.addSyncLog(peer.name, "served", "${r.events + r.skips}|${r.likes}|${r.playlists}") }
        }
    private var server: HttpServer? = null
    private var mdns: JmDNS? = null
    private var timer: ScheduledExecutorService? = null

    private fun changed(what: String) {
        if (what == "paired") peerStore.peers().maxByOrNull { it.pairedAt }?.let { db.addSyncLog(it.name, "paired", "") }
        _state.update { st -> st.copy(peers = peers(), pairing = st.pairing?.takeIf { node.pairing != null }, lastSync = lastSync(), log = db.syncLog(50)) }
        if (what == "synced") onSynced()
    }

    private fun lastSync(): Long? = peerStore.peers().mapNotNull { it.lastSync }.maxOrNull()

    /** Stored switch; new installs start with sync off, installs with paired devices keep it on. */
    val enabledSetting: Boolean get() = db.meta("sync_enabled")?.let { it == "1" } ?: peerStore.peers().isNotEmpty()

    /** Starts the server if the switch is on (app start). */
    fun startIfEnabled() {
        _state.update { it.copy(enabled = enabledSetting, peers = peers(), lastSync = lastSync(), log = db.syncLog(50)) }
        if (enabledSetting) start()
    }

    fun setEnabled(on: Boolean) {
        db.setMeta("sync_enabled", if (on) "1" else "0")
        if (on) start() else stop()
        _state.update { it.copy(enabled = on) }
    }

    fun clearLog() {
        db.clearSyncLog()
        _state.update { it.copy(log = emptyList()) }
    }

    fun start(
        port: Int = listenPort,
        autoSync: Boolean = true,
    ) {
        if (server != null) return
        try {
            val s = HttpServer.create(InetSocketAddress(port), 16)
            s.executor = Executors.newFixedThreadPool(2) { r -> Thread(r, "sync-hub").apply { isDaemon = true } }
            s.createContext("/v1/") { ex -> handle(ex) }
            s.start()
            server = s
            val host = lanAddress()
            _state.update { it.copy(running = true, enabled = true, port = s.address.port, host = host?.hostAddress, peers = peers(), error = null) }
            Thread({
                runCatching {
                    val m = JmDNS.create(host)
                    m.registerService(ServiceInfo.create(SyncProtocol.SERVICE_TYPE + ".local.", "Resona " + deviceName, s.address.port, 0, 0, mapOf("id" to deviceId, "name" to deviceName, "v" to "1")))
                    mdns = m
                }
            }, "sync-mdns").apply { isDaemon = true }.start()
            if (autoSync) {
                timer =
                    Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "sync-timer").apply { isDaemon = true } }.also {
                        it.scheduleWithFixedDelay({ runCatching { syncAllBlocking() } }, 5, 15 * 60, TimeUnit.SECONDS)
                    }
            }
        } catch (t: Throwable) {
            _state.update { it.copy(running = false, error = t.message ?: t.toString()) }
        }
    }

    /** New pairing code (valid 10 minutes) and QR link for another device. */
    fun startPairing(): Pairing? {
        val st = _state.value
        val host = st.host ?: return null
        val p = node.startPairing()
        val pairing = Pairing(p.code, PairingLink(host, st.port, deviceId, deviceName, p.code), p.expiresAt)
        _state.update { it.copy(pairing = pairing) }
        return pairing
    }

    fun cancelPairing() {
        node.cancelPairing()
        _state.update { it.copy(pairing = null) }
    }

    fun unpair(id: String) {
        val name = peerStore.peers().firstOrNull { it.id == id }?.name
        node.unpair(id)
        if (name != null) db.addSyncLog(name, "removed", "")
        _state.update { it.copy(log = db.syncLog(50)) }
    }

    private fun problemOf(t: Throwable): Problem =
        when ((t as? SyncException)?.kind) {
            SyncException.Kind.UNREACHABLE -> Problem.UNREACHABLE
            SyncException.Kind.BAD_KEY -> Problem.BAD_KEY
            SyncException.Kind.REJECTED -> Problem.REJECTED
            SyncException.Kind.PROTOCOL -> Problem.PROTOCOL
            null -> Problem.OTHER
        }

    /** Pairs with a code shown on another device (link, or address + code). Blocking. */
    fun pairWith(
        linkOrAddress: String,
        code: String?,
    ): Problem? {
        val link = parseInput(linkOrAddress, code) ?: return Problem.INPUT.also { p -> _state.update { it.copy(problem = p) } }
        _state.update { it.copy(busy = true, problem = null) }
        val result = runCatching { node.pair(link) }
        _state.update { it.copy(busy = false, problem = result.exceptionOrNull()?.let(::problemOf)) }
        result.getOrNull()?.let { db.addSyncLog(it.name, "paired", "") }
        if (result.isSuccess) syncAllBlocking()
        return result.exceptionOrNull()?.let(::problemOf)
    }

    /** Syncs with every paired device that has an address. Blocking; failures are shown per device. */
    fun syncAllBlocking() {
        _state.update { it.copy(busy = true, problem = null) }
        val failed = HashSet<String>()
        for (p in peerStore.peers().filter { it.host != null }) {
            runCatching { node.syncWith(p) }
                .onSuccess { o ->
                    val r = o.received
                    val sent = o.sent
                    db.addSyncLog(o.peer.name, "sync", logCounts(sent, r))
                }
                .onFailure { e ->
                    // "not reachable" only for network errors; a refusal is logged as such
                    if ((e as? SyncException)?.kind == SyncException.Kind.UNREACHABLE || e !is SyncException) failed += p.id
                    db.addSyncLog(p.name, "error", (e as? SyncException)?.kind?.name ?: "OTHER")
                }
        }
        _state.update { it.copy(busy = false, unreachable = failed, peers = peers(), lastSync = lastSync(), log = db.syncLog(50)) }
    }

    private fun handle(ex: HttpExchange) {
        try {
            if (ex.requestMethod != "POST") return reply(ex, 405, "")
            val body = ex.requestBody.use { String(it.readNBytes(64 * 1024 * 1024)) }
            val (status, out) = node.serve(ex.requestURI.path, body, ex.remoteAddress?.address?.hostAddress)
            reply(ex, status, out)
        } catch (t: Throwable) {
            runCatching { reply(ex, 500, "error") }
        }
    }

    fun peers(): List<Peer> =
        peerStore.peers().map { Peer(it.id, it.name, it.platform, it.pairedAt, it.lastSync, it.host?.let { h -> "$h:${it.port ?: SyncProtocol.DEFAULT_PORT}" }) }

    private fun reply(ex: HttpExchange, status: Int, body: String) {
        val bytes = body.toByteArray()
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) ex.responseBody.use { it.write(bytes) }
        ex.close()
    }

    override fun close() = stop()

    /** Sync off: server, mDNS and timer stop, the port is closed; pairing codes are dropped. */
    fun stop() {
        node.cancelPairing()
        _state.update { it.copy(pairing = null) }
        timer?.shutdownNow()
        timer = null
        runCatching { mdns?.unregisterAllServices() }
        runCatching { mdns?.close() }
        mdns = null
        server?.stop(0)
        (server?.executor as? java.util.concurrent.ExecutorService)?.shutdownNow()
        server = null
        _state.update { it.copy(running = false, port = 0) }
    }

    companion object {
        /** First private IPv4 address of an interface that is up (Wi-Fi/Ethernet), for the QR code. */
        fun lanAddress(): InetAddress? =
            runCatching {
                NetworkInterface.getNetworkInterfaces().toList()
                    .filter { it.isUp && !it.isLoopback && !it.isVirtual && !it.name.startsWith("docker") && !it.name.startsWith("veth") }
                    .flatMap { it.inetAddresses.toList() }
                    .filterIsInstance<Inet4Address>()
                    .sortedBy { if (it.isSiteLocalAddress) 0 else 1 }
                    .firstOrNull()
            }.getOrNull()

        /** A full resona-sync:// link, or "host[:port]" plus a typed code. */
        fun parseInput(
            linkOrAddress: String,
            code: String?,
        ): PairingLink? {
            PairingLink.parse(linkOrAddress)?.let { return it }
            val text = linkOrAddress.trim()
            val normalized = code?.let(SyncCrypto::normalizeCode) ?: return null
            val port = text.substringAfterLast(':', "").toIntOrNull()
            val host = (if (port != null) text.substringBeforeLast(':') else text).trim().removePrefix("[").removeSuffix("]")
            if (host.isBlank()) return null
            return PairingLink(host, port ?: SyncProtocol.DEFAULT_PORT, "", "", normalized)
        }
    }
    private fun logCounts(sent: dev.jackderganove.resona.sync.SyncCounts, r: dev.jackderganove.resona.sync.SyncCounts) =
        "${sent.events + sent.skips}|${sent.likes}|${sent.playlists}|${r.events + r.skips}|${r.likes}|${r.playlists}"
}

/** Paired devices in the sync_peer table (key as BLOB). */
class DesktopPeerStore(private val db: Database) : SyncPeerStore {
    override fun peers(): List<SyncPeer> =
        synchronized(db) {
            db.connection.createStatement().use { st ->
                st.executeQuery(
                    "SELECT device_id, name, platform, key, host, port, paired_at, last_sync, their_cursor, my_cursor FROM sync_peer ORDER BY paired_at",
                ).use { rs ->
                    buildList {
                        while (rs.next()) {
                            add(
                                SyncPeer(
                                    id = rs.getString(1),
                                    name = rs.getString(2),
                                    platform = rs.getString(3),
                                    keyHex = SyncPeer.hex(rs.getBytes(4)),
                                    host = rs.getString(5),
                                    port = rs.getInt(6).takeIf { !rs.wasNull() },
                                    pairedAt = rs.getLong(7),
                                    lastSync = rs.getLong(8).takeIf { !rs.wasNull() },
                                    theirCursor = rs.getLong(9),
                                    myCursor = rs.getLong(10),
                                ),
                            )
                        }
                    }
                }
            }
        }

    override fun save(peer: SyncPeer) {
        synchronized(db) {
            db.connection.prepareStatement(
                """INSERT OR REPLACE INTO sync_peer(device_id, name, platform, key, host, port, paired_at, last_sync, their_cursor, my_cursor)
                   VALUES(?,?,?,?,?,?,?,?,?,?)""",
            ).use { st ->
                st.setString(1, peer.id)
                st.setString(2, peer.name)
                st.setString(3, peer.platform)
                st.setBytes(4, peer.key)
                st.setString(5, peer.host)
                st.setObject(6, peer.port)
                st.setLong(7, peer.pairedAt)
                st.setObject(8, peer.lastSync)
                st.setLong(9, peer.theirCursor)
                st.setLong(10, peer.myCursor)
                st.executeUpdate()
            }
        }
    }

    override fun remove(id: String) {
        synchronized(db) {
            db.connection.prepareStatement("DELETE FROM sync_peer WHERE device_id = ?").use { st ->
                st.setString(1, id)
                st.executeUpdate()
            }
        }
    }
}
