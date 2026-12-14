package dev.jackderganove.resona.desktop.player

import dev.jackderganove.resona.desktop.audio.AudioChain
import dev.jackderganove.resona.desktop.audio.AutoEqBundle
import dev.jackderganove.resona.desktop.audio.EqSetting
import dev.jackderganove.resona.desktop.audio.EqStore
import dev.jackderganove.resona.desktop.audio.OutputDevice
import dev.jackderganove.resona.desktop.audio.OutputDevices
import dev.jackderganove.resona.desktop.audio.Tempo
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.resona.MostReplayed
import moe.rukamori.archivetune.resona.autoeq.AutoEqProfile
import moe.rukamori.archivetune.resona.sources.ResonaSources
import moe.rukamori.archivetune.resona.sources.mediaSource
import moe.rukamori.archivetune.sources.MixSection
import moe.rukamori.archivetune.sources.SourceId
import moe.rukamori.archivetune.sources.StreamProtocol

/**
 * Queue + mpv + history. All queue changes run on [scope] (the Swing main thread);
 * mpv callbacks only update numbers or post to [scope].
 *
 * Two mpv instances ("decks") make real crossfades possible: near the end of a song the next
 * one starts on the idle deck and the volumes are ramped against each other. Without
 * crossfade only deck 0 exists.
 */
class PlayerController(
    private val db: Database,
    private val scope: CoroutineScope,
    private val device: String,
    private val settings: dev.jackderganove.resona.desktop.data.Settings? = null,
    private val eqStore: EqStore? = null,
    /** Extra mpv options (tests: ao=null); default from RESONA_MPV_OPTIONS. */
    private val mpvOptions: List<Pair<String, String>>? = null,
) {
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
        val tempo: Tempo = Tempo(),
        val crossfadeS: Int = 0,
        val sleep: Sleep? = null,
        /** Seconds of the "most replayed" point of the current song (YouTube only), if known. */
        val dropS: Double? = null,
        val outputs: List<OutputDevice> = emptyList(),
        val output: String = "auto",
        val eq: EqSetting = EqSetting(),
        val autoEqSuggestion: AutoEqSuggestion? = null,
        /** Tracklist of a Mixcloud/SoundCloud mix (with start times). */
        val sections: List<MixSection> = emptyList(),
    )

    /** Sleep timer: ends at [endsAtMs], or after the current song when [endOfTrack]. */
    data class Sleep(val endsAtMs: Long?, val endOfTrack: Boolean)

    data class AutoEqSuggestion(val key: String, val deviceName: String, val profile: AutoEqProfile)

    enum class PlayerError { MPV_MISSING, LOAD_FAILED, RADIO_FAILED, SOURCE_FAILED }

    private val _state =
        MutableStateFlow(
            State(
                volume = settings?.volume ?: 70,
                crossfadeS = settings?.int("crossfadeS", 0)?.coerceIn(0, 12) ?: 0,
                tempo = Tempo(settings?.double("speed", 1.0) ?: 1.0, settings?.double("pitch", 1.0) ?: 1.0),
                output = settings?.string("audioDevice") ?: "auto",
            ),
        )
    val state: StateFlow<State> = _state.asStateFlow()

    /** Notified whenever a play was written to the history (the home mixes refresh). */
    var onHistoryChanged: () -> Unit = {}

    /** Notified after a seek (MPRIS "Seeked" signal). */
    var onSeeked: (Double) -> Unit = {}

    /** Downloaded file of a song, if any: played from disk instead of streaming. */
    var localPath: (String) -> String? = { null }

    /** Notified when a new song starts (lyrics, mini lyrics). */
    var onTrackChanged: (Track?) -> Unit = {}

    @Volatile var historyEnabled: Boolean = settings?.historyEnabled ?: true
        set(value) {
            field = value
            settings?.historyEnabled = value
        }

    private inner class Deck(val index: Int) : MpvPlayer.Listener {
        override fun onPosition(seconds: Double) = if (index == active) onActivePosition(seconds) else Unit

        override fun onDuration(seconds: Double) {
            if (index == active && seconds > 0) _state.update { it.copy(durationS = seconds) }
        }

        override fun onPause(paused: Boolean) {
            if (index != active) return
            this@PlayerController.paused = paused
            _state.update { it.copy(playing = !paused && !idle) }
        }

        override fun onIdle(idle: Boolean) {
            if (index != active) return
            this@PlayerController.idle = idle
            _state.update { it.copy(playing = !paused && !idle) }
        }

        override fun onBuffering(buffering: Boolean) {
            if (index == active) _state.update { it.copy(buffering = buffering) }
        }

        override fun onFileLoaded() {
            if (index != active) return
            errorsInRow = 0
            _state.update { it.copy(buffering = false, error = null) }
        }

        override fun onEndFile(reason: Int, error: Int) {
            if (index != active) return
            this@PlayerController.onEndFile(reason)
        }
    }

    private val decks = arrayOfNulls<MpvPlayer>(2)

    @Volatile private var active = 0

    private fun envOptions(): List<Pair<String, String>> =
        System.getenv("RESONA_MPV_OPTIONS").orEmpty().split(',').mapNotNull { kv ->
            val k = kv.substringBefore('=').trim()
            if (k.isEmpty() || !kv.contains('=')) null else k to kv.substringAfter('=').trim()
        }

    private fun createDeck(i: Int): MpvPlayer? =
        try {
            MpvPlayer(Deck(i), mpvOptions ?: envOptions()).also { applyAudio(it) }
        } catch (t: Throwable) {
            null
        }

    private val mpv: MpvPlayer? get() = decks[active]

    val available: Boolean get() = decks[0] != null

    /** Whether mpv has the rubberband filter (pitch without speed change). */
    val rubberband: Boolean by lazy {
        val p = decks[0] ?: return@lazy false
        val ok = p.setProperty("af", "rubberband") >= 0
        p.setProperty("af", AudioChain.af(_state.value.eq, _state.value.tempo, false))
        ok
    }

    private val accounting = PlayAccounting()
    private var startedAtMs = 0L
    private var radioJob: Job? = null
    private var fadeJob: Job? = null
    private var sleepJob: Job? = null
    private var errorsInRow = 0

    @Volatile private var paused = false

    @Volatile private var idle = true

    @Volatile private var crossfading = false

    init {
        // Created after all fields: mpv events arrive on their own thread right away.
        decks[0] = createDeck(0)
        if (decks[0] == null) _state.update { it.copy(error = PlayerError.MPV_MISSING) }
        scope.launch { refreshOutputs() }
    }

    // ---- public API (call on the main thread) ----

    fun play(tracks: List<Track>, start: Int = 0) {
        if (tracks.isEmpty()) return
        radioJob?.cancel()
        finishCurrent()
        _state.update { it.copy(queue = PlayQueue(tracks, start.coerceIn(tracks.indices)), error = it.error.takeIf { e -> e == PlayerError.MPV_MISSING }) }
        startCurrent()
    }

    /** Plays [seed] and fills the queue with YouTube Music's radio for it (or the source's related items). */
    fun playRadio(seed: Track) {
        play(listOf(seed))
        radioJob =
            scope.launch {
                _state.update { it.copy(radioLoading = true) }
                val r =
                    withContext(Dispatchers.IO) {
                        if (seed.id.mediaSource() == SourceId.YOUTUBE) {
                            YouTubeTracks.radio(seed)
                        } else {
                            runCatching {
                                ResonaSources.sourceFor(seed.id.mediaSource()).related(ResonaSources.keyOf(seed.id)).map(SourceTracks::track)
                            }
                        }
                    }
                _state.update { s ->
                    r.fold(
                        onSuccess = { s.copy(queue = s.queue.enqueue(it), radioLoading = false) },
                        onFailure = { s.copy(radioLoading = false, error = PlayerError.RADIO_FAILED) },
                    )
                }
            }
    }

    fun enqueue(t: Track) = changeQueue { it.enqueue(listOf(t)) }

    fun enqueueAll(t: List<Track>) = changeQueue { it.enqueue(t) }

    fun playNext(t: Track) = changeQueue { it.playNext(t) }

    /** "Insert at position N" (1-based in the visible queue), like Android's queue extras. */
    fun insertAt(t: Track, position: Int) = changeQueue { it.insertAt(t, position) }

    fun removeAt(i: Int) = changeQueue { it.removeAt(i) }

    fun move(from: Int, to: Int) = changeQueue { it.move(from, to) }

    fun shuffleUpcoming() = changeQueue { it.shuffleUpcoming() }

    fun clearUpcoming() = changeQueue { it.clearUpcoming() }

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

    fun seekBy(delta: Double) {
        val s = _state.value
        val max = if (s.durationS > 0) s.durationS - 1 else Double.MAX_VALUE
        seek((s.positionS + delta).coerceIn(0.0, max))
    }

    /** "Jump to the drop": the most replayed point of the song (YouTube's heatmap). */
    fun jumpToDrop(): Boolean {
        val d = _state.value.dropS ?: return false
        seek(d)
        return true
    }

    fun setVolume(v: Int) {
        val vol = v.coerceIn(0, 100)
        if (fadeJob?.isActive != true) mpv?.setVolume(vol)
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

    // ---- tempo / crossfade / sleep ----

    fun setTempo(t: Tempo) {
        val tempo = Tempo(t.speed.coerceIn(0.5, 2.0), t.pitch.coerceIn(0.5, 2.0))
        _state.update { it.copy(tempo = tempo) }
        settings?.setDouble("speed", tempo.speed)
        settings?.setDouble("pitch", tempo.pitch)
        decks.forEach { it?.let(::applyAudio) }
    }

    fun setCrossfade(seconds: Int) {
        val s = seconds.coerceIn(0, 12)
        _state.update { it.copy(crossfadeS = s) }
        settings?.setInt("crossfadeS", s)
    }

    /** Sleep timer in minutes (0 = off) or at the end of the current song. */
    fun setSleep(minutes: Int, endOfTrack: Boolean = false) {
        sleepJob?.cancel()
        if (minutes <= 0 && !endOfTrack) {
            _state.update { it.copy(sleep = null) }
            return
        }
        val sleep = if (endOfTrack) Sleep(null, true) else Sleep(System.currentTimeMillis() + minutes * 60_000L, false)
        _state.update { it.copy(sleep = sleep) }
        if (sleep.endsAtMs != null) {
            sleepJob =
                scope.launch {
                    while (isActive && System.currentTimeMillis() < sleep.endsAtMs - SLEEP_FADE_MS) delay(1_000)
                    // Gentle fade, then pause and restore the volume for the next start.
                    val vol = _state.value.volume
                    val steps = 40
                    for (i in steps downTo 0) {
                        mpv?.setVolume(vol * i / steps)
                        delay(SLEEP_FADE_MS / steps)
                    }
                    setPlaying(false)
                    delay(300)
                    mpv?.setVolume(vol)
                    _state.update { it.copy(sleep = null) }
                }
        }
    }

    // ---- output devices + EQ ----

    suspend fun refreshOutputs() {
        val list = withContext(Dispatchers.IO) { OutputDevices.parse(decks[0]?.getProperty("audio-device-list")) }
        _state.update { it.copy(outputs = list) }
        val wanted = _state.value.output
        if (wanted != "auto" && list.none { it.name == wanted }) {
            // Device gone (Bluetooth off): fall back to auto, keep the choice for next time.
            decks.forEach { it?.setProperty("audio-device", "auto") }
        }
        applyEqFor(currentOutputKey(), suggest = true)
    }

    fun selectOutput(name: String) {
        _state.update { it.copy(output = name, autoEqSuggestion = null) }
        settings?.setString("audioDevice", name.takeIf { it != "auto" })
        decks.forEach { it?.setProperty("audio-device", name) }
        applyEqFor(currentOutputKey(), suggest = true)
    }

    /** The device the sound goes to now: chosen one, or (auto) the default sink if mpv tells us. */
    fun currentOutputKey(): String {
        val s = _state.value
        if (s.output != "auto") return OutputDevices.key(s.output)
        return decks[0]?.getProperty("current-ao-device")?.let(OutputDevices::key)?.takeIf { it.isNotBlank() } ?: "auto"
    }

    fun currentOutputName(): String {
        val s = _state.value
        val key = currentOutputKey()
        return s.outputs.firstOrNull { OutputDevices.key(it.name) == key }?.description ?: key
    }

    fun setEq(eq: EqSetting) {
        eqStore?.set(currentOutputKey(), eq)
        _state.update { it.copy(eq = eq) }
        decks.forEach { it?.let(::applyAudio) }
    }

    fun setEqSameForAll(on: Boolean) {
        eqStore?.setSameForAll(on)
        applyEqFor(currentOutputKey(), suggest = false)
    }

    fun answerAutoEq(use: Boolean, never: Boolean = false) {
        val sug = _state.value.autoEqSuggestion ?: return
        _state.update { it.copy(autoEqSuggestion = null) }
        if (use) setEq(_state.value.eq.copy(enabled = true, autoEq = sug.profile.toLine(), autoEqStrength = 1.0))
        if (never) eqStore?.neverSuggest(sug.key)
    }

    private fun applyEqFor(key: String, suggest: Boolean) {
        val store = eqStore ?: return
        val eq = store.forDevice(key)
        _state.update { it.copy(eq = eq) }
        decks.forEach { it?.let(::applyAudio) }
        if (!suggest || key == "auto" || store.hasOwn(key) || key in store.state.noSuggest) return
        val name = currentOutputName()
        if (!AutoEqBundle.isHeadphoneLike(name)) return
        scope.launch {
            val profile = withContext(Dispatchers.Default) { runCatching { AutoEqBundle.match(name) }.getOrNull() } ?: return@launch
            _state.update { it.copy(autoEqSuggestion = AutoEqSuggestion(key, name, profile)) }
        }
    }

    private fun applyAudio(p: MpvPlayer) {
        val s = _state.value
        val rb = runCatching { rubberband }.getOrDefault(false)
        val (speed, correction) = AudioChain.speedFor(s.tempo, rb)
        p.setProperty("audio-pitch-correction", if (correction) "yes" else "no")
        p.setProperty("speed", speed.toString())
        p.setProperty("af", AudioChain.af(s.eq, s.tempo, rb, pulseEnabled))
        if (s.output != "auto") p.setProperty("audio-device", s.output)
    }

    /** Cover pulse (bass pulse on Android): level meter in the filter chain while the player view is open. */
    @Volatile var pulseEnabled = false
        set(v) {
            if (field == v) return
            field = v
            decks.forEach { it?.let(::applyAudio) }
        }

    /** Current RMS level of the playing deck in dB, or null. */
    fun levelDb(): Double? = AudioChain.pulseDb(mpv?.getProperty("af-metadata/pulse"))

    fun stop() {
        finishCurrent()
        decks.forEach { it?.stop() }
        _state.update { it.copy(playing = false, positionS = 0.0) }
    }

    /** Quit: the last play is written right here (not in the background), then mpv stops. */
    fun shutdown() {
        finishCurrent(blocking = true)
        decks.forEach { it?.close() }
    }

    // ---- internals ----

    private fun startCurrent(onDeck: MpvPlayer? = mpv, volume: Int? = null) {
        val t = _state.value.queue.current ?: return
        accounting.reset()
        startedAtMs = System.currentTimeMillis()
        _state.update { it.copy(positionS = 0.0, durationS = (t.durationMs ?: 0) / 1000.0, buffering = true, liked = false, dropS = null, sections = emptyList()) }
        onTrackChanged(t)
        scope.launch(Dispatchers.IO) {
            val liked = db.isLiked(t.id)
            _state.update { if (it.queue.current?.id == t.id) it.copy(liked = liked) else it }
        }
        if (t.id.mediaSource() == SourceId.YOUTUBE && t.source == "youtube") {
            scope.launch {
                val drop = runCatching { MostReplayed.heatmap(t.id)?.dropTimeSeconds }.getOrNull()
                _state.update { if (it.queue.current?.id == t.id) it.copy(dropS = drop) else it }
            }
        }
        val player = onDeck ?: return
        if (volume != null) player.setVolume(volume) else player.setVolume(_state.value.volume)
        val src = t.id.mediaSource()
        val local = localPath(t.id)
        if (local != null) {
            player.setProperty("http-header-fields", "")
            player.load(local)
            player.setPaused(false)
            return
        }
        if (src == SourceId.YOUTUBE) {
            player.setProperty("http-header-fields", "")
            player.load(t.playUrl)
            player.setPaused(false)
            return
        }
        // Mixcloud / SoundCloud: resolve the stream right before playback (same code as Android).
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { ResonaSources.sourceFor(src).resolveStream(ResonaSources.keyOf(t.id)) } }
            if (_state.value.queue.current?.id != t.id) return@launch
            r.onSuccess { stream ->
                val f = stream.formats.firstOrNull { it.protocol != StreamProtocol.DASH } ?: stream.formats.firstOrNull()
                if (f == null) {
                    _state.update { it.copy(error = PlayerError.SOURCE_FAILED, buffering = false) }
                    return@launch
                }
                player.setProperty("http-header-fields", stream.headers.entries.joinToString(",") { "${it.key}: ${it.value.replace(",", "\\,")}" })
                player.load(f.url)
                player.setPaused(false)
                _state.update { it.copy(sections = stream.item.sections) }
            }.onFailure {
                _state.update { it.copy(error = PlayerError.SOURCE_FAILED, buffering = false) }
            }
        }
    }

    /** Writes the play of the current track to the history (event or skip), once. */
    private fun finishCurrent(blocking: Boolean = false) {
        val t = _state.value.queue.current ?: return
        if (startedAtMs == 0L) return
        val started = startedAtMs
        startedAtMs = 0L
        val durationMs = (_state.value.durationS * 1000).toLong().takeIf { it > 0 } ?: t.durationMs
        val result = accounting.finish(durationMs)
        accounting.reset()
        if (!historyEnabled) return
        val write = {
            when (result) {
                is PlayAccounting.Result.Event -> db.insertEvent(t, started, result.playedMs, durationMs, result.skipped, device)
                is PlayAccounting.Result.Skip -> db.insertSkip(t, started, result.playedMs, durationMs, device)
                PlayAccounting.Result.Nothing -> null
            }
        }
        if (blocking) {
            runCatching { write() }
            return
        }
        scope.launch(Dispatchers.IO) {
            write() ?: return@launch
            withContext(scope.coroutineContext) { onHistoryChanged() }
        }
    }

    private fun onActivePosition(seconds: Double) {
        val s = _state.value
        accounting.onPosition(seconds, s.playing && !s.buffering)
        _state.update { it.copy(positionS = seconds) }
        val cf = s.crossfadeS
        if (cf > 0 && !crossfading && s.playing && s.durationS > cf + 10 && seconds >= s.durationS - cf && s.queue.hasNext && s.sleep?.endOfTrack != true) {
            crossfading = true
            scope.launch { crossfade(cf) }
        }
    }

    /** Starts the next song on the other deck and ramps both volumes over [seconds]. */
    private suspend fun crossfade(seconds: Int) {
        val from = mpv
        val nextIndex = 1 - active
        if (decks[nextIndex] == null) decks[nextIndex] = withContext(Dispatchers.IO) { createDeck(nextIndex) }
        val to = decks[nextIndex]
        if (from == null || to == null) {
            crossfading = false
            return
        }
        val q = _state.value.queue
        finishCurrent()
        _state.update { it.copy(queue = q.next()) }
        active = nextIndex
        paused = false
        idle = false
        startCurrent(to, volume = 0)
        val vol = _state.value.volume
        fadeJob?.cancel()
        fadeJob =
            scope.launch {
                val steps = (seconds * 20).coerceAtLeast(1)
                for (i in 1..steps) {
                    val x = i.toDouble() / steps
                    // Equal-power curve: no dip in the middle.
                    to.setVolume((vol * kotlin.math.sin(x * Math.PI / 2)).toInt())
                    from.setVolume((vol * kotlin.math.cos(x * Math.PI / 2)).toInt())
                    delay(50)
                }
                from.stop()
                from.setVolume(vol)
                to.setVolume(_state.value.volume)
                crossfading = false
            }
    }

    private fun onEndFile(reason: Int) {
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
        if (_state.value.sleep?.endOfTrack == true) {
            _state.update { it.copy(sleep = null, playing = false, positionS = 0.0) }
            if (q.hasNext) _state.update { it.copy(queue = q.next()) }
            return
        }
        if (q.hasNext) {
            _state.update { it.copy(queue = q.next()) }
            startCurrent()
        } else {
            _state.update { it.copy(playing = false, positionS = 0.0) }
        }
    }

    companion object {
        const val SLEEP_FADE_MS = 8_000L
    }
}
