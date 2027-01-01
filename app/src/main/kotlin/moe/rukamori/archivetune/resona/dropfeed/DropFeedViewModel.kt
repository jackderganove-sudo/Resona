/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.dropfeed

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Timeline
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.needsRemoteFetch
import moe.rukamori.archivetune.extensions.metadata
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.home.QuickPickSeed
import moe.rukamori.archivetune.home.toQuickPickSeed
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.lyrics.LyricsHelper
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.playback.PlayerConnection
import moe.rukamori.archivetune.playback.PlayerQueueSnapshot
import moe.rukamori.archivetune.playback.queueEntryId
import moe.rukamori.archivetune.resona.MostReplayed
import moe.rukamori.archivetune.resona.livelyrics.ResonaLiveLyrics
import moe.rukamori.archivetune.resona.party.isPartyWish
import moe.rukamori.archivetune.resona.quickpicks.QuickPickDislikeRepository
import moe.rukamori.archivetune.resona.quickpicks.artistKey
import moe.rukamori.archivetune.together.TogetherRole
import moe.rukamori.archivetune.together.TogetherSessionState
import moe.rukamori.archivetune.utils.SyncUtils
import timber.log.Timber
import javax.inject.Inject

/** One card = one song of the play queue. [key] stays the same when the queue changes around it. */
data class DropFeedCard(
    val key: String,
    val song: MediaMetadata,
    val queueIndex: Int,
)

enum class DropFeedStatus { LOADING, READY, EMPTY, FAILED, GUEST }

internal fun PlayerQueueSnapshot.toCards(): List<DropFeedCard> = windows.mapNotNull { it.toCard() }

internal val PlayerQueueSnapshot.currentKey: String?
    get() = windows.getOrNull(currentIndex)?.toCard()?.key

private fun Timeline.Window.toCard(): DropFeedCard? {
    val song = mediaItem.metadata ?: return null
    return DropFeedCard(mediaItem.queueEntryId ?: "uid${uid.hashCode()}", song, firstPeriodIndex)
}

internal fun MediaMetadata.toSongItem() =
    SongItem(
        id = id,
        title = title,
        artists = artists.map { moe.rukamori.archivetune.innertube.models.Artist(name = it.name, id = it.id) },
        album = album?.let { moe.rukamori.archivetune.innertube.models.Album(name = it.title, id = it.id) },
        duration = duration.takeIf { it >= 0 },
        thumbnail = thumbnailUrl.orEmpty(),
        explicit = explicit,
    )

/**
 * The drop feed plays through the normal player: its cards are the play queue, and showing a
 * card seeks to the best part of that song. So lyrics, equalizer, notification and history
 * work as always, and the song just plays on when the page is closed.
 */
@HiltViewModel
class DropFeedViewModel
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val source: DropFeedSource,
        private val database: MusicDatabase,
        private val lyricsHelper: LyricsHelper,
        private val dislikes: QuickPickDislikeRepository,
        private val syncUtils: SyncUtils,
    ) : ViewModel() {
        private val _status = MutableStateFlow(DropFeedStatus.LOADING)
        val status = _status.asStateFlow()

        private val _disliked = MutableStateFlow<Set<String>>(emptySet())
        val disliked = _disliked.asStateFlow()

        private val messageChannel = Channel<Int>(Channel.BUFFERED)
        val messages = messageChannel.receiveAsFlow()

        /** The card whose song plays or is about to. */
        private var activeKey: String? = null
        private val starts = mutableMapOf<String, Deferred<Long>>()
        private val dislikeJobs = mutableMapOf<String, Job>()
        private var startJob: Job? = null
        private var showJob: Job? = null
        private var moreJob: Job? = null

        /** Continues the running feed, or starts a new one. */
        fun open(connection: PlayerConnection) {
            if (startJob != null) return
            viewModelScope.launch {
                connection.queue.collect { queue ->
                    val isFeed = connection.queueSourceRoute.value == DROP_FEED_ROUTE
                    if (isFeed && source.isActive && queue.windows.size - queue.currentIndex <= LOAD_MORE_DISTANCE) loadMore(connection)
                }
            }
            val running = connection.queueSourceRoute.value == DROP_FEED_ROUTE && connection.queue.value.windows.isNotEmpty()
            if (running && source.isActive) {
                startJob = viewModelScope.launch { _status.value = DropFeedStatus.READY }
            } else {
                startNew(connection)
            }
        }

        fun startNew(connection: PlayerConnection) {
            if (startJob?.isActive == true) return
            val joined = connection.service.togetherSessionState.value as? TogetherSessionState.Joined
            if (joined?.role is TogetherRole.Guest) {
                _status.value = DropFeedStatus.GUEST
                return
            }
            _status.value = DropFeedStatus.LOADING
            startJob =
                viewModelScope.launch {
                    val songs =
                        try {
                            withContext(Dispatchers.IO) {
                                source.startOver()
                                source.next()
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Timber.w(e, "Drop feed could not be loaded")
                            _status.value = DropFeedStatus.FAILED
                            return@launch
                        }
                    if (songs.isEmpty()) {
                        _status.value = DropFeedStatus.EMPTY
                        return@launch
                    }
                    val startMs = startOf(songs.first().toMediaMetadata(), FIRST_START_WAIT_MS)
                    val oldFirst = connection.queue.value.windows.firstOrNull()?.uid
                    connection.playQueue(
                        DropFeedQueue(source, context.getString(R.string.resona_drop_feed_title), songs.map(SongItem::toMediaItem), startMs),
                    )
                    val started =
                        withTimeoutOrNull(QUEUE_WAIT_MS) {
                            connection.queue.first { queue ->
                                queue.windows.isNotEmpty() && queue.windows.first().uid != oldFirst &&
                                    connection.queueSourceRoute.value == DROP_FEED_ROUTE
                            }
                        }
                    _status.value = if (started == null) DropFeedStatus.FAILED else DropFeedStatus.READY
                }
        }

        /** The player already plays this card; nothing to seek. */
        fun adopt(connection: PlayerConnection, key: String) {
            activeKey = key
            onActive(connection, key)
        }

        /** The listener swiped to this card. */
        fun show(connection: PlayerConnection, key: String) {
            if (key != activeKey) playAtBestPart(connection, key)
        }

        /** The player went on by itself (song over, headset button). True when it was not a swipe. */
        fun follow(connection: PlayerConnection, key: String): Boolean {
            if (key == activeKey) return false
            playAtBestPart(connection, key)
            return true
        }

        private fun playAtBestPart(connection: PlayerConnection, key: String) {
            val card = connection.card(key) ?: return
            activeKey = key
            showJob?.cancel()
            showJob =
                viewModelScope.launch {
                    val known = starts[card.song.id]?.isCompleted == true
                    // Not the old song under the new card.
                    if (!known && connection.queue.value.currentKey != key) connection.player.pause()
                    val startMs = startOf(card.song, START_WAIT_MS)
                    val current = connection.card(key) ?: return@launch
                    connection.player.seekTo(current.queueIndex, startMs)
                    connection.player.prepare()
                    connection.player.playWhenReady = true
                    onActive(connection, key)
                }
        }

        fun playFromStart(connection: PlayerConnection) {
            connection.player.seekTo(0L)
            connection.player.playWhenReady = true
        }

        private fun onActive(connection: PlayerConnection, key: String) {
            val cards = connection.queue.value.toCards()
            val index = cards.indexOfFirst { it.key == key }
            val card = cards.getOrNull(index) ?: return
            viewModelScope.launch { source.markSeen(card.song.id) }
            viewModelScope.launch(Dispatchers.IO) { ensureLyrics(card.song) }
            cards.drop(index + 1).take(PREPARED_CARDS).forEach { prepareStart(it.song) }
        }

        private fun loadMore(connection: PlayerConnection) {
            if (moreJob?.isActive == true) return
            moreJob =
                viewModelScope.launch {
                    try {
                        val songs = withContext(Dispatchers.IO) { source.next() }
                        // Something else may have been started in the meantime.
                        if (connection.queueSourceRoute.value == DROP_FEED_ROUTE) {
                            connection.addToQueue(songs.map(SongItem::toMediaItem))
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Usually no network; the next card tries again.
                        Timber.w(e, "Drop feed could not load more")
                    }
                }
        }

        fun like(song: MediaMetadata) {
            takeBackDislike(song.id)
            setLiked(song, true)
        }

        fun unlike(song: MediaMetadata) = setLiked(song, false)

        private fun setLiked(
            song: MediaMetadata,
            liked: Boolean,
        ) {
            viewModelScope.launch(Dispatchers.IO) {
                val result =
                    runCatching {
                        val requested =
                            database.withTransaction {
                                val stored =
                                    getSongById(song.id) ?: if (liked) {
                                        insert(song)
                                        getSongById(song.id)
                                    } else {
                                        null
                                    }
                                stored?.song?.takeIf { it.liked != liked }?.toggleLike()
                            } ?: return@launch
                        syncUtils.likeSong(requested).getOrThrow()
                    }
                result.exceptionOrNull()?.let { error ->
                    if (error is CancellationException) throw error
                    Timber.w(error, "Drop feed: like failed")
                    messageChannel.trySend(R.string.error_unknown)
                }
            }
        }

        /** Same as "Weniger davon" on the quick picks, and the feed itself changes at once. */
        fun dislike(connection: PlayerConnection, song: MediaMetadata) {
            if (song.id in _disliked.value) return
            _disliked.update { it + song.id }
            setLiked(song, false)
            val seed = song.toSongItem().toQuickPickSeed()
            removeUpcoming(connection, keep = 0) { it.artistKey == seed.artistKey }
            dislikeJobs[song.id] =
                viewModelScope.launch {
                    withContext(Dispatchers.IO) { dislikes.add(seed) }
                    val rules = withContext(Dispatchers.IO) { dislikes.rules() }
                    // The next card may be on its way in already.
                    removeUpcoming(connection, keep = 1) { rules.isBlocked(it) || rules.isRare(it) }
                }
        }

        fun takeBackDislike(songId: String) {
            if (songId !in _disliked.value) return
            _disliked.update { it - songId }
            viewModelScope.launch {
                dislikeJobs.remove(songId)?.cancelAndJoin()
                dislikes.remove(songId)
            }
        }

        private fun removeUpcoming(
            connection: PlayerConnection,
            keep: Int,
            matches: (QuickPickSeed) -> Boolean,
        ) {
            val queue = connection.queue.value
            if (connection.queueSourceRoute.value != DROP_FEED_ROUTE || queue.currentIndex < 0) return
            val unwanted =
                queue.windows
                    .drop(queue.currentIndex + 1 + keep)
                    .filterNot { it.mediaItem.isPartyWish }
                    .filter { window -> window.mediaItem.metadata?.let { matches(it.toSongItem().toQuickPickSeed()) } == true }
            if (unwanted.isEmpty()) return
            connection.removeQueueItems(unwanted)?.let(connection::discardQueueRemoval)
        }

        private fun prepareStart(song: MediaMetadata): Deferred<Long> =
            starts.getOrPut(song.id) {
                viewModelScope.async(Dispatchers.IO) {
                    val drop = MostReplayed.heatmap(song.id)?.dropTimeSeconds
                    val lyrics =
                        if (drop != null) {
                            emptyList()
                        } else {
                            ensureLyrics(song)
                            ResonaLiveLyrics.parseLines(
                                database
                                    .lyrics(song.id)
                                    .first()
                                    ?.lyrics
                                    .orEmpty(),
                            )
                        }
                    BestPart.startMs(drop, lyrics, song.duration * 1000L)
                }
            }

        private suspend fun startOf(
            song: MediaMetadata,
            waitMs: Long,
        ): Long =
            withTimeoutOrNull(waitMs) { prepareStart(song).await() }
                ?: BestPart.startMs(null, emptyList(), song.duration * 1000L)

        /** The player only fetches lyrics by itself while its lyrics page is switched on. */
        private suspend fun ensureLyrics(song: MediaMetadata) {
            try {
                if (!database.lyrics(song.id).first().needsRemoteFetch()) return
                val fetched = lyricsHelper.getLyrics(song)
                if (!fetched.isConclusive) return
                database.withTransaction {
                    saveFetchedLyrics(
                        id = song.id,
                        lyrics = fetched.lyrics,
                        provider = fetched.providerName,
                        providerUrl = fetched.providerUrl,
                        providerAuthor = fetched.author,
                        providerAuthorUrl = fetched.authorUrl,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Drop feed: no lyrics for %s", song.id)
            }
        }

        private fun PlayerConnection.card(key: String): DropFeedCard? = queue.value.toCards().firstOrNull { it.key == key }

        private companion object {
            const val FIRST_START_WAIT_MS = 2_500L
            const val START_WAIT_MS = 1_200L
            const val QUEUE_WAIT_MS = 8_000L
            const val PREPARED_CARDS = 2

            /** More than the 5 songs at which the player itself loads more. */
            const val LOAD_MORE_DISTANCE = 7
        }
    }
