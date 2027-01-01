/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.livelyrics

import android.util.Log
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.db.entities.LyricsEntity
import moe.rukamori.archivetune.lyrics.LyricsUtils
import moe.rukamori.archivetune.resona.devices.DeviceProfiles
import moe.rukamori.archivetune.resona.sources.MixcloudPlayback
import moe.rukamori.archivetune.resona.sources.isMixcloudMediaId

/**
 * Round 16: the current lyric line for views outside the app (lock screen, floating
 * lyrics). Owned by MusicService; runs only while a view holds a lease ([acquire]).
 * No frame loop: it reads the position, publishes the line/word and sleeps until the
 * next line or word starts (or a player event wakes it: seek, play/pause, speed).
 */
object ResonaLiveLyrics {
    private const val TAG = "ResonaLiveLyrics"

    private val _state = MutableStateFlow<LiveLyricsState?>(null)

    /** Null = nothing to show (no synced lyrics, nothing playing, nobody watching). */
    val state: StateFlow<LiveLyricsState?> = _state.asStateFlow()

    /** Synced lines of the current song (empty = none); for the "is there anything" checks. */
    private val _lines = MutableStateFlow<List<LiveLine>>(emptyList())
    val lines: StateFlow<List<LiveLine>> = _lines.asStateFlow()

    private val users = MutableStateFlow(0)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null

    /** Play/pause, previous, next from the lock-screen view (set by MusicService). */
    @Volatile
    var controls: ((Control) -> Unit)? = null

    enum class Control { PLAY_PAUSE, PREVIOUS, NEXT }

    fun acquire() {
        users.value += 1
    }

    fun release() {
        users.value = (users.value - 1).coerceAtLeast(0)
    }

    /** Player events that move the position or change the rate. */
    fun wakeUp() {
        wake.trySend(Unit)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun attach(
        scope: CoroutineScope,
        player: Player,
        songId: Flow<String?>,
        lyrics: (String?) -> Flow<LyricsEntity?>,
    ) {
        job?.cancel()
        job =
            scope.launch {
                val songLines =
                    songId.distinctUntilChanged().flatMapLatest { id ->
                        if (id == null) {
                            flowOf(null to emptyList())
                        } else if (id.isMixcloudMediaId()) {
                            // Round 17: mixes show the current track of the tracklist instead of lyrics.
                            MixcloudPlayback.sections.map { all ->
                                id to all[id].orEmpty().map { LiveLine(it.startSeconds * 1000L, it.label, emptyList()) }
                            }
                        } else {
                            // Parsing is off the main thread; it runs once per song/lyrics change.
                            lyrics(id).map { entity -> id to linesOf(entity) }.flowOn(Dispatchers.Default)
                        }
                    }
                combine(songLines, users) { pair, count -> Triple(pair.first, pair.second, count > 0) }
                    .collectLatest { (id, lines, watched) ->
                        if (lines != _lines.value) {
                            // Counts only, never lyric text.
                            Log.i(TAG, "lines=${lines.size} words=${lines.sumOf { it.words.size }} watched=$watched")
                        }
                        _lines.value = lines
                        if (id == null || lines.isEmpty() || !watched) {
                            _state.value = null
                            return@collectLatest
                        }
                        while (true) {
                            val position = player.currentPosition - DeviceProfiles.lyricsDelayMs.value
                            val playing = player.isPlaying
                            val next = LiveLyricsTimeline.state(id, lines, position, playing)
                            if (next != _state.value) _state.value = next
                            val sleep =
                                if (playing) {
                                    LiveLyricsTimeline.sleepMs(
                                        position,
                                        LiveLyricsTimeline.nextChangeMs(lines, position),
                                        player.playbackParameters.speed,
                                    )
                                } else {
                                    Long.MAX_VALUE
                                }
                            withTimeoutOrNull(sleep) { wake.receive() }
                        }
                    }
            }
    }

    fun detach() {
        job?.cancel()
        job = null
        controls = null
        _state.value = null
        _lines.value = emptyList()
    }

    private fun linesOf(entity: LyricsEntity?): List<LiveLine> {
        val text = entity?.lyrics ?: return emptyList()
        if (text == LyricsEntity.LYRICS_NOT_FOUND || text.isBlank()) return emptyList()
        return parseLines(text)
    }

    /** Same formats as the lyrics screen: TTML (BetterLyrics, word timing) or synced LRC. */
    internal fun parseLines(text: String): List<LiveLine> {
        val normalized = LyricsUtils.normalizeLyricsText(text)
        return runCatching {
            val entries =
                if (LyricsUtils.isTtml(normalized)) LyricsUtils.parseTtml(normalized) else LyricsUtils.parseLyrics(normalized)
            LiveLyricsTimeline.build(entries)
        }.getOrDefault(emptyList())
    }
}
