package dev.jackderganove.resona.desktop.player

import dev.jackderganove.resona.desktop.data.Database
import dev.jackderganove.resona.desktop.data.Track
import dev.jackderganove.resona.desktop.mpv.LibMpv
import dev.jackderganove.resona.desktop.mpv.MpvPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Queue + mpv + history. All queue changes run on [scope] (the Swing main thread);
 * mpv callbacks only update numbers or post to [scope].
 */
class PlayerController(
    private val db: Database,
    private val scope: CoroutineScope,
    private val device: String,
    private val settings: dev.jackderganove.resona.desktop.data.Settings? = null,
) : MpvPlayer.Listener {
    data class State(
        val queue: PlayQueue = PlayQueue(),
        val playing: Boolean = false,
        val buffering: Boolean = false,
        val positionS: Double = 0.0,
        val durationS: Double = 0.0,
        val volume: Int = 70,
        val liked: Boolean = false,
        val radioLoading: Boolean = false,
        val error: PlayerError? = null,
    )

    enum class PlayerError { MPV_MISSING, LOAD_FAILED, RADIO_FAILED }

    private val _state = MutableStateFlow(State(volume = settings?.volume ?: 70))
    val state: StateFlow<State> = _state.asStateFlow()

    /** Notified whenever a play was written to the history (the home mixes refresh). */
    var onHistoryChanged: () -> Unit = {}

    /** Notified after a seek (MPRIS "Seeked" signal). */
    var onSeeked: (Double) -> Unit = {}

    @Volatile var historyEnabled: Boolean = settings?.historyEnabled ?: true
        set(value) {
            field = value
            settings?.historyEnabled = value
        }

    private val mpv: MpvPlayer? =
        try {
            MpvPlayer(this, envOptions())
        } catch (t: Throwable) {
            _state.update { it.copy(error = PlayerError.MPV_MISSING) }
            null
        }

    val available: Boolean get() = mpv != null

    /** Extra mpv options for tests/debugging, e.g. RESONA_MPV_OPTIONS="ao=null,volume-max=100". */
    private fun envOptions(): List<Pair<String, String>> =
        System.getenv("RESONA_MPV_OPTIONS").orEmpty().split(',').mapNotNull { kv ->
            val k = kv.substringBefore('=').trim()
            if (k.isEmpty() || !kv.contains('=')) null else k to kv.substringAfter('=').trim()
        }

    private val accounting = PlayAccounting()
    private var startedAtMs = 0L
    private var radioJob: Job? = null
    private var errorsInRow = 0

    init {
        mpv?.setVolume(_state.value.volume)
    }

    // ---- public API (call on the main thread) ----

    fun play(tracks: List<Track>, start: Int = 0) {
        if (tracks.isEmpty()) return
        radioJob?.cancel()
        finishCurrent()
        _state.update { it.copy(queue = PlayQueue(tracks, start.coerceIn(tracks.indices)), error = it.error.takeIf { e -> e == PlayerError.MPV_MISSING }) }
        startCurrent()
    }

    /** Plays [seed] and fills the queue with YouTube Music's radio for it. */
    fun playRadio(seed: Track) {
        play(listOf(seed))
        radioJob =
            scope.launch {
                _state.update { it.copy(radioLoading = true) }
                val r = withContext(Dispatchers.IO) { YouTubeTracks.radio(seed) }
                _state.update { s ->
                    r.fold(
                        onSuccess = { s.copy(queue = s.queue.enqueue(it), radioLoading = false) },
                        onFailure = { s.copy(radioLoading = false, error = PlayerError.RADIO_FAILED) },
                    )
                }
            }
    }

    fun enqueue(t: Track) = changeQueue { it.enqueue(listOf(t)) }

    fun playNext(t: Track) = changeQueue { it.playNext(t) }

    fun removeAt(i: Int) = changeQueue { it.removeAt(i) }

    fun move(from: Int, to: Int) = changeQueue { it.move(from, to) }

    fun shuffleUpcoming() = changeQueue { it.shuffleUpcoming() }

    private fun changeQueue(f: (PlayQueue) -> PlayQueue) {
        val wasEmpty = _state.value.queue.current == null
        _state.update { it.copy(queue = f(it.queue)) }
        if (wasEmpty && _state.value.queue.current != null) startCurrent()
    }

    fun next() {
        val q = _state.value.queue
        if (!q.hasNext) return
        finishCurrent()
        _state.update { it.copy(queue = q.next()) }
        startCurrent()
    }

    fun previous() {
        val s = _state.value
        if (s.positionS > 3 || !s.queue.hasPrevious) {
            seek(0.0)
            return
        }
        finishCurrent()
        _state.update { it.copy(queue = s.queue.previous()) }
        startCurrent()
    }

    fun jumpTo(i: Int) {
        val q = _state.value.queue
        if (i == q.index || i !in q.tracks.indices) return
        finishCurrent()
        _state.update { it.copy(queue = q.jumpTo(i)) }
        startCurrent()
    }

    fun togglePlay() {
        val s = _state.value
        if (s.queue.current == null) return
        if (idle) startCurrent() else mpv?.setPaused(s.playing)
    }

    fun setPlaying(playing: Boolean) {
        if (_state.value.queue.current != null) mpv?.setPaused(!playing)
    }

    fun seek(seconds: Double) {
        val target = seconds.coerceAtLeast(0.0)
        accounting.onSeek(target)
        mpv?.seek(target)
        _state.update { it.copy(positionS = target) }
        onSeeked(target)
    }

    fun setVolume(v: Int) {
        val vol = v.coerceIn(0, 100)
        mpv?.setVolume(vol)
        _state.update { it.copy(volume = vol) }
        settings?.volume = vol
    }

    fun toggleLike() {
        val t = _state.value.queue.current ?: return
        val liked = !_state.value.liked
        _state.update { it.copy(liked = liked) }
        scope.launch(Dispatchers.IO) { db.setLiked(t, liked) }
    }

    fun clearError() = _state.update { it.copy(error = null) }

    fun stop() {
        finishCurrent()
        mpv?.stop()
        _state.update { it.copy(playing = false, positionS = 0.0) }
    }

    fun shutdown() {
        finishCurrent()
        mpv?.close()
    }

    // ---- internals ----

    private fun startCurrent() {
        val t = _state.value.queue.current ?: return
        accounting.reset()
        startedAtMs = System.currentTimeMillis()
        _state.update { it.copy(positionS = 0.0, durationS = (t.durationMs ?: 0) / 1000.0, buffering = true, liked = false) }
        scope.launch(Dispatchers.IO) {
            val liked = db.isLiked(t.id)
            _state.update { if (it.queue.current?.id == t.id) it.copy(liked = liked) else it }
        }
        val player = mpv ?: return
        player.load(t.playUrl)
        player.setPaused(false)
    }

    /** Writes the play of the current track to the history (event or skip), once. */
    private fun finishCurrent() {
        val t = _state.value.queue.current ?: return
        if (startedAtMs == 0L) return
        val started = startedAtMs
        startedAtMs = 0L
        val durationMs = (_state.value.durationS * 1000).toLong().takeIf { it > 0 } ?: t.durationMs
        val result = accounting.finish(durationMs)
        accounting.reset()
        if (!historyEnabled) return
        scope.launch(Dispatchers.IO) {
            when (result) {
                is PlayAccounting.Result.Event -> db.insertEvent(t, started, result.playedMs, durationMs, result.skipped, device)
                is PlayAccounting.Result.Skip -> db.insertSkip(t, started, result.playedMs, durationMs, device)
                PlayAccounting.Result.Nothing -> return@launch
            }
            withContext(scope.coroutineContext) { onHistoryChanged() }
        }
    }

    // ---- mpv callbacks (mpv event thread) ----

    override fun onPosition(seconds: Double) {
        val s = _state.value
        accounting.onPosition(seconds, s.playing && !s.buffering)
        _state.update { it.copy(positionS = seconds) }
    }

    override fun onDuration(seconds: Double) {
        if (seconds > 0) _state.update { it.copy(durationS = seconds) }
    }

    @Volatile private var paused = false

    @Volatile private var idle = true

    override fun onPause(paused: Boolean) {
        this.paused = paused
        _state.update { it.copy(playing = !paused && !idle) }
    }

    override fun onIdle(idle: Boolean) {
        this.idle = idle
        _state.update { it.copy(playing = !paused && !idle) }
    }

    override fun onBuffering(buffering: Boolean) = _state.update { it.copy(buffering = buffering) }

    override fun onFileLoaded() {
        errorsInRow = 0
        _state.update { it.copy(buffering = false, error = null) }
    }

    override fun onEndFile(reason: Int, error: Int) {
        when (reason) {
            LibMpv.END_REASON_EOF -> scope.launch { advanceAfterEnd() }
            LibMpv.END_REASON_ERROR ->
                scope.launch {
                    errorsInRow++
                    _state.update { it.copy(error = PlayerError.LOAD_FAILED, buffering = false) }
                    // Skip unplayable tracks, but stop after three failures in a row (network down, yt-dlp missing).
                    if (errorsInRow < 3) {
                        delay(1_500)
                        advanceAfterEnd()
                    } else {
                        startedAtMs = 0L
                    }
                }
        }
    }

    private fun advanceAfterEnd() {
        val q = _state.value.queue
        finishCurrent()
        if (q.hasNext) {
            _state.update { it.copy(queue = q.next()) }
            startCurrent()
        } else {
            _state.update { it.copy(playing = false, positionS = 0.0) }
        }
    }
}
