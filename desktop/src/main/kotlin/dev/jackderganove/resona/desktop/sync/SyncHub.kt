package dev.jackderganove.resona.desktop.sync

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.jackderganove.resona.desktop.data.Database
import dev.jackderganove.resona.desktop.data.DesktopSyncStore
import dev.jackderganove.resona.sync.DeviceInfo
import dev.jackderganove.resona.sync.PairingLink
import dev.jackderganove.resona.sync.SyncCrypto
import dev.jackderganove.resona.sync.SyncEngine
import dev.jackderganove.resona.sync.SyncGate
import dev.jackderganove.resona.sync.SyncProtocol
import dev.jackderganove.resona.sync.SyncRequest
import dev.jackderganove.resona.sync.SyncWire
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
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo

/**
 * The desktop as home network sync hub: HTTP on port 47321 (body AES-GCM encrypted per device),
 * announced via mDNS as _resona-sync._tcp. Phones/iPad pair once with a code (QR) and then sync.
 */
class SyncHub(
    private val db: Database,
    private val onSynced: () -> Unit = {},
) : AutoCloseable {
    data class Peer(val id: String, val name: String, val platform: String, val pairedAt: Long, val lastSync: Long?)

    data class Pairing(val code: String, val link: PairingLink, val expiresAt: Long)

    data class State(
        val running: Boolean = false,
        val port: Int = 0,
        val host: String? = null,
        val peers: List<Peer> = emptyList(),
        val pairing: Pairing? = null,
        val error: String? = null,
        val lastEvent: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    val device: DeviceInfo =
        DeviceInfo(
            id = db.meta("device_id") ?: UUID.randomUUID().toString().also { db.setMeta("device_id", it) },
            name = runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("Desktop"),
            platform = "desktop",
        )
    private val store = DesktopSyncStore(db, device)
    private var server: HttpServer? = null
    private var mdns: JmDNS? = null
    private val gate = SyncGate(::keyFor)

    @Volatile private var pendingKey: Pair<String, ByteArray>? = null

    fun start(port: Int = SyncProtocol.DEFAULT_PORT) {
        if (server != null) return
        try {
            val s = HttpServer.create(InetSocketAddress(port), 16)
            s.executor = Executors.newFixedThreadPool(2) { r -> Thread(r, "sync-hub").apply { isDaemon = true } }
            s.createContext(SyncProtocol.PATH_HELLO) { ex -> handle(ex, SyncProtocol.PATH_HELLO) }
            s.createContext(SyncProtocol.PATH_SYNC) { ex -> handle(ex, SyncProtocol.PATH_SYNC) }
            s.createContext(SyncProtocol.PATH_INFO) { ex ->
                runCatching { ex.requestBody.use { it.readBytes() } }
                reply(ex, 200, SyncProtocol.json.encodeToString(DeviceInfo.serializer(), device))
            }
            s.start()
            server = s
            val host = lanAddress()
            _state.update { it.copy(running = true, port = s.address.port, host = host?.hostAddress, peers = peers(), error = null) }
            Thread({
                runCatching {
                    val m = JmDNS.create(host)
                    m.registerService(ServiceInfo.create(SyncProtocol.SERVICE_TYPE + ".local.", "Resona " + device.name, s.address.port, 0, 0, mapOf("id" to device.id, "name" to device.name, "v" to "1")))
                    mdns = m
                }
            }, "sync-mdns").apply { isDaemon = true }.start()
        } catch (t: Throwable) {
            _state.update { it.copy(running = false, error = t.message ?: t.toString()) }
        }
    }

    /** New pairing code (valid 10 minutes) and QR link. */
    fun startPairing(now: Long = System.currentTimeMillis()): Pairing? {
        val st = _state.value
        val host = st.host ?: return null
        val code = SyncCrypto.newCode()
        pendingKey = code to SyncCrypto.deriveKey(code, device.id)
        val p = Pairing(code, PairingLink(host, st.port, device.id, device.name, code), now + 10 * 60_000)
        _state.update { it.copy(pairing = p) }
        return p
    }

    fun cancelPairing() {
        pendingKey = null
        _state.update { it.copy(pairing = null) }
    }

    fun unpair(id: String) {
        synchronized(db) {
            db.connection.prepareStatement("DELETE FROM sync_peer WHERE device_id = ?").use { st ->
                st.setString(1, id)
                st.executeUpdate()
            }
        }
        _state.update { it.copy(peers = peers()) }
    }

    private fun keyFor(deviceId: String): ByteArray? {
        synchronized(db) {
            db.connection.prepareStatement("SELECT key FROM sync_peer WHERE device_id = ?").use { st ->
                st.setString(1, deviceId)
                st.executeQuery().use { if (it.next()) return it.getBytes(1) }
            }
        }
        val pairing = _state.value.pairing
        if (pairing == null || System.currentTimeMillis() > pairing.expiresAt) return null
        return pendingKey?.second
    }

    private fun handle(ex: HttpExchange, path: String) {
        try {
            if (ex.requestMethod != "POST") return reply(ex, 405, "")
            val body = ex.requestBody.use { String(it.readNBytes(64 * 1024 * 1024)) }
            when (val c = gate.check(path, body)) {
                is SyncGate.Check.Denied -> reply(ex, c.status, c.reason)
                is SyncGate.Check.Ok -> {
                    val out =
                        when (path) {
                            SyncProtocol.PATH_HELLO -> {
                                val info = SyncProtocol.json.decodeFromString(DeviceInfo.serializer(), String(c.plain))
                                if (info.id != c.device) return reply(ex, 400, "device mismatch")
                                remember(info, c.key)
                                SyncWire.seal(c.key, device.id, path, device)
                            }
                            else -> {
                                val req = SyncProtocol.json.decodeFromString(SyncRequest.serializer(), String(c.plain))
                                if (req.device.id != c.device || !isPaired(c.device)) return reply(ex, 401, "not paired")
                                val res = SyncEngine.handle(store, req)
                                markSynced(req.device)
                                _state.update {
                                    it.copy(peers = peers(), lastEvent = "${req.device.name}: +${res.applied.events} / −${res.bundle.events.size}")
                                }
                                onSynced()
                                SyncWire.seal(c.key, device.id, path, res)
                            }
                        }
                    reply(ex, 200, out)
                }
            }
        } catch (t: Throwable) {
            runCatching { reply(ex, 500, "error") }
        }
    }

    private fun isPaired(id: String): Boolean =
        synchronized(db) {
            db.connection.prepareStatement("SELECT 1 FROM sync_peer WHERE device_id = ?").use { st ->
                st.setString(1, id)
                st.executeQuery().use { it.next() }
            }
        }

    private fun remember(info: DeviceInfo, key: ByteArray) {
        synchronized(db) {
            db.connection.prepareStatement(
                """INSERT INTO sync_peer(device_id, name, platform, key, paired_at) VALUES(?,?,?,?,?)
                   ON CONFLICT(device_id) DO UPDATE SET name = excluded.name, platform = excluded.platform, key = excluded.key""",
            ).use { st ->
                st.setString(1, info.id)
                st.setString(2, info.name)
                st.setString(3, info.platform)
                st.setBytes(4, key)
                st.setLong(5, System.currentTimeMillis())
                st.executeUpdate()
            }
        }
        // A used code is gone: the next device needs a new one.
        if (pendingKey?.second?.contentEquals(key) == true) {
            pendingKey = null
            _state.update { it.copy(pairing = null) }
        }
        _state.update { it.copy(peers = peers(), lastEvent = info.name) }
    }

    private fun markSynced(info: DeviceInfo) {
        synchronized(db) {
            db.connection.prepareStatement("UPDATE sync_peer SET last_sync = ?, name = ? WHERE device_id = ?").use { st ->
                st.setLong(1, System.currentTimeMillis())
                st.setString(2, info.name)
                st.setString(3, info.id)
                st.executeUpdate()
            }
        }
    }

    fun peers(): List<Peer> =
        synchronized(db) {
            db.connection.createStatement().use { st ->
                st.executeQuery("SELECT device_id, name, platform, paired_at, last_sync FROM sync_peer ORDER BY paired_at").use { rs ->
                    buildList {
                        while (rs.next()) add(Peer(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getLong(5).takeIf { !rs.wasNull() }))
                    }
                }
            }
        }

    private fun reply(ex: HttpExchange, status: Int, body: String) {
        val bytes = body.toByteArray()
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) ex.responseBody.use { it.write(bytes) }
        ex.close()
    }

    override fun close() {
        runCatching { mdns?.unregisterAllServices() }
        runCatching { mdns?.close() }
        server?.stop(0)
        server = null
        _state.update { it.copy(running = false) }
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
    }
}
