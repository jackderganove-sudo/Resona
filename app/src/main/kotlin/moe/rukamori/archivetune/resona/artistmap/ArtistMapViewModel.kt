/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.artistmap

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.utils.reportException
import javax.inject.Inject

@Immutable
data class ArtistMapState(
    val map: ArtistMap = ArtistMap.EMPTY,
    val selected: String? = null,
    /** Artists the user follows or hears a lot. */
    val own: Set<String> = emptySet(),
    val loading: Set<String> = emptySet(),
    val failed: Set<String> = emptySet(),
    /** YouTube Music named nobody similar, even when asked again. Another tap tries once more. */
    val withoutSimilar: Set<String> = emptySet(),
    /** The user's own artists were read from the database. */
    val started: Boolean = false,
)

@HiltViewModel
class ArtistMapViewModel
    @Inject
    constructor(
        private val database: MusicDatabase,
        savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        private val startId: String? = savedStateHandle.get<String>(ARTIST_MAP_ID)?.ifBlank { null }
        private val startName: String = savedStateHandle.get<String>(ARTIST_MAP_NAME).orEmpty()

        private val _state = MutableStateFlow(ArtistMapState())
        val state = _state.asStateFlow()

        /** Lives here so the map looks the same after coming back from an artist page. */
        val camera = ArtistMapCamera()

        private val mapLock = Mutex()
        private val requests = Semaphore(PARALLEL)
        private var work: Job = newWork()

        init {
            restart()
        }

        /** Back to the map as it was opened. */
        fun restart() {
            work.cancel()
            work = newWork()
            camera.followsMap = true
            _state.value = ArtistMapState()
            viewModelScope.launch(work) {
                val heard =
                    database
                        .mostPlayedMusicArtists(fromTimeStamp = 0, limit = OWN_ARTISTS)
                        .first()
                        .map { it.artist }
                val followed = database.artistsBookmarkedByPlayTimeAsc().first().map { it.artist }.reversed()
                val own = (heard + followed).mapTo(mutableSetOf()) { it.id }
                val first =
                    if (startId != null) {
                        val known = database.artist(startId).first()?.artist
                        listOf(MapArtist(startId, known?.name ?: startName, known?.thumbnailUrl))
                    } else {
                        val recent =
                            database
                                .mostPlayedMusicArtists(System.currentTimeMillis() - RECENT_MS, limit = OWN_ARTISTS)
                                .first()
                                .map { it.artist }
                        (recent + heard + followed)
                            .filter { it.isOnYouTube && it.blockedAt == null }
                            .distinctBy { it.id }
                            .take(ISLANDS)
                            .map { MapArtist(it.id, it.name, it.thumbnailUrl) }
                    }
                _state.value = ArtistMapState(map = ArtistMap.start(first), selected = startId, own = own, started = true)
                first.forEach { launch { load(it.id, if (startId == null) ISLAND_SIZE else ArtistMap.NEW_PER_TAP) } }
            }
        }

        /** A tap on a bubble: select it and show more artists around it. */
        fun open(id: String) {
            _state.update { it.copy(selected = id) }
            viewModelScope.launch(work) { load(id, ArtistMap.NEW_PER_TAP) }
        }

        private suspend fun load(
            id: String,
            maxNew: Int,
        ) {
            val known = _state.value.map.similar[id]
            if (known != null) {
                change { it.open(id, known, maxNew) }
                return
            }
            if (id in _state.value.loading) return
            _state.update { it.copy(loading = it.loading + id, failed = it.failed - id, withoutSimilar = it.withoutSimilar - id) }
            try {
                val (details, named) = requests.withPermit { withContext(Dispatchers.IO) { ArtistMapSource.read(id) } }
                val blocked = database.getBlockedArtistIds().toSet()
                val similar = named.filter { it.id !in blocked }
                change { map ->
                    map.withDetails(details).let { if (similar.isEmpty()) it else it.open(id, similar, maxNew) }
                }
                if (similar.isEmpty()) _state.update { it.copy(withoutSimilar = it.withoutSimilar + id) }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                reportException(exception)
                _state.update { it.copy(failed = it.failed + id) }
            }
            _state.update { it.copy(loading = it.loading - id) }
        }

        /** Everything that loads for the map as it is now; a restart stops it. */
        private fun newWork(): Job = SupervisorJob(viewModelScope.coroutineContext[Job])

        /** One change after the other: each one moves the bubbles of the map before it. */
        private suspend fun change(transform: (ArtistMap) -> ArtistMap) =
            mapLock.withLock {
                val changed = withContext(Dispatchers.Default) { transform(_state.value.map) }
                _state.update { it.copy(map = changed) }
            }

        private val ArtistEntity.isOnYouTube get() = !isLocal && isYouTubeArtist && !isPrivatelyOwnedArtist

        private companion object {
            const val OWN_ARTISTS = 60
            const val RECENT_MS = 180L * 24 * 60 * 60 * 1000

            /** Without a chosen artist the map starts with this many of the user's own, each with a few neighbours. */
            const val ISLANDS = 5
            const val ISLAND_SIZE = 3
            const val PARALLEL = 2
        }
    }
