/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.lyricsearch

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.LyricsVersion
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.lyrics.LyricsHelper
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.resona.sources.isMixcloudMediaId
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/** Progress of "Load missing lyrics". */
data class LyricsLoading(
    val done: Int,
    val total: Int,
    val found: Int,
    val state: State,
) {
    enum class State { RUNNING, FINISHED, STOPPED, FAILED }
}

/**
 * The lyrics of the own library as a search index. Read from the database on the first search and
 * then only where something changed. Lyrics are stored when a song is played; the rest can be loaded
 * on request.
 */
@Singleton
class LyricsLibrary
    @Inject
    constructor(
        private val database: MusicDatabase,
        private val lyricsHelper: LyricsHelper,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val mutex = Mutex()
        private val index = LyricsSearchIndex()
        private val versions = HashMap<String, LyricsVersion>()
        private var loadJob: Job? = null

        private val _loading = MutableStateFlow<LyricsLoading?>(null)
        val loading = _loading.asStateFlow()

        suspend fun search(query: String): List<LyricsHit> = mutex.withLock { index.search(query) }

        /** Brings the index up to date; [onProgress] is called after every part, with whether it was the last one. */
        suspend fun refresh(onProgress: suspend (complete: Boolean) -> Unit) {
            val stored = database.searchableLyrics().associateBy { it.id }
            val changed =
                mutex.withLock {
                    (versions.keys - stored.keys).forEach {
                        index.remove(it)
                        versions.remove(it)
                    }
                    stored.values.filter { versions[it.id] != it }
                }
            changed.chunked(CHUNK).forEach { chunk ->
                val lyrics = database.getLyricsByIds(chunk.map { it.id })
                val parsed =
                    coroutineScope {
                        lyrics
                            .chunked(CHUNK / PARSERS)
                            .map { part -> async(Dispatchers.Default) { part.map { it.id to LyricsSearchIndex.lines(it.lyrics) } } }
                            .awaitAll()
                            .flatten()
                    }
                mutex.withLock {
                    parsed.forEach { (id, lines) -> index.put(id, lines) }
                    chunk.forEach { versions[it.id] = it }
                }
                onProgress(false)
            }
            onProgress(true)
        }

        suspend fun missingCount(): Int = missing().size

        private suspend fun missing(): List<Song> =
            database.songsWithoutLyrics(MAX_SONG_SECONDS).filterNot { it.id.isMixcloudMediaId() }

        /** Asks the lyrics providers for every song of the library that has none yet, one after another. */
        @Synchronized
        fun loadMissing() {
            if (loadJob?.isActive == true) return
            loadJob =
                scope.launch {
                    try {
                        load(missing())
                    } catch (e: CancellationException) {
                        _loading.value = _loading.value?.copy(state = LyricsLoading.State.STOPPED)
                        throw e
                    } catch (e: Exception) {
                        Timber.w(e, "Missing lyrics could not be loaded")
                        _loading.value = (_loading.value ?: LyricsLoading(0, 0, 0, LyricsLoading.State.FAILED)).copy(state = LyricsLoading.State.FAILED)
                    }
                }
        }

        @Synchronized
        fun stopLoading() {
            loadJob?.cancel()
        }

        private suspend fun load(songs: List<Song>) {
            var progress = LyricsLoading(0, songs.size, 0, LyricsLoading.State.RUNNING)
            _loading.value = progress
            var failuresInARow = 0
            for (song in songs) {
                val fetched =
                    try {
                        lyricsHelper.getLyrics(song.toMediaMetadata())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                if (fetched != null && fetched.isConclusive) {
                    failuresInARow = 0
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
                } else if (++failuresInARow >= MAX_FAILURES) {
                    // Offline, or the providers want a break.
                    _loading.value = progress.copy(state = LyricsLoading.State.FAILED)
                    return
                }
                progress = progress.copy(done = progress.done + 1, found = progress.found + if (fetched?.isFound == true) 1 else 0)
                _loading.value = progress
                delay(PAUSE_MS)
            }
            _loading.value = progress.copy(state = LyricsLoading.State.FINISHED)
        }

        private companion object {
            const val CHUNK = 80
            const val PARSERS = 4
            const val MAX_FAILURES = 5
            const val PAUSE_MS = 300L

            /** Longer ones are mixes and have no lyrics. */
            const val MAX_SONG_SECONDS = 15 * 60
        }
    }
