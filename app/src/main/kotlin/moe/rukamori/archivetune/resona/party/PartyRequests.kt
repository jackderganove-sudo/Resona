/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.party

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.MainActivity
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.HideExplicitKey
import moe.rukamori.archivetune.extensions.currentMetadata
import moe.rukamori.archivetune.extensions.filterBlockedArtists
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.playback.MusicService
import moe.rukamori.archivetune.playback.queueEntryId
import moe.rukamori.archivetune.ui.utils.resize
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.getAsync
import timber.log.Timber
import kotlin.time.Duration.Companion.hours

/** The host says yes or no to every wish. */
val PartyAskFirstKey = booleanPreferencesKey("resona_party_ask_first")

/** Open wishes per guest, 0 = any number. */
val PartyWishLimitKey = intPreferencesKey("resona_party_wish_limit")

/**
 * The running party: page for the guests, their wishes and the play queue. One at a time, belongs to
 * the [MusicService] it was started with. Everything that changes wishes runs on the main thread.
 */
object PartyRequests {
    data class State(
        /** Port and secret part of the address while a party is on. */
        val port: Int = 0,
        val token: String? = null,
        val starting: Boolean = false,
        val failed: Boolean = false,
        val wishes: List<PartyWish> = emptyList(),
    ) {
        val running get() = token != null
    }

    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()

    private var party: Party? = null

    fun start(service: MusicService) {
        if (party != null) return
        val new = Party(service)
        party = new
        mutable.value = State(starting = true)
        new.open()
    }

    fun stop() {
        party?.close()
        party = null
        mutable.value = State()
    }

    /**
     * Queue entries of the wishes that are still to come, in playing order. Known from before the queue
     * was mixed, so that mixing it can leave them where they belong.
     */
    fun upcomingEntryIds(): List<String> = PartyRoom.upcomingEntryIds(mutable.value.wishes)

    /** False when the song cannot be played here. */
    fun accept(id: Long): Boolean = party?.accept(id) ?: false

    fun decline(id: Long) {
        party?.decline(id)
    }

    fun remove(id: Long) {
        party?.takeBack(id, null)
    }

    private class Party(
        private val service: MusicService,
    ) : PartyBackend,
        Player.Listener {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val room = PartyRoom()
        private var server: PartyServer? = null
        private var wifiLock: WifiManager.WifiLock? = null

        @Volatile private var ask = false

        @Volatile private var now: PageSong? = null

        @Volatile private var playing = false

        private val searching = Semaphore(3)
        private val searches = lru<String, List<SongItem>>(100)
        private val songs = lru<String, SongItem>(2_000)

        fun open() {
            scope.launch {
                try {
                    readSettings(service.dataStore.data.first())
                    val page = withContext(Dispatchers.IO) { service.assets.open("party/index.html").use { it.readBytes() } }
                    val new = PartyServer(page, this@Party)
                    server = new
                    val port = withContext(Dispatchers.IO) { new.start() }
                    service.player.addListener(this@Party)
                    holdWifi()
                    mutable.value = State(port = port, token = new.token)
                    refresh()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "Party page did not start")
                    stop()
                    mutable.value = State(failed = true)
                    return@launch
                }
                launch { service.dataStore.data.collect(::readSettings) }
                delay(LONGEST_PARTY)
                stop()
            }
        }

        private fun readSettings(preferences: androidx.datastore.preferences.core.Preferences) {
            ask = preferences[PartyAskFirstKey] ?: false
            room.limit = preferences[PartyWishLimitKey] ?: PartyRoom.DEFAULT_LIMIT
        }

        fun close() {
            scope.cancel()
            service.player.removeListener(this)
            runCatching { wifiLock?.release() }
            wifiLock = null
            PartyNotification.cancel(service)
            val old = server ?: return
            server = null
            // Waits for open requests, so not on the main thread.
            cleanup.launch { runCatching { old.stop() } }
        }

        /** Otherwise the Wi-Fi sleeps with the screen and the page answers slowly. */
        @Suppress("DEPRECATION")
        private fun holdWifi() {
            runCatching {
                wifiLock =
                    service.applicationContext
                        .getSystemService(WifiManager::class.java)
                        .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Resona:Party")
                        .apply {
                            setReferenceCounted(false)
                            acquire()
                        }
            }.onFailure { Timber.w(it, "No Wi-Fi lock for the party") }
        }

        override fun onEvents(
            player: Player,
            events: Player.Events,
        ) {
            if (events.containsAny(
                    Player.EVENT_TIMELINE_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                    Player.EVENT_DEVICE_INFO_CHANGED,
                )
            ) {
                refresh()
            }
        }

        private fun refresh() {
            val (before, current, upcoming) = service.partyQueue()
            room.onQueue(before.map { it.spot() }, current?.spot(), upcoming.map { it.spot() })
            playing = service.player.isPlaying
            now =
                service.player.currentMetadata?.let {
                    PageSong(it.id, it.title, it.artists.joinToString { a -> a.name }, it.thumbnailUrl?.cover(), it.duration.takeIf { s -> s > 0 })
                }
            publish()
        }

        private fun publish() {
            val wishes = PartyRoom.sorted(room.all())
            mutable.value = mutable.value.copy(wishes = wishes)
            PartyNotification.update(service, wishes.filter { it.state == WishState.WAITING })
        }

        private fun MediaItem.spot() = QueueSpot(queueEntryId, mediaId)

        override fun state(guest: String): PageState {
            val all = mutable.value.wishes
            val own = all.filter { !it.state.isOpen && it.guestId == guest }.take(OWN_FINISHED)
            return PageState(
                now = now,
                playing = playing,
                ask = ask,
                limit = room.limit,
                wishes =
                    (all.filter { it.state.isOpen } + own).map {
                        PageWish(it.id, it.song.page(), it.guestName, it.state.name, it.songsBefore, it.guestId == guest)
                    },
            )
        }

        override suspend fun search(query: String): List<PageSong>? {
            val key = query.lowercase()
            val found =
                synchronized(searches) { searches[key] } ?: try {
                    val result =
                        searching.withPermit {
                            withContext(Dispatchers.IO) {
                                YouTube.search(query, YouTube.SearchFilter.FILTER_SONG, useAccountContext = false).getOrThrow()
                            }
                        }
                    val hideExplicit = service.dataStore.getAsync(HideExplicitKey, false)
                    val blocked = withContext(Dispatchers.IO) { service.database.blockedArtistIds().first().toSet() }
                    result.items
                        .filterIsInstance<SongItem>()
                        .filterNot { it.isPodcast || (hideExplicit && it.explicit) }
                        .filterBlockedArtists(blocked)
                        .distinctBy { it.id }
                        .also { list -> synchronized(searches) { searches[key] = list } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w("Party search failed: %s", e.javaClass.simpleName)
                    return null
                }
            // Only songs the phone found itself can be wished, a page cannot make up its own.
            synchronized(songs) { found.forEach { songs[it.id] = it } }
            return found.map { it.party().page() }
        }

        override suspend fun wish(
            guest: String,
            name: String,
            songId: String,
        ): WishAnswer {
            val song = synchronized(songs) { songs[songId] } ?: return WishAnswer.NOT_POSSIBLE
            return onMain {
                val partySong = song.party()
                room.refuses(guest, partySong)?.let { return@onMain it }
                val wish = room.add(guest, name, partySong) ?: return@onMain WishAnswer.NOT_POSSIBLE
                when {
                    ask -> {
                        publish()
                        WishAnswer.ASKED
                    }
                    enqueue(wish) -> WishAnswer.ADDED
                    else -> {
                        room.drop(wish.id)
                        WishAnswer.NOT_POSSIBLE
                    }
                }
            } ?: WishAnswer.NOT_POSSIBLE
        }

        override suspend fun takeBack(
            guest: String,
            wish: Long,
        ): Boolean = onMain { takeBack(wish, guest as String?) } ?: false

        /** Null when the party is over. Not cut off half way when the guest closes the page. */
        private suspend fun <T> onMain(block: () -> T): T? =
            withContext(NonCancellable + Dispatchers.Main.immediate) { if (party === this@Party) block() else null }

        fun accept(id: Long): Boolean = room.find(id)?.takeIf { it.state == WishState.WAITING }?.let(::enqueue) ?: false

        private fun enqueue(wish: PartyWish): Boolean {
            val song = synchronized(songs) { songs[wish.song.id] } ?: return false
            val entryId = service.addPartyWish(song.toMediaItem(), room.queuedEntryIds()) ?: return false
            room.queued(wish.id, entryId)
            refresh()
            return true
        }

        fun decline(id: Long) {
            room.decline(id)
            publish()
        }

        fun takeBack(
            id: Long,
            guest: String?,
        ): Boolean {
            val wish = room.takeBack(id, guest) ?: return false
            wish.entryId?.let(service::removePartyWish)
            refresh()
            return true
        }
    }

    private const val OWN_FINISHED = 5
    private val LONGEST_PARTY = 12.hours
    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun String.cover() = resize(160, 160)

    private fun SongItem.party() = PartySong(id, title, artists.joinToString { it.name }, thumbnail.cover(), duration)

    private fun PartySong.page() = PageSong(id, title, artist, cover, durationSec)

    private fun <K, V> lru(size: Int) =
        object : LinkedHashMap<K, V>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = this.size > size
        }
}

/** Tells the host that wishes wait for a yes. One notification, it only makes a sound when it is new. */
private object PartyNotification {
    private const val CHANNEL_ID = "resona_party"
    private const val NOTIFICATION_ID = 9_872
    private const val MAX_LINES = 6
    private var shown: List<Long> = emptyList()

    fun update(
        context: Context,
        waiting: List<PartyWish>,
    ) {
        val ids = waiting.map { it.id }
        if (ids == shown) return
        if (ids.isEmpty()) return cancel(context)
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        shown = ids
        context
            .getSystemService(NotificationManager::class.java)
            .createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.resona_party_title), NotificationManager.IMPORTANCE_DEFAULT),
            )
        val open =
            PendingIntent.getActivity(
                context,
                NOTIFICATION_ID,
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("navigate_to", PARTY_ROUTE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val lines = waiting.map { "${it.song.title} – ${it.song.artist}" }
        val style = NotificationCompat.InboxStyle()
        lines.take(MAX_LINES).forEach(style::addLine)
        if (lines.size > MAX_LINES) style.setSummaryText("+${lines.size - MAX_LINES}")
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.small_icon)
                .setContentTitle(context.resources.getQuantityString(R.plurals.resona_party_notification, ids.size, ids.size))
                .setContentText(lines.first())
                .setStyle(style)
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .build()
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Not allowed, the party page still shows the wishes.
        }
    }

    fun cancel(context: Context) {
        shown = emptyList()
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }
}
