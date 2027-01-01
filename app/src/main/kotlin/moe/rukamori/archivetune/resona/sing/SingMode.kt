/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.sing

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.resona.karaoke.KaraokeGrid
import moe.rukamori.archivetune.resona.karaoke.KaraokeMix
import moe.rukamori.archivetune.resona.karaoke.KaraokePlayback
import moe.rukamori.archivetune.resona.karaoke.KaraokeStore
import timber.log.Timber
import kotlin.math.ln
import kotlin.math.roundToInt

/** The end of a song: what is shown on the card. */
data class SingResult(
    val title: String,
    val points: Int,
    val hitPercent: Int,
    val stars: Int,
    /** Best result of this song before, 0 if there was none. */
    val previousBest: Int,
)

/** One song while the sing mode is on. */
internal class SingRun(val id: String, val title: String, durationMs: Long) {
    val score = SingScore(durationMs)
    private val target = FloatArray(score.frames) { Float.NaN }
    private val analysed = HashSet<Int>()

    @Volatile
    var notes: List<SingNote> = emptyList()
        private set

    /** Reads the notes of the next separated piece; false if there is none yet. */
    fun analyseNext(store: KaraokeStore, positionMs: Long): Boolean {
        val here = KaraokeGrid.chunkOf(positionMs.coerceAtLeast(0) * store.rate / 1000, store.rate)
        val chunk = (here until store.chunks).firstOrNull { it !in analysed && store.isReady(it) }
            ?: (0 until minOf(here, store.chunks)).firstOrNull { it !in analysed && store.isReady(it) }
            ?: return false
        analyse(store, chunk)
        analysed += chunk
        notes = SingNotes.of(target)
        return true
    }

    private fun analyse(store: KaraokeStore, chunk: Int) {
        val tracker = PitchTracker(store.rate, minLoudness = 0.01f)
        val from = KaraokeGrid.startFrame(chunk, store.rate)
        val to = KaraokeGrid.startFrame(chunk + 1, store.rate)
        val raw = FloatArray(tracker.window * tracker.step)
        val samples = FloatArray(tracker.window)
        var frame = (from * 1000 / store.rate / FRAME_MS).toInt()
        while (frame < target.size) {
            val center = frame.toLong() * FRAME_MS * store.rate / 1000
            if (center >= to) break
            if (center >= from) {
                store.readVocals(center - raw.size / 2, raw)
                tracker.reduce(raw, 0, samples, 0, samples.size)
                target[frame] = tracker.pitch(samples, 0)
            }
            frame++
        }
    }
}

/**
 * Sing mode: the separated vocals of the song become bars, the microphone becomes a line, and at the
 * end there are points. Needs karaoke. The voice is only measured: it is neither stored nor sent.
 */
object SingMode {
    private const val FEWEST_NOTE_FRAMES = 500
    private const val PREFS = "resona_sing"

    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _run = MutableStateFlow<SingRun?>(null)
    internal val run: StateFlow<SingRun?> = _run.asStateFlow()

    private val _result = MutableStateFlow<SingResult?>(null)
    val result: StateFlow<SingResult?> = _result.asStateFlow()

    internal val timeline = SingTimeline()

    @Volatile
    internal var clock: SingClock? = null
        private set

    private var context: Context? = null

    /** A restart waits until the cancelled run before it is really over. */
    private val reading = Mutex()

    /** How often MusicService reports the position. */
    val reportEveryMs: Long get() = if (_active.value) 100 else 500

    fun start(context: Context) {
        this.context = context.applicationContext
        _result.value = null
        _active.value = true
    }

    /** Also called when karaoke is switched off; a song that is not finished gives no card. */
    fun stop() {
        _active.value = false
        _run.value = null
        _result.value = null
        clock = null
        timeline.listening(false)
    }

    fun dismissResult() {
        _result.value = null
    }

    /**
     * Called together with the karaoke position, on the main thread. [delayMs] = how much later the
     * headphones in use play the song ("My devices"): the voice follows what is heard.
     */
    internal fun onPlayback(now: KaraokePlayback?, delayMs: Int = 0) {
        if (!_active.value) return
        var run = _run.value
        val before = clock
        val restarted = run != null && before != null && now != null && now.song.id == run.id &&
            now.positionMs < 3_000 && before.positionMs + delayMs > run.score.frames * FRAME_MS - 3_000
        if (run != null && (now == null || now.song.id != run.id || now.ended || restarted)) {
            finish(run)
            run = null
            _run.value = null
            clock = null
        }
        if (now == null || now.ended || now.durationMs <= 0) return
        if (run == null) {
            run = SingRun(now.song.id, now.title, now.durationMs)
            _run.value = run
        }
        val shift = (12 * ln(now.pitch.coerceAtLeast(0.01f).toDouble()) / ln(2.0)).toFloat()
        val sample = SingClock(run.score, (now.positionMs - delayMs).toDouble(), now.nanos, now.playing, now.speed, shift)
        clock = sample
        timeline.clock(sample)
    }

    private fun finish(run: SingRun) {
        val stand = run.score.stand(run.notes)
        // Skipped early or hardly any singing in it: a result would only be confusing.
        if (stand.noteFrames < FEWEST_NOTE_FRAMES || !run.score.mostlyCovered()) return
        val prefs = context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE) ?: return
        val best = prefs.getInt(run.id, 0)
        if (stand.points > best) prefs.edit().putInt(run.id, stand.points).apply()
        _result.value = SingResult(
            title = run.title,
            points = stand.points,
            hitPercent = (stand.hit * 100).roundToInt(),
            stars = SingScore.stars(stand.points),
            previousBest = best,
        )
    }

    /** Turns finished pieces of the separation into notes until cancelled. */
    internal suspend fun readNotes() = reading.withLock {
        withContext(Dispatchers.Default) { readUntilCancelled() }
    }

    private suspend fun readUntilCancelled() {
        while (currentCoroutineContext().isActive) {
            val run = _run.value
            val store = run?.let { KaraokeMix.stores[it.id] }
            val busy = try {
                run != null && store != null && run.analyseNext(store, clock?.positionMs?.toLong() ?: 0)
            } catch (e: RuntimeException) {
                Timber.tag("SingMode").w(e, "notes")
                false
            }
            if (!busy) delay(300)
        }
    }
}
