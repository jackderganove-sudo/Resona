/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.karaoke

import android.content.Context
import android.os.Process
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import moe.rukamori.archivetune.resona.devices.DeviceProfiles
import moe.rukamori.archivetune.resona.sing.SingMode
import timber.log.Timber
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max

/** What the karaoke card shows. */
sealed interface KaraokeStatus {
    data object Off : KaraokeStatus

    /** Vocals still play until the separation has caught up. */
    data object Preparing : KaraokeStatus

    data object Active : KaraokeStatus

    /** Too long, live, or in a format that cannot be read. */
    data object Unsupported : KaraokeStatus

    /** The device separates more slowly than the song plays. */
    data object TooSlow : KaraokeStatus

    /** The bit-perfect USB output passes the audio on untouched. */
    data object BitPerfect : KaraokeStatus
}

/** A queue entry as the player's data sources know it. */
internal data class KaraokeSong(val id: String, val uri: String, val key: String)

/** What is playing; reported by MusicService twice a second while karaoke is on. */
internal data class KaraokePlayback(
    val song: KaraokeSong,
    val positionMs: Long,
    val next: KaraokeSong?,
    val bitPerfect: Boolean,
    // For the sing mode:
    val title: String = "",
    val durationMs: Long = 0,
    val playing: Boolean = false,
    val ended: Boolean = false,
    val speed: Float = 1f,
    val pitch: Float = 1f,
    /** When [positionMs] was read. */
    val nanos: Long = System.nanoTime(),
)

/**
 * Separates the playing song on the device, a little ahead of the playhead, only while
 * karaoke is on. Nothing leaves the phone.
 */
@OptIn(UnstableApi::class)
object ResonaKaraoke {
    private const val TAG = "ResonaKaraoke"
    private const val MAX_SECONDS = 12 * 60
    private const val AHEAD_SECONDS = 60
    /** About half a minute in reserve: with the screen off the first pieces of a song take longest. */
    private const val NEXT_SONG_CHUNKS = 10

    /** Decoding starts this much before the playhead; a jump further ahead than that starts it anew. */
    private const val LEAD_IN_SECONDS = 5
    private const val SKIP_SECONDS = 20
    private const val KEEP_FREE_BYTES = 300_000_000L

    private val _status = MutableStateFlow<KaraokeStatus>(KaraokeStatus.Off)
    val status: StateFlow<KaraokeStatus> = _status.asStateFlow()

    /**
     * One thread for the life of the app: the network's OpenMP runtime does not survive it ending and
     * a second one starting. It also keeps a restart waiting until the last network is freed.
     */
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "resona-karaoke") }

    private var worker: Worker? = null

    @Volatile
    private var playback: KaraokePlayback? = null

    fun setVocalLevel(percent: Int) {
        KaraokeMix.vocalLevel = percent.coerceIn(0, 100) / 100f
    }

    /** Called by the playback service; [factory] = the player's own data sources. */
    @Synchronized
    internal fun start(context: Context, factory: DataSource.Factory) {
        if (worker != null) return
        KaraokeMix.enabled = true
        _status.value = KaraokeStatus.Preparing
        worker = Worker(context.applicationContext, factory).also { executor.execute(it) }
    }

    @Synchronized
    internal fun stop() {
        KaraokeMix.enabled = false
        worker?.stopped = true
        worker = null
        playback = null
        SingMode.stop()
        _status.value = KaraokeStatus.Off
    }

    internal fun update(state: KaraokePlayback?) {
        playback = state
        SingMode.onPlayback(state, DeviceProfiles.lyricsDelayMs.value)
    }

    private class Song(val id: String, val decoder: SongDecoder, val store: KaraokeStore, val startUs: Long) {
        /** The decoder only runs forwards: is [chunk] before its start or too far ahead of it? */
        fun outOfReach(chunk: Int): Boolean {
            val start = KaraokeGrid.startFrame(chunk, decoder.rate)
            val before = startUs > 0 && (start - decoder.rate / 5).coerceAtLeast(0) < decoder.first
            return before || start > decoder.decoded + SKIP_SECONDS.toLong() * decoder.rate
        }

        /** Chunks past the real end do not exist (the file only announces an approximate length). */
        fun count(): Int = if (decoder.finished) KaraokeGrid.chunkCount(decoder.decoded, decoder.rate) else store.chunks

        fun close() {
            KaraokeMix.stores.remove(id, store)
            decoder.close()
        }
    }

    private class Worker(private val context: Context, private val factory: DataSource.Factory) : Runnable {
        @Volatile
        var stopped = false
        private val songs = LinkedHashMap<String, Song>()
        private val unsupported = HashSet<String>()
        private val failures = HashMap<String, Int>()
        private val retryAt = HashMap<String, Long>()

        /** Seconds one chunk takes; the start value keeps a safe distance to the playhead. */
        private var chunkCost = 1.5

        override fun run() {
            if (stopped) return
            // Behind the audio and the renderer, but ahead of ordinary background work.
            Process.setThreadPriority(Process.THREAD_PRIORITY_FOREGROUND)
            var network: NcnnVocalNetwork? = null
            try {
                // Before the network runs: its threads inherit the cores.
                val threads = KaraokeCpu.prepare()
                val loaded = NcnnVocalNetwork(context.assets, threads).also { network = it }
                Timber.tag(TAG).i("model ready, %d threads", threads)
                val separator = ChunkSeparator(loaded)
                while (!stopped) if (!work(separator)) Thread.sleep(200)
            } catch (e: Throwable) {
                Timber.tag(TAG).w(e, "karaoke stopped")
                if (!stopped) _status.value = KaraokeStatus.Unsupported
            } finally {
                songs.values.forEach { it.close() }
                songs.clear()
                network?.let { runCatching { it.close() } }
            }
        }

        /** Computes one chunk; false if there is nothing to do right now. */
        private fun work(separator: ChunkSeparator): Boolean {
            val now = playback ?: return false
            songs.keys.filter { it != now.song.id && it != now.next?.id }.forEach { songs.remove(it)?.close() }
            if (now.bitPerfect) {
                report(KaraokeStatus.BitPerfect)
                return false
            }
            var song = open(now.song, now.positionMs)
            val wanted = song?.let { nextOf(it, now.positionMs * it.store.rate / 1000) } ?: -1
            if (song != null && wanted >= 0 && song.outOfReach(wanted)) {
                songs.remove(song.id)?.close()
                song = open(now.song, now.positionMs)
            }
            if (song == null) {
                report(if (now.song.id in unsupported) KaraokeStatus.Unsupported else KaraokeStatus.Preparing)
                return false
            }
            val rate = song.store.rate
            val playhead = now.positionMs * rate / 1000
            val chunk = nextOf(song, playhead)
            val here = song.store.isFrameReady(playhead) || playhead >= song.store.frames - rate
            report(
                when {
                    here -> KaraokeStatus.Active
                    chunkCost > KaraokeGrid.chunkSeconds() -> KaraokeStatus.TooSlow
                    else -> KaraokeStatus.Preparing
                },
            )
            if (chunk >= 0 && KaraokeGrid.startFrame(chunk, rate) < playhead + AHEAD_SECONDS.toLong() * rate) {
                return compute(song, chunk, separator)
            }
            // The next song's beginning, so that karaoke does not pause between songs.
            val next = open(now.next ?: return false, 0) ?: return false
            val first = nextOf(next, 0, lead = 0.0)
            return first in 0 until NEXT_SONG_CHUNKS && compute(next, first, separator)
        }

        private fun nextOf(song: Song, playhead: Long, lead: Double = max(1.0, chunkCost * 1.2)): Int =
            KaraokeGrid.nextChunk(playhead, (lead * song.store.rate).toLong(), song.count(), song.store.rate, song.store::isReady)

        private fun compute(song: Song, chunk: Int, separator: ChunkSeparator): Boolean {
            val decoder = song.decoder
            val needed = KaraokeGrid.startFrame(chunk + 1, decoder.rate) + decoder.rate / 5
            try {
                decoder.decodeTo(needed) { !stopped && wanted(song.id) }
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "decode %s", song.id)
                failed(song.id, loadFailed = true)
                return false
            }
            if (!decoder.finished && decoder.decoded < needed && decoder.decoded < decoder.capacity) return false
            if (chunk >= song.count()) return true
            val started = System.nanoTime()
            val part = separator.separate(decoder, chunk)
            if (stopped) return false
            song.store.write(chunk, part)
            val seconds = (System.nanoTime() - started) / 1e9
            chunkCost = chunkCost * 0.6 + seconds * 0.4
            Timber.tag(TAG).i("%s chunk %d/%d in %.2f s (network %.2f s)", song.id, chunk, song.count(), seconds, separator.networkSeconds)
            return true
        }

        private fun open(wanted: KaraokeSong, positionMs: Long): Song? {
            val id = wanted.id
            songs[id]?.let { return it }
            if (id in unsupported || System.nanoTime() < (retryAt[id] ?: Long.MIN_VALUE)) return null
            val source = PlayerMediaDataSource(factory, wanted.uri, wanted.key)
            val startUs = (positionMs - LEAD_IN_SECONDS * 1000L).coerceAtLeast(0) * 1000
            var decoder: SongDecoder? = null
            try {
                val scratch = File(context.cacheDir, "karaoke")
                val room = context.cacheDir.usableSpace - KEEP_FREE_BYTES
                if (room < 0) throw SongDecoder.UnsupportedException("storage full")
                decoder = SongDecoder(source, File(scratch, "pcm"), MAX_SECONDS, startUs)
                if (decoder.capacity * (4 + KaraokeStore.FRAME_BYTES) > room) throw SongDecoder.UnsupportedException("storage full")
                val store = KaraokeStore(File(scratch, "parts"), decoder.rate, decoder.capacity)
                return Song(id, decoder, store, startUs).also {
                    songs[id] = it
                    KaraokeMix.stores[id] = store
                }
            } catch (e: SongDecoder.UnsupportedException) {
                Timber.tag(TAG).w(e, "open %s", id)
                unsupported += id
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "open %s", id)
                failed(id, loadFailed = source.loadFailed)
            }
            decoder?.close()
            return null
        }

        /** Loading trouble may pass, so it is tried again after 2, 4, 8 … 30 s; an unreadable format is not. */
        private fun failed(id: String, loadFailed: Boolean) {
            songs.remove(id)?.close()
            val count = (failures[id] ?: 0) + 1
            failures[id] = count
            if (!loadFailed && count >= 3) unsupported += id
            retryAt[id] = System.nanoTime() + minOf(30L, 1L shl minOf(count, 5)) * 1_000_000_000L
        }

        private fun wanted(id: String): Boolean = playback?.let { it.song.id == id || it.next?.id == id } ?: false

        private fun report(status: KaraokeStatus) {
            if (!stopped) _status.value = status
        }
    }
}
