package moe.rukamori.archivetune.resona.sync

import android.content.Context
import android.os.Build
import android.util.Log
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.jackderganove.resona.sync.DeviceInfo
import dev.jackderganove.resona.sync.MemoryPeerStore
import dev.jackderganove.resona.sync.PairingLink
import dev.jackderganove.resona.sync.SyncCounts
import dev.jackderganove.resona.sync.SyncCrypto
import dev.jackderganove.resona.sync.SyncException
import dev.jackderganove.resona.sync.SyncLike
import dev.jackderganove.resona.sync.SyncNode
import dev.jackderganove.resona.sync.SyncPeer
import dev.jackderganove.resona.sync.SyncProtocol
import dev.jackderganove.resona.sync.SyncSocketServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.utils.SyncUtils
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.UUID

/**
 * Round 19: home network sync on Android, every device with every other (Emil's choice).
 * While the app is in the foreground the phone answers syncs on port 47321 (SyncSocketServer);
 * it pairs either by showing a code/QR ("Pair this device") or by entering one shown elsewhere.
 * Paired devices live in private SharedPreferences. Logs contain counts only, never titles.
 */
object HomeSync {
    private const val TAG = "ResonaSync"
    private const val PREFS = "resona_home_sync"

    /** [UNPAIRED]: a paired device no longer accepts us (it removed this device). */
    enum class Problem { UNREACHABLE, BAD_KEY, REJECTED, PROTOCOL, INPUT, OTHER, UNPAIRED }

    data class Pairing(val code: String, val link: PairingLink, val expiresAt: Long)

    data class State(
        val peers: List<SyncPeer> = emptyList(),
        val busy: Boolean = false,
        val listening: Boolean = false,
        val host: String? = null,
        val port: Int = 0,
        val pairing: Pairing? = null,
        val lastSyncAt: Long = 0,
        val lastSent: SyncCounts? = null,
        val lastReceived: SyncCounts? = null,
        val problem: Problem? = null,
        val unreachable: Set<String> = emptySet(),
        /** Switch: off = no server/port even in the foreground. */
        val enabled: Boolean = false,
        val log: List<AndroidSyncStore.LogRow> = emptyList(),
    ) {
        /** Newest successful round in either direction. */
        val lastSyncAny: Long? get() = (peers.mapNotNull { it.lastSync } + lastSyncAt).filter { it > 0 }.maxOrNull()
    }

    private val mutable = MutableStateFlow(State())
    val state: StateFlow<State> = mutable.asStateFlow()

    /** A pairing link that arrived as a deep link (camera scan of a QR code). */
    val pendingLink = MutableStateFlow<String?>(null)

    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var node: SyncNode? = null
    private var store: AndroidSyncStore? = null
    @Volatile private var server: SyncSocketServer? = null
    private lateinit var appContext: Context

    private class PrefsPeerStore(private val context: Context) : MemoryPeerStore(load(context)) {
        override fun changed() {
            prefs(context).edit().putString("peers", Json.encodeToString(ListSerializer(SyncPeer.serializer()), map.values.toList())).apply()
        }

        companion object {
            fun load(context: Context): List<SyncPeer> =
                prefs(context).getString("peers", null)?.let {
                    runCatching { Json.decodeFromString(ListSerializer(SyncPeer.serializer()), it) }.getOrNull()
                }.orEmpty()
        }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun load(
        context: Context,
        database: MusicDatabase,
    ): SyncNode {
        node?.let { return it }
        appContext = context.applicationContext
        val peers = PrefsPeerStore(appContext)
        val s = AndroidSyncStore(database, deviceInfo(appContext))
        store = s
        val n = SyncNode({ deviceInfo(appContext).copy(port = server?.port?.takeIf { it > 0 }) }, s, peers)
        // Rounds another device started are logged too (only what arrived here is known).
        n.onServed = { peer, _, r -> s.addLog(peer.name, "served", "${r.events + r.skips}|${r.likes}|${r.playlists}") }
        n.onChange = { what ->
            mutable.update { st -> st.copy(peers = peers.peers(), pairing = st.pairing?.takeIf { n.pairing != null }, log = s.log()) }
            if (what == "synced") forwardLikes()
        }
        node = n
        mutable.update {
            it.copy(
                peers = peers.peers(),
                lastSyncAt = prefs(appContext).getLong("last_sync", 0),
                enabled = enabledPref(peers.peers().isNotEmpty()),
                log = runCatching { s.log() }.getOrDefault(emptyList()),
            )
        }
        return n
    }

    fun deviceInfo(context: Context): DeviceInfo {
        val p = prefs(context)
        val id =
            p.getString("device_id", null) ?: ("android-" + UUID.randomUUID().toString().take(13)).also {
                p.edit().putString("device_id", it).apply()
            }
        val name = listOf(Build.MANUFACTURER, Build.MODEL).filter { !it.isNullOrBlank() }.distinct().joinToString(" ").ifBlank { "Android" }
        return DeviceInfo(id = id, name = name, platform = "android")
    }

    @Volatile private var foreground = false

    /** New installs start with sync off; installs that already have paired devices keep it on. */
    private fun enabledPref(hasPeers: Boolean): Boolean =
        prefs(appContext).let { if (it.contains("enabled")) it.getBoolean("enabled", false) else hasPeers }

    /** Settings switch. Off closes the port right away (also while the app is open). */
    fun setEnabled(
        context: Context,
        database: MusicDatabase,
        on: Boolean,
    ) {
        load(context, database)
        prefs(appContext).edit().putBoolean("enabled", on).apply()
        mutable.update { it.copy(enabled = on) }
        if (on && foreground) onForeground(context, database) else if (!on) stopServer()
    }

    fun clearLog() {
        val s = store ?: return
        scope.launch {
            s.clearLog()
            mutable.update { it.copy(log = emptyList()) }
        }
    }

    fun songTitle(id: String): String = store?.let { runCatching { it.songTitle(id) }.getOrNull() } ?: id

    /** Answer syncs while the app is visible (MainActivity onStart/onStop) and the switch is on; then sync if due. */
    fun onForeground(
        context: Context,
        database: MusicDatabase,
    ) {
        foreground = true
        val n = load(context, database)
        if (!mutable.value.enabled) return
        scope.launch {
            val srv = server ?: SyncSocketServer({ path, body, host -> n.serve(path, body, host) }).also { server = it }
            val port = runCatching { srv.start(SyncProtocol.DEFAULT_PORT) }.getOrDefault(0)
            mutable.update { it.copy(listening = port > 0, port = port, host = lanAddress()) }
            val st = mutable.value
            if (st.peers.isNotEmpty() && !st.busy && System.currentTimeMillis() - st.lastSyncAt > 15 * 60_000L) {
                lock.withLock { syncAllLocked() }
            }
        }
    }

    fun onBackground() {
        foreground = false
        stopServer()
    }

    private fun stopServer() {
        server?.close()
        server = null
        node?.cancelPairing()
        mutable.update { it.copy(listening = false, pairing = null) }
    }

    /** Mobile data interfaces (carriers often use 10.x addresses there, which look private). */
    private val cellularPrefixes = listOf("rmnet", "wwan", "ccmni", "pdp", "seth", "clat", "v4-", "tun", "ppp", "ipsec", "dummy")

    /** Wi-Fi/Ethernet address for QR code and display; never the mobile data address. */
    fun lanAddress(): String? =
        runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { nif -> nif.isUp && !nif.isLoopback && !nif.isVirtual && cellularPrefixes.none { nif.name.startsWith(it) } }
                .sortedBy { nif -> if (nif.name.startsWith("wlan") || nif.name.startsWith("eth") || nif.name.startsWith("swlan")) 0 else 1 }
                .flatMap { nif -> nif.inetAddresses.toList().filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress } }
                .firstOrNull()?.hostAddress
        }.getOrNull()

    private fun problemOf(e: Throwable): Problem =
        when ((e as? SyncException)?.kind) {
            SyncException.Kind.UNREACHABLE -> Problem.UNREACHABLE
            SyncException.Kind.BAD_KEY -> Problem.BAD_KEY
            SyncException.Kind.REJECTED -> Problem.REJECTED
            SyncException.Kind.PROTOCOL -> Problem.PROTOCOL
            null -> Problem.OTHER
        }

    /** Accepts a full resona-sync:// link, or host:port plus code typed by hand. */
    fun parseInput(
        linkOrHost: String,
        code: String?,
    ): PairingLink? {
        PairingLink.parse(linkOrHost)?.let { return it }
        val text = linkOrHost.trim()
        val normalized = code?.let(SyncCrypto::normalizeCode) ?: return null
        val port = text.substringAfterLast(':', "").toIntOrNull()
        val host = (if (port != null) text.substringBeforeLast(':') else text).trim().removePrefix("[").removeSuffix("]")
        if (host.isBlank()) return null
        // the device id is unknown without the link: SyncNode.pair asks the device (/v1/info)
        return PairingLink(host, port ?: SyncProtocol.DEFAULT_PORT, "", "", normalized)
    }

    /** Shows a code (valid 10 minutes) that another device enters or scans. Null when not listening. */
    fun startPairing(
        context: Context,
        database: MusicDatabase,
    ): Pairing? {
        val n = load(context, database)
        val st = mutable.value
        if (!st.listening) return null
        val host = lanAddress() ?: st.host ?: return null
        val p = n.startPairing()
        val pairing = Pairing(p.code, PairingLink(host, st.port, n.device.id, n.device.name, p.code), p.expiresAt)
        mutable.update { it.copy(pairing = pairing, host = host) }
        return pairing
    }

    fun cancelPairing() {
        node?.cancelPairing()
        mutable.update { it.copy(pairing = null) }
    }

    /** Pairs with a code shown on another device and runs a first sync. */
    suspend fun pair(
        context: Context,
        database: MusicDatabase,
        link: PairingLink,
    ): Problem? =
        withContext(Dispatchers.IO) {
            val n = load(context, database)
            lock.withLock {
                mutable.update { it.copy(busy = true, problem = null) }
                val result = runCatching { n.pair(link) }
                val error = result.exceptionOrNull()
                if (error != null) {
                    Log.w(TAG, "pairing failed: ${problemOf(error)}")
                    mutable.update { it.copy(busy = false, problem = problemOf(error)) }
                    problemOf(error)
                } else {
                    Log.i(TAG, "paired")
                    syncAllLocked()
                }
            }
        }

    suspend fun syncNow(
        context: Context,
        database: MusicDatabase,
    ): Problem? =
        withContext(Dispatchers.IO) {
            load(context, database)
            lock.withLock { syncAllLocked() }
        }

    private fun syncAllLocked(): Problem? {
        val n = node ?: return Problem.OTHER
        val targets = n.peers().filter { it.host != null }
        if (targets.isEmpty()) {
            mutable.update { it.copy(busy = false) }
            return null
        }
        mutable.update { it.copy(busy = true, problem = null) }
        var sent = SyncCounts()
        var received = SyncCounts()
        val failed = HashSet<String>()
        val unreachable = HashSet<String>()
        var problem: Problem? = null
        for (peer in targets) {
            runCatching { n.syncWith(peer) }
                .onSuccess { o ->
                    sent = sent + o.sent
                    received = received + o.received
                    store?.addLog(
                        o.peer.name,
                        "sync",
                        "${o.sent.events + o.sent.skips}|${o.sent.likes}|${o.sent.playlists}|${o.received.events + o.received.skips}|${o.received.likes}|${o.received.playlists}",
                    )
                }.onFailure { e ->
                    failed += peer.id
                    // During a sync a wrong key means "removed on the other device", not a wrong code.
                    val p = problemOf(e).let { if (it == Problem.BAD_KEY || it == Problem.REJECTED) Problem.UNPAIRED else it }
                    if (p == Problem.UNREACHABLE) unreachable += peer.id
                    if (problem == null) problem = p
                    store?.addLog(peer.name, "error", (e as? dev.jackderganove.resona.sync.SyncException)?.kind?.name ?: "OTHER")
                }
        }
        val ok = failed.size < targets.size
        val now = System.currentTimeMillis()
        if (ok) prefs(appContext).edit().putLong("last_sync", now).apply()
        Log.i(TAG, "synced with ${targets.size - failed.size}/${targets.size}: sent ${sent.events}/${sent.skips}, received ${received.events}/${received.skips}")
        mutable.update {
            it.copy(
                busy = false,
                peers = n.peers(),
                lastSyncAt = if (ok) now else it.lastSyncAt,
                lastSent = sent,
                lastReceived = received,
                unreachable = unreachable,
                problem = if (ok) null else problem,
                log = store?.let { s -> runCatching { s.log() }.getOrNull() } ?: it.log,
            )
        }
        return if (ok) null else problem
    }

    private operator fun SyncCounts.plus(o: SyncCounts) = SyncCounts(events + o.events, skips + o.skips, likes + o.likes, playlists + o.playlists, conflicts + o.conflicts)

    fun unpair(id: String) {
        node?.unpair(id)
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun syncUtils(): SyncUtils
    }

    /** Likes from other devices also go to YouTube (when signed in), see SyncUtils.pushLikeFromHomeSync. */
    private fun forwardLikes() {
        val s = store ?: return
        val likes: List<SyncLike> =
            synchronized(s.appliedLikes) {
                s.appliedLikes.toList().also { s.appliedLikes.clear() }
            }
        if (likes.isEmpty()) return
        val utils = runCatching { EntryPointAccessors.fromApplication(appContext, Deps::class.java).syncUtils() }.getOrNull() ?: return
        scope.launch { likes.forEach { utils.pushLikeFromHomeSync(it.songId, it.liked) } }
    }
}
