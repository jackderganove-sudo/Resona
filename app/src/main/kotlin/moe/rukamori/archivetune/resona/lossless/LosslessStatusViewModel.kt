package moe.rukamori.archivetune.resona.lossless

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.history.LosslessMatching
import moe.rukamori.archivetune.localmedia.ScanLocalMusicUseCase
import moe.rukamori.archivetune.resona.sources.isOtherSourceMediaId
import moe.rukamori.archivetune.utils.reportException
import javax.inject.Inject

/** A song with its import state; [file] is the imported file that belongs to it. */
@Immutable
data class LosslessSong(
    val song: Song,
    val state: LosslessMatching.State,
    val file: Song?,
)

@Immutable
data class LosslessStatus(
    val songs: List<LosslessSong>,
    /** False while nothing at all has been imported yet. */
    val hasLocalFiles: Boolean,
) {
    val imported: List<LosslessSong> = songs.filter { it.state == LosslessMatching.State.LOSSLESS }

    /** Not there yet, or only as a compressed file. */
    val missing: List<LosslessSong> = songs.filter { it.state != LosslessMatching.State.LOSSLESS }
}

/** Compares the whole library or one playlist with the imported local files. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LosslessStatusViewModel
    @Inject
    constructor(
        private val database: MusicDatabase,
        private val scanLocalMusic: ScanLocalMusicUseCase,
        private val savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        /** Null = whole library. */
        val playlistId: StateFlow<String?> = savedStateHandle.getStateFlow(LosslessRoutes.PLAYLIST, null)

        val playlists: StateFlow<List<Playlist>> =
            database
                .playlistsByNameAsc()
                .map { list -> list.filterNot { it.playlist.isHidden } }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

        /** Null while loading. */
        val status: StateFlow<LosslessStatus?> =
            playlistId
                .flatMapLatest { id ->
                    combine(songsOf(id), database.localSongs()) { songs, files -> compare(songs, files) as LosslessStatus? }
                }.flowOn(Dispatchers.Default)
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

        init {
            // Files copied to the phone since the last scan should count right away.
            viewModelScope.launch {
                try {
                    val configuration = scanLocalMusic.currentConfiguration()
                    val allowed = !configuration.requiresMediaPermission || scanLocalMusic.readAccess().hasMediaPermission
                    if (configuration.autoScanEnabled && allowed) scanLocalMusic(configuration)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    reportException(error)
                }
            }
        }

        fun select(playlistId: String?) {
            savedStateHandle[LosslessRoutes.PLAYLIST] = playlistId
        }

        private fun songsOf(playlistId: String?): Flow<List<Song>> =
            if (playlistId == null) {
                database.losslessCandidateSongs()
            } else {
                database.playlistSongs(playlistId).map { list -> list.map { it.song }.distinctBy { it.id } }
            }

        private fun compare(
            songs: List<Song>,
            files: List<Song>,
        ): LosslessStatus {
            val byId = files.associateBy { it.id }
            val index = LosslessMatching.Index(files.map { it.toLocalFile() })
            val compared =
                songs
                    .filter { !it.song.isPodcast && !it.id.isOtherSourceMediaId() }
                    .map { song ->
                        // A playlist can contain the imported file itself.
                        val match =
                            byId[song.id]?.toLocalFile()?.let { own ->
                                LosslessMatching.Match(if (own.lossless) LosslessMatching.State.LOSSLESS else LosslessMatching.State.LOSSY, own.id)
                            } ?: index.match(
                                LosslessMatching.Wanted(
                                    title = song.song.title,
                                    artists = song.artists.map { it.name },
                                    durationSeconds = song.song.duration,
                                    isVideo = song.song.isMusicVideo,
                                ),
                            )
                        LosslessSong(song, match.state, match.fileId?.let(byId::get))
                    }
            return LosslessStatus(compared, hasLocalFiles = files.isNotEmpty())
        }

        private fun Song.toLocalFile() =
            LosslessMatching.LocalFile(
                id = id,
                title = song.title,
                artists = artists.map { it.name },
                durationSeconds = song.duration,
                lossless =
                    format?.let { LosslessMatching.isLossless(it.mimeType, it.contentLength, song.duration) } == true,
            )
    }
