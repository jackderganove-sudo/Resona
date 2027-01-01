/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */
package moe.rukamori.archivetune.resona.artistmap

import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalAnimationsDisabled
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.playback.queues.YouTubeQueue
import moe.rukamori.archivetune.resona.Scaffold
import moe.rukamori.archivetune.resona.TopAppBar
import moe.rukamori.archivetune.ui.component.IconButton
import moe.rukamori.archivetune.ui.component.ImmersiveDetailColors
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.ui.utils.navigateToArtist
import moe.rukamori.archivetune.ui.utils.resize

const val ARTIST_MAP_ID = "id"
const val ARTIST_MAP_NAME = "name"

/** The page; without an artist it starts with the user's own. */
const val ARTIST_MAP_ROUTE = "artist_map?$ARTIST_MAP_ID={$ARTIST_MAP_ID}&$ARTIST_MAP_NAME={$ARTIST_MAP_NAME}"

/** What the main menu opens. */
const val OWN_ARTIST_MAP = "artist_map"

fun artistMapRoute(
    artistId: String,
    name: String,
) = "$OWN_ARTIST_MAP?$ARTIST_MAP_ID=${Uri.encode(artistId)}&$ARTIST_MAP_NAME=${Uri.encode(name)}"

private val BubbleSize = 64.dp
private val NodeWidth = 100.dp

/** A map of similar artists: a tap on one brings up the artists around them, as far as the user likes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtistMapScreen(
    navController: NavController,
    viewModel: ArtistMapViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val playerConnection = LocalPlayerConnection.current
    var showAll by remember { mutableIntStateOf(0) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.resona_artist_map_title)) },
                navigationIcon = {
                    IconButton(onClick = navController::navigateUp, onLongClick = navController::backToMain) {
                        Icon(painterResource(R.drawable.arrow_back), contentDescription = stringResource(R.string.back_button_desc))
                    }
                },
                actions = {
                    IconButton(onClick = { showAll++ }, onLongClick = {}) {
                        Icon(painterResource(R.drawable.resona_show_all), stringResource(R.string.resona_artist_map_show_all))
                    }
                    IconButton(onClick = viewModel::restart, onLongClick = {}) {
                        Icon(painterResource(R.drawable.replay), stringResource(R.string.resona_artist_map_restart))
                    }
                },
            )
        },
    ) { inner ->
        ArtistMapContent(
            state = state,
            camera = viewModel.camera,
            topPadding = inner.calculateTopPadding(),
            showAllRequests = showAll,
            onOpen = viewModel::open,
            onShowArtist = { navController.navigateToArtist(it) },
            onPlay = playerConnection?.let { connection -> { radio -> connection.playQueue(YouTubeQueue(radio)) } },
        )
    }
}

@Composable
internal fun ArtistMapContent(
    state: ArtistMapState,
    camera: ArtistMapCamera,
    topPadding: Dp,
    showAllRequests: Int,
    onOpen: (String) -> Unit,
    onShowArtist: (String) -> Unit,
    onPlay: ((WatchEndpoint) -> Unit)?,
) {
    val map = state.map
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val motion = remember { ArtistMapMotion(map) }
    val bounds = remember(map) { map.bounds() }
    val currentBounds by rememberUpdatedState(bounds)
    var size by remember { mutableStateOf(IntSize.Zero) }
    var cardHeight by remember { mutableIntStateOf(0) }
    var flight by remember { mutableStateOf<Job?>(null) }

    fun fly(move: suspend () -> Unit) {
        flight?.cancel()
        flight = scope.launch { move() }
    }

    LaunchedEffect(size, cardHeight, topPadding, density) {
        val top = with(density) { topPadding.toPx() }
        val bottom = (size.height - cardHeight).toFloat()
        if (size.width > 0 && bottom > top) camera.measure(Rect(0f, top, size.width.toFloat(), bottom), density.density)
    }
    val animated = !LocalAnimationsDisabled.current
    SideEffect { camera.animated = animated }
    LaunchedEffect(map) { motion.moveTo(map, animated) }
    LaunchedEffect(map, camera.isReady) {
        if (camera.followsMap && map.nodes.isNotEmpty()) fly { camera.showAll(bounds) }
    }
    LaunchedEffect(showAllRequests) {
        if (showAllRequests > 0) {
            camera.followsMap = true
            fly { camera.showAll(currentBounds) }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { size = it },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(camera) {
                    detectTransformGestures { fingers, pan, zoom, _ ->
                        flight?.cancel()
                        camera.followsMap = false
                        camera.transform(fingers, pan, zoom, currentBounds)
                    }
                },
        ) {
            if (camera.isReady) {
                MapLinks(state, camera, motion)
                map.nodes.values.forEach { node ->
                    key(node.id) {
                        MapBubble(
                            node = node,
                            isSelected = node.id == state.selected,
                            isOwn = node.id in state.own,
                            isLoading = node.id in state.loading,
                            camera = camera,
                            motion = motion,
                            onClick = {
                                camera.followsMap = false
                                fly { camera.glideTo(Offset(node.x, node.y), maxOf(camera.zoom, READING_ZOOM)) }
                                onOpen(node.id)
                            },
                        )
                    }
                }
            }
        }
        if (state.started && map.nodes.isEmpty()) {
            Text(
                stringResource(R.string.resona_artist_map_empty),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).widthIn(max = 420.dp).padding(32.dp),
            )
        } else {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .onSizeChanged { cardHeight = it.height }
                        .windowInsetsPadding(
                            LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                        ).padding(12.dp),
            ) {
                SelectedArtist(state, onShowArtist, onPlay)
            }
        }
    }
}

/** The lines. They follow the gliding bubbles, and those of the selected artist stand out. */
@Composable
private fun MapLinks(
    state: ArtistMapState,
    camera: ArtistMapCamera,
    motion: ArtistMapMotion,
) {
    val plain = MaterialTheme.colorScheme.outline
    val strong = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize()) {
        state.map.links.forEach { link ->
            val a = state.map.nodes[link.a] ?: return@forEach
            val b = state.map.nodes[link.b] ?: return@forEach
            val highlighted = link.a == state.selected || link.b == state.selected
            drawLine(
                color = if (highlighted) strong else plain,
                start = camera.toScreen(motion.place(a)),
                end = camera.toScreen(motion.place(b)),
                strokeWidth = (if (highlighted) 2.5.dp else 1.5.dp).toPx() * camera.bubbleScale,
                alpha = minOf(motion.presence(a), motion.presence(b)) * if (highlighted) 0.8f else 0.4f,
            )
        }
    }
}

@Composable
private fun MapBubble(
    node: MapNode,
    isSelected: Boolean,
    isOwn: Boolean,
    isLoading: Boolean,
    camera: ArtistMapCamera,
    motion: ArtistMapMotion,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val ownLabel = stringResource(R.string.resona_artist_map_own)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier =
            Modifier
                // Position, zoom and growth only move the layer, nothing is measured again.
                .graphicsLayer {
                    val place = camera.toScreen(motion.place(node))
                    val presence = motion.presence(node)
                    val scale = camera.bubbleScale * (0.3f + 0.7f * presence) * if (isSelected) 1.15f else 1f
                    val middle = BubbleSize.toPx() / 2
                    transformOrigin = TransformOrigin(0.5f, middle / this.size.height.coerceAtLeast(1f))
                    translationX = place.x - this.size.width / 2
                    translationY = place.y - middle
                    scaleX = scale
                    scaleY = scale
                    alpha = presence
                }.width(NodeWidth),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier
                    .size(BubbleSize)
                    .clip(CircleShape)
                    .background(colors.surfaceContainerHighest)
                    .clickable(role = Role.Button, onClick = onClick)
                    .semantics {
                        contentDescription = if (isOwn) "${node.artist.name}, $ownLabel" else node.artist.name
                        selected = isSelected
                    },
        ) {
            ArtistPicture(node.artist, Modifier.fillMaxSize())
            Box(
                Modifier
                    .fillMaxSize()
                    .border(
                        width = if (isSelected) 4.dp else if (isOwn) 3.dp else 1.dp,
                        color = if (isSelected) colors.primary else if (isOwn) colors.tertiary else colors.outlineVariant,
                        shape = CircleShape,
                    ),
            )
            if (isLoading) CircularProgressIndicator(Modifier.size(BubbleSize - 10.dp), color = colors.primary)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            node.artist.name,
            style =
                MaterialTheme.typography.labelMedium.copy(
                    // Keeps the name readable where a line runs behind it.
                    shadow = Shadow(colors.background, blurRadius = 8f),
                ),
            fontWeight = if (isSelected || isOwn) FontWeight.Bold else FontWeight.Medium,
            color = colors.onBackground,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier.graphicsLayer {
                    // From far away only the user's own artists and the selected one keep their names.
                    alpha = if (isSelected || isOwn) 1f else ((camera.zoom - 0.5f) / 0.15f).coerceIn(0f, 1f)
                },
        )
    }
}

/** The picture, or the first letter while there is none. */
@Composable
private fun ArtistPicture(
    artist: MapArtist,
    modifier: Modifier,
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(
            artist.name.take(1).uppercase(),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (artist.thumbnail != null) {
            AsyncImage(
                model = remember(artist.thumbnail) { artist.thumbnail.resize(PICTURE_PX, PICTURE_PX) },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

@Composable
private fun SelectedArtist(
    state: ArtistMapState,
    onShowArtist: (String) -> Unit,
    onPlay: ((WatchEndpoint) -> Unit)?,
) {
    val node = state.selected?.let(state.map.nodes::get)
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
    ) {
        Column(Modifier.animateContentSize().padding(16.dp)) {
            if (node == null) {
                Text(
                    stringResource(R.string.resona_artist_map_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }
            val artist = node.artist
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ArtistPicture(artist, Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest))
                Column(Modifier.weight(1f)) {
                    Text(
                        artist.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val parent = node.parent?.let(state.map.nodes::get)?.artist?.name
                    val detail =
                        when {
                            node.id in state.loading -> stringResource(R.string.resona_artist_map_loading)
                            node.id in state.failed -> stringResource(R.string.resona_artist_map_failed)
                            node.id in state.withoutSimilar -> stringResource(R.string.resona_artist_map_nobody)
                            node.id in state.own -> stringResource(R.string.resona_artist_map_own)
                            parent != null -> stringResource(R.string.resona_artist_map_similar_to, parent)
                            else -> null
                        }
                    if (detail != null) {
                        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            ) {
                if (onPlay != null && artist.radio != null) {
                    Button(onClick = { onPlay(artist.radio) }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.start_radio), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                FilledTonalButton(onClick = { onShowArtist(artist.id) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.view_artist), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** The way from an artist page to the map around that artist. */
@Composable
fun ArtistMapEntry(
    colors: ImmersiveDetailColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Card(
            onClick = onClick,
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = colors.content.copy(alpha = 0.07f), contentColor = colors.content),
            modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.padding(16.dp),
            ) {
                Icon(painterResource(R.drawable.resona_artist_map), contentDescription = null, tint = colors.accent)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.resona_artist_map_title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.resona_artist_map_entry),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.contentVariant,
                    )
                }
            }
        }
    }
}

/** At least this close after a tap, so the names around the artist can be read. */
private const val READING_ZOOM = 0.9f
private const val PICTURE_PX = 240
