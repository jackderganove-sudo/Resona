/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.similar

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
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
import moe.rukamori.archivetune.resona.liquid.LocalResonaSheetGlass
import moe.rukamori.archivetune.resona.liquid.ResonaGlassPage
import moe.rukamori.archivetune.resona.liquid.ResonaSheetGlass
import moe.rukamori.archivetune.resona.liquid.resonaPageGlass
import moe.rukamori.archivetune.resona.liquid.resonaSheetGlass
import moe.rukamori.archivetune.resona.sources.ResonaSources
import moe.rukamori.archivetune.resona.sources.SourceItemRow
import moe.rukamori.archivetune.resona.sources.isOtherSourceMediaId
import moe.rukamori.archivetune.resona.sources.mediaSource
import moe.rukamori.archivetune.resona.sources.sourceListQueue
import moe.rukamori.archivetune.sources.ItemKind
import moe.rukamori.archivetune.sources.SourceItem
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

    /**
     * YouTube songs (related tab + radio) and Mixcloud/SoundCloud items (the source's own
     * related mixes/tracks, as its radio uses); local files have nothing to compare with.
     */
    fun supports(mediaId: String?): Boolean = !mediaId.isNullOrBlank() && !mediaId.isLocalMediaId()
}

fun NavController.navigateToSimilarSongs(videoId: String, title: String) {
    if (!SimilarSongsRoutes.supports(videoId)) return
    navigate(SimilarSongsRoutes.route(videoId, title))
}

/** Either YouTube songs or Mixcloud/SoundCloud items, depending on the seed's source. */
data class SimilarList(
    val songs: List<SongItem> = emptyList(),
    val sourceItems: List<SourceItem> = emptyList(),
) {
    val isEmpty: Boolean get() = songs.isEmpty() && sourceItems.isEmpty()
}

object SimilarSongs {
    private const val MAX_SONGS = 50
    private const val MAX_SOURCE_ITEMS = 30

    suspend fun loadAny(mediaId: String): Result<SimilarList> =
        if (mediaId.isOtherSourceMediaId()) {
            loadSource(mediaId).map { SimilarList(sourceItems = it) }
        } else {
            load(mediaId).map { SimilarList(songs = it) }
        }

    /** Mixcloud: popular mixes of the mix's tags; SoundCloud: related tracks without Go+ previews. */
    suspend fun loadSource(mediaId: String): Result<List<SourceItem>> =
        withContext(Dispatchers.IO) {
            try {
                val items =
                    ResonaSources
                        .sourceFor(mediaId.mediaSource())
                        .related(ResonaSources.keyOf(mediaId), limit = MAX_SOURCE_ITEMS)
                        .filter { (it.kind == ItemKind.MIX || it.kind == ItemKind.TRACK) && ResonaSources.mediaIdFor(it) != mediaId }
                        .distinctBy { it.key }
                Result.success(items)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Similar items for $mediaId failed")
                Result.failure(e)
            }
        }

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

    val result by produceState<Result<SimilarList>?>(initialValue = null, videoId, attempt) {
        value = null
        value = SimilarSongs.loadAny(videoId)
    }
    val title = stringResource(R.string.resona_similar_title, seedTitle)
    val similar = result?.getOrNull() ?: SimilarList()
    val songs = similar.songs
    val sourceItems = similar.sourceItems

    fun play(startIndex: Int, shuffled: Boolean = false) {
        if (sourceItems.isNotEmpty()) {
            val list = if (shuffled) sourceItems.shuffled() else sourceItems
            playerConnection.playQueue(sourceListQueue(list, startIndex, title))
            return
        }
        val list = if (shuffled) songs.shuffled() else songs
        playerConnection.playQueue(
            ListQueue(title = title, items = list.map { it.toMediaItem() }, startIndex = startIndex),
        )
    }

    // Resona: the queue's look; the page brings its own blurred cover as background.
    val pageGlass = resonaPageGlass()
    ResonaGlassPage(artworkUrl = mediaMetadata?.thumbnailUrl, contentModifier = Modifier.hazeSource(hazeState), overlay = {
        TopAppBar(
            hazeState = hazeState,
            colors =
                TopAppBarDefaults.topAppBarColors(
                    containerColor = if (pageGlass) Color.Transparent else MaterialTheme.colorScheme.surface,
                ),
            title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = {
                IconButton(onClick = navController::navigateUp, onLongClick = navController::backToMain) {
                    Icon(painterResource(R.drawable.arrow_back), contentDescription = null)
                }
            },
            actions = {
                if (!similar.isEmpty) {
                    IconButton(onClick = { play(0) }, onLongClick = {}) {
                        Icon(painterResource(R.drawable.play), contentDescription = stringResource(R.string.play))
                    }
                    IconButton(onClick = { play(0, shuffled = true) }, onLongClick = {}) {
                        Icon(painterResource(R.drawable.shuffle), contentDescription = stringResource(R.string.shuffle))
                    }
                }
            },
        )
    }) {
        val glass = LocalResonaSheetGlass.current
        val insets = LocalPlayerAwareWindowInsets.current.asPaddingValues()
        // On glass the bar is clear like the queue's header, so the list ends below it.
        val top = if (glass) insets.calculateTopPadding() else 0.dp
        when {
            result == null ->
                ShimmerHost(modifier = Modifier.windowInsetsPadding(LocalPlayerAwareWindowInsets.current)) {
                    repeat(8) { ListItemPlaceHolder() }
                }

            similar.isEmpty ->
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
                    modifier = Modifier.padding(top = top).clipToBounds(),
                    contentPadding =
                        PaddingValues(
                            top = insets.calculateTopPadding() - top,
                            bottom = insets.calculateBottomPadding(),
                            start = insets.calculateStartPadding(LocalLayoutDirection.current),
                            end = insets.calculateEndPadding(LocalLayoutDirection.current),
                        ),
                    verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
                ) {
                    itemsIndexed(items = sourceItems, key = { _, it -> "similar_src_${it.source}_${it.key}" }) { index, item ->
                        val id = ResonaSources.mediaIdFor(item)
                        SimilarRow(index = index, count = sourceItems.size, current = id == mediaMetadata?.id) {
                            SourceItemRow(item) {
                                if (id == mediaMetadata?.id) {
                                    playerConnection.player.togglePlayPause()
                                } else {
                                    play(index)
                                }
                            }
                        }
                    }
                    itemsIndexed(items = songs, key = { _, it -> "similar_${it.id}" }) { index, song ->
                        SimilarRow(index = index, count = songs.size, current = mediaMetadata?.id == song.id) {
                            YouTubeListItem(
                                item = song,
                                isActive = mediaMetadata?.id == song.id,
                                isPlaying = isPlaying,
                                // The row itself carries the highlight.
                                showActiveContainer = !glass,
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
                                            play(index)
                                        }
                                    },
                            )
                        }
                    }
                }
        }
    }
}

/** A row like the queue's: see-through, the playing song as a glass surface in its highlight colour. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SimilarRow(index: Int, count: Int, current: Boolean, content: @Composable () -> Unit) {
    if (!LocalResonaSheetGlass.current) {
        content()
        return
    }
    val shape = ListItemDefaults.segmentedShapes(index = index, count = count).shape
    val colors = MaterialTheme.colorScheme
    val surface =
        if (current) {
            Modifier.resonaSheetGlass(shape, colors.secondaryContainer.copy(alpha = ResonaSheetGlass.CURRENT_OPACITY))
        } else {
            Modifier.background(colors.surfaceContainerLow, shape)
        }
    Box(Modifier.padding(horizontal = 12.dp).then(surface).clip(shape)) { content() }
}
