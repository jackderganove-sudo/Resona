/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.similar

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.resona.TopAppBar
import moe.rukamori.archivetune.resona.sources.isOtherSourceMediaId
import moe.rukamori.archivetune.ui.component.IconButton
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.component.YouTubeListItem
import moe.rukamori.archivetune.ui.component.shimmer.ListItemPlaceHolder
import moe.rukamori.archivetune.ui.component.shimmer.ShimmerHost
import moe.rukamori.archivetune.ui.menu.YouTubeSongMenu
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.utils.isLocalMediaId
import timber.log.Timber

/**
 * "Ähnlich wie dieser Song" (as on the iPad's "Similar to this song"): a browsable list
 * of songs like one song, opened from the song menus and the player menu. Tapping a song
 * plays the list from there; the seed itself is left out.
 */
object SimilarSongsRoutes {
    const val ROUTE = "similar_songs/{videoId}?title={title}"

    fun route(videoId: String, title: String) = "similar_songs/${Uri.encode(videoId)}?title=${Uri.encode(title)}"

    /** Only YouTube songs have related songs; local files and Mixcloud/SoundCloud items do not. */
    fun supports(mediaId: String?): Boolean =
        !mediaId.isNullOrBlank() && !mediaId.isLocalMediaId() && !mediaId.isOtherSourceMediaId()
}

fun NavController.navigateToSimilarSongs(videoId: String, title: String) {
    if (!SimilarSongsRoutes.supports(videoId)) return
    navigate(SimilarSongsRoutes.route(videoId, title))
}

object SimilarSongs {
    private const val MAX_SONGS = 50

    /**
     * YouTube Music's "Related" tab of the song first (what the iPad and the web app call
     * "similar"), topped up with the song's radio when the tab is short or missing.
     */
    suspend fun load(videoId: String): Result<List<SongItem>> =
        withContext(Dispatchers.IO) {
            try {
                val next = YouTube.next(WatchEndpoint(videoId = videoId, playlistId = "RDAMVM$videoId")).getOrThrow()
                val related =
                    next.relatedEndpoint
                        ?.let { endpoint -> YouTube.related(endpoint).getOrNull()?.songs }
                        .orEmpty()
                val songs =
                    (related + next.items)
                        .filter { it.id != videoId }
                        .distinctBy { it.id }
                        .take(MAX_SONGS)
                Result.success(songs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Similar songs for $videoId failed")
                Result.failure(e)
            }
        }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SimilarSongsScreen(
    videoId: String,
    seedTitle: String,
    navController: NavController,
) {
    val hazeState = rememberHazeState()
    val menuState = LocalMenuState.current
    val playerConnection = LocalPlayerConnection.current ?: return
    val isPlaying by playerConnection.isPlaying.collectAsStateWithLifecycle()
    val mediaMetadata by playerConnection.mediaMetadata.collectAsStateWithLifecycle()
    var attempt by rememberSaveable { mutableIntStateOf(0) }

    val result by produceState<Result<List<SongItem>>?>(initialValue = null, videoId, attempt) {
        value = null
        value = SimilarSongs.load(videoId)
    }
    val title = stringResource(R.string.resona_similar_title, seedTitle)
    val songs = result?.getOrNull().orEmpty()

    fun play(startIndex: Int, shuffled: Boolean = false) {
        val list = if (shuffled) songs.shuffled() else songs
        playerConnection.playQueue(
            ListQueue(title = title, items = list.map { it.toMediaItem() }, startIndex = startIndex),
        )
    }

    when {
        result == null ->
            ShimmerHost(modifier = Modifier.windowInsetsPadding(LocalPlayerAwareWindowInsets.current)) {
                repeat(8) { ListItemPlaceHolder() }
            }

        songs.isEmpty() ->
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(LocalPlayerAwareWindowInsets.current)
                        .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(painterResource(R.drawable.radio), contentDescription = null)
                Text(
                    text =
                        stringResource(
                            if (result?.isFailure == true) R.string.resona_similar_failed else R.string.resona_similar_empty,
                        ),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 12.dp),
                )
                TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.retry)) }
            }

        else ->
            LazyColumn(
                modifier = Modifier.hazeSource(hazeState),
                contentPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues(),
            ) {
                items(items = songs, key = { "similar_${it.id}" }) { song ->
                    YouTubeListItem(
                        item = song,
                        isActive = mediaMetadata?.id == song.id,
                        isPlaying = isPlaying,
                        trailingContent = {
                            IconButton(
                                onClick = {
                                    menuState.show {
                                        YouTubeSongMenu(
                                            song = song,
                                            navController = navController,
                                            onDismiss = menuState::dismiss,
                                        )
                                    }
                                },
                                onLongClick = {},
                            ) {
                                Icon(painterResource(R.drawable.more_vert), contentDescription = null)
                            }
                        },
                        modifier =
                            Modifier.clickable {
                                if (song.id == mediaMetadata?.id) {
                                    playerConnection.player.togglePlayPause()
                                } else {
                                    play(songs.indexOfFirst { it.id == song.id }.coerceAtLeast(0))
                                }
                            },
                    )
                }
            }
    }

    TopAppBar(
        hazeState = hazeState,
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            IconButton(onClick = navController::navigateUp, onLongClick = navController::backToMain) {
                Icon(painterResource(R.drawable.arrow_back), contentDescription = null)
            }
        },
        actions = {
            if (songs.isNotEmpty()) {
                IconButton(onClick = { play(0) }, onLongClick = {}) {
                    Icon(painterResource(R.drawable.play), contentDescription = stringResource(R.string.play))
                }
                IconButton(onClick = { play(0, shuffled = true) }, onLongClick = {}) {
                    Icon(painterResource(R.drawable.shuffle), contentDescription = stringResource(R.string.shuffle))
                }
            }
        },
    )
}
