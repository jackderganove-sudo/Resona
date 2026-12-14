package moe.rukamori.archivetune.resona.sync

import android.content.Context
import android.os.Build
import android.util.Log
import dev.jackderganove.resona.sync.DeviceInfo
import dev.jackderganove.resona.sync.PairingLink
import dev.jackderganove.resona.sync.SyncCounts
import dev.jackderganove.resona.sync.SyncCrypto
import dev.jackderganove.resona.sync.SyncEngine
import dev.jackderganove.resona.sync.SyncException
import dev.jackderganove.resona.sync.SyncHttpClient
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.jackderganove.resona.sync.SyncLike
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.utils.SyncUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.db.MusicDatabase
import java.util.UUID

/**
 * Round 19 point 3: home network sync on Android (client of the desktop hub).
 * Pairing data lives in private SharedPreferences; logs contain counts only, never titles.
 */
object HomeSync {
    private const val TAG = "ResonaSync"
    private const val PREFS = "resona_home_sync"

    enum class Problem { UNREACHABLE, BAD_KEY, REJECTED, PROTOCOL, OTHER }

    data class Hub(
        val id: String,
        val name: String,
        val host: String,
        val port: Int,
    )

    data class State(
        val hub: Hub? = null,
        val busy: Boolean = false,
        val lastSyncAt: Long = 0,
        val lastSent: SyncCounts? = null,
        val lastReceived: SyncCounts? = null,
        val problem: Problem? = null,
    )

    private val mutable = MutableStateFlow(State())
    val state: StateFlow<State> = mutable.asStateFlow()

    /** A pairing link that arrived as a deep link (camera scan of the desktop QR code). */
    val pendingLink = MutableStateFlow<String?>(null)

    private val lock = Mutex()
    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(context)
        val hub =
            p.getString("hub_id", null)?.let {
                Hub(it, p.getString("hub_name", "").orEmpty(), p.getString("host", "").orEmpty(), p.getInt("port", 0))
            }
        mutable.value = State(hub = hub, lastSyncAt = p.getLong("last_sync", 0))
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun deviceInfo(context: Context): DeviceInfo {
        val p = prefs(context)
        val id =
            p.getString("device_id", null) ?: ("android-" + UUID.randomUUID().toString().take(13)).also {
                p.edit().putString("device_id", it).apply()
            }
        val name = listOf(Build.MANUFACTURER, Build.MODEL).filter { !it.isNullOrBlank() }.distinct().joinToString(" ").ifBlank { "Android" }
        return DeviceInfo(id = id, name = name, platform = "android")
    }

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
        val host = text.substringBeforeLast(':').trim().removePrefix("[").removeSuffix("]")
        val port = text.substringAfterLast(':', "").toIntOrNull() ?: dev.jackderganove.resona.sync.SyncProtocol.DEFAULT_PORT
        val normalized = code?.let(SyncCrypto::normalizeCode) ?: return null
        if (host.isBlank()) return null
        // hub id is unknown without the link: pair() asks the hub (/v1/info)
        return PairingLink(host, port, "", "", normalized)
    }

    /** Pairs with the hub and runs a first sync. Returns the problem or null on success. */
    suspend fun pair(
        context: Context,
        database: MusicDatabase,
        link: PairingLink,
    ): Problem? =
        withContext(Dispatchers.IO) {
            lock.withLock {
                mutable.value = mutable.value.copy(busy = true, problem = null)
                val me = deviceInfo(context)
                val result =
                    runCatching {
                        val hubId = link.hubId.ifBlank { SyncHttpClient.info(link.host, link.port).id }
                        val key = SyncCrypto.deriveKey(link.code, hubId)
                        val hub = SyncHttpClient(link.host, link.port, key, me.id).hello(me)
                        val p = prefs(context)
                        p
                            .edit()
                            .putString("hub_id", hub.id)
                            .putString("hub_name", hub.name)
                            .putString("host", link.host)
                            .putInt("port", link.port)
                            .putString("key", key.joinToString("") { "%02x".format(it) })
                            .putLong("hub_cursor", 0)
                            .putLong("local_cursor", 0)
                            .apply()
                        Hub(hub.id, hub.name, link.host, link.port)
                    }
                result.fold(
                    onSuccess = { hub ->
                        Log.i(TAG, "paired")
                        mutable.value = mutable.value.copy(hub = hub)
                        syncLocked(context, database)
                    },
                    onFailure = { e ->
                        Log.w(TAG, "pairing failed: ${problemOf(e)}")
                        mutable.value = mutable.value.copy(busy = false, problem = problemOf(e))
                        problemOf(e)
                    },
                )
            }
        }

    suspend fun syncNow(
        context: Context,
        database: MusicDatabase,
    ): Problem? =
        withContext(Dispatchers.IO) {
            lock.withLock { syncLocked(context, database) }
        }

    private fun syncLocked(
        context: Context,
        database: MusicDatabase,
    ): Problem? {
        val p = prefs(context)
        val hub = mutable.value.hub ?: return Problem.OTHER
        val keyHex = p.getString("key", null) ?: return Problem.BAD_KEY
        val key = ByteArray(keyHex.length / 2) { keyHex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        mutable.value = mutable.value.copy(busy = true, problem = null)
        val me = deviceInfo(context)
        val store = AndroidSyncStore(database, me)
        return runCatching {
            val client = SyncHttpClient(hub.host, hub.port, key, me.id)
            SyncEngine.syncWith(store, p.getLong("hub_cursor", 0), p.getLong("local_cursor", 0)) { client.sync(it) }
        }.fold(
            onSuccess = { r ->
                forwardLikes(context, store.appliedLikes.toList())
                val now = System.currentTimeMillis()
                p
                    .edit()
                    .putLong("hub_cursor", r.hubCursor)
                    .putLong("local_cursor", r.localCursor)
                    .putLong("last_sync", now)
                    .putString("hub_name", r.hub.name)
                    .apply()
                Log.i(TAG, "synced: sent ${r.sent.events}/${r.sent.skips}, received ${r.received.events}/${r.received.skips}")
                mutable.value =
                    mutable.value.copy(
                        hub = hub.copy(name = r.hub.name),
                        busy = false,
                        lastSyncAt = now,
                        lastSent = r.sent,
                        lastReceived = r.received,
                    )
                null
            },
            onFailure = { e ->
                Log.w(TAG, "sync failed: ${problemOf(e)}")
                mutable.value = mutable.value.copy(busy = false, problem = problemOf(e))
                problemOf(e)
            },
        )
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun syncUtils(): SyncUtils
    }

    /** Likes from other devices also go to YouTube (when signed in), see SyncUtils.pushLikeFromHomeSync. */
    private fun forwardLikes(
        context: Context,
        likes: List<SyncLike>,
    ) {
        if (likes.isEmpty()) return
        val utils = runCatching { EntryPointAccessors.fromApplication(context.applicationContext, Deps::class.java).syncUtils() }.getOrNull() ?: return
        forwardScope.launch { likes.forEach { utils.pushLikeFromHomeSync(it.songId, it.liked) } }
    }

    private val forwardScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun unpair(context: Context) {
        prefs(context)
            .edit()
            .remove("hub_id")
            .remove("hub_name")
            .remove("host")
            .remove("port")
            .remove("key")
            .remove("hub_cursor")
            .remove("local_cursor")
            .remove("last_sync")
            .apply()
        mutable.value = State()
    }
}
