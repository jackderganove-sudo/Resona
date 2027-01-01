/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.dropfeed

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalAnimationsDisabled
import moe.rukamori.archivetune.LocalDatabase
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.canvas.CanvasPlaybackRequest
import moe.rukamori.archivetune.canvas.CanvasVideo
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.playback.PlayerConnection
import moe.rukamori.archivetune.resona.livelyrics.LiveLine
import moe.rukamori.archivetune.resona.livelyrics.ResonaLiveLyrics
import moe.rukamori.archivetune.ui.player.CanvasArtworkPlayer
import moe.rukamori.archivetune.ui.utils.resize
import moe.rukamori.archivetune.viewmodels.CanvasPlaybackState
import moe.rukamori.archivetune.viewmodels.CanvasPlaybackViewModel
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sign

private val LikeColor = Color(0xFFFF4D6D)
private val LessColor = Color(0xFF8E9AAF)

/** So much of the width counts as a decision, or a quick flick. */
private const val SWIPE_SHARE = 0.28f
private val FlickPerSecond = 900.dp

/** A shorter flick is more likely a slip than a decision. */
private val MinFlickDistance = 48.dp

/** One full-screen card. Only the active one plays its canvas and shows lyrics. */
@Composable
internal fun DropFeedCardPage(
    song: MediaMetadata,
    isActive: Boolean,
    isDisliked: Boolean,
    showHint: Boolean,
    connection: PlayerConnection,
    onLike: () -> Unit,
    onUnlike: () -> Unit,
    onDislike: () -> Unit,
    onTakeBackDislike: () -> Unit,
    onFromStart: () -> Unit,
    onMenu: () -> Unit,
    goToNext: suspend () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val withoutAnimation = LocalAnimationsDisabled.current
    val database = LocalDatabase.current
    val isLiked by remember(song.id) { database.song(song.id).map { it?.song?.liked == true } }
        .collectAsStateWithLifecycle(initialValue = false)
    val isPlaying by connection.isPlaying.collectAsStateWithLifecycle()
    val playbackState by connection.playbackState.collectAsStateWithLifecycle()
    val error by connection.error.collectAsStateWithLifecycle()
    val canvas = if (isActive) rememberFeedCanvas(song) else null
    val verticalCanvas = canvas?.takeIf { it.animatedVertical != null || it.videoUrlVertical != null }

    val offset = remember { Animatable(0f) }
    var leaving by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val widthPx = constraints.maxWidth.toFloat()
        val isWide = maxWidth > maxHeight
        val flickPx = with(LocalDensity.current) { FlickPerSecond.toPx() }
        val minFlickDistancePx = with(LocalDensity.current) { MinFlickDistance.toPx() }

        fun decide(
            like: Boolean,
            velocity: Float = 0f,
        ) {
            if (leaving) return
            leaving = true
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            if (like) onLike() else onDislike()
            scope.launch {
                try {
                    val target = if (like) widthPx * 1.25f else -widthPx * 1.25f
                    if (withoutAnimation) offset.snapTo(target) else offset.animateTo(target, tween(220), velocity)
                    goToNext()
                } finally {
                    leaving = false
                }
                offset.snapTo(0f)
            }
        }

        val dragState =
            rememberDraggableState { delta ->
                if (!leaving) scope.launch { offset.snapTo(offset.value + delta) }
            }
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .draggable(
                        state = dragState,
                        orientation = Orientation.Horizontal,
                        enabled = isActive,
                        onDragStopped = { velocity ->
                            val value = offset.value
                            val flick =
                                abs(velocity) > flickPx && sign(velocity) == sign(value) && abs(value) > minFlickDistancePx
                            if (abs(value) > widthPx * SWIPE_SHARE || flick) {
                                decide(like = value > 0, velocity = velocity)
                            } else if (!leaving) {
                                scope.launch { offset.animateTo(0f, spring()) }
                            }
                        },
                    ).graphicsLayer {
                        translationX = offset.value
                        rotationZ = offset.value / widthPx * 9f
                        if (offset.value != 0f) {
                            shape = RoundedCornerShape(28.dp)
                            clip = true
                        }
                    }.background(Color(0xFF15151A)),
        ) {
            Backdrop(song, verticalCanvas, isPlaying)
            // Under the buttons, so that a tap anywhere else pauses.
            Box(
                Modifier.fillMaxSize().clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = isActive,
                    role = Role.Button,
                    onClickLabel = stringResource(if (isPlaying) R.string.resona_drop_feed_pause else R.string.play),
                    onClick = { connection.player.togglePlayPause() },
                ),
            )
            val cover: @Composable (Modifier) -> Unit = { modifier ->
                if (verticalCanvas == null) Cover(song, canvas, isPlaying, modifier)
            }
            val details: @Composable (Modifier) -> Unit = { modifier ->
                CardDetails(
                    song = song,
                    isActive = isActive,
                    isLiked = isLiked,
                    isDisliked = isDisliked,
                    showHint = showHint,
                    errorText = if (isActive && error != null) stringResource(R.string.resona_drop_feed_song_failed) else null,
                    connection = connection,
                    onLikeClick = { if (isLiked) onUnlike() else onLike() },
                    onLessClick = { if (isDisliked) onTakeBackDislike() else decide(like = false) },
                    onFromStart = onFromStart,
                    onMenu = onMenu,
                    modifier = modifier,
                )
            }
            val content =
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .windowInsetsPadding(
                        LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                    ).padding(start = 24.dp, end = 24.dp, top = 56.dp, bottom = 16.dp)
            if (isWide) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(32.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = content,
                ) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { cover(Modifier) }
                    details(Modifier.weight(1f))
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = content) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { cover(Modifier) }
                    details(Modifier.padding(top = 16.dp).widthIn(max = 560.dp))
                }
            }
            if (isActive && error == null) {
                PlaybackSign(
                    isWaiting = playbackState == Player.STATE_BUFFERING,
                    isPaused = !isPlaying && playbackState == Player.STATE_READY,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            DecisionSign(R.drawable.favorite, LikeColor, Modifier.align(Alignment.Center)) { offset.value / (widthPx * SWIPE_SHARE) }
            DecisionSign(R.drawable.close, LessColor, Modifier.align(Alignment.Center)) { -offset.value / (widthPx * SWIPE_SHARE) }
        }
    }
}

/** The tall canvas if there is one, else the blurred cover. Dark at the bottom for the text. */
@Composable
private fun Backdrop(
    song: MediaMetadata,
    canvas: CanvasVideo?,
    isPlaying: Boolean,
) {
    val context = LocalContext.current
    AsyncImage(
        // A tiny picture is soft by itself, also on Android 11 and older where blur does nothing.
        model = remember(song.thumbnailUrl) { ImageRequest.Builder(context).data(song.thumbnailUrl?.resize(60, 60)).size(60).build() },
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize().blur(40.dp),
    )
    if (canvas != null) {
        CanvasArtworkPlayer(
            source = canvas.source,
            primaryUrl = canvas.animatedVertical,
            fallbackUrl = canvas.videoUrlVertical,
            isPlaying = isPlaying,
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
            modifier = Modifier.fillMaxSize(),
        )
    }
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(
                0f to Color.Black.copy(alpha = 0.55f),
                0.2f to Color.Black.copy(alpha = 0.2f),
                0.5f to Color.Black.copy(alpha = 0.3f),
                1f to Color.Black.copy(alpha = 0.85f),
            ),
        ),
    )
}

@Composable
private fun Cover(
    song: MediaMetadata,
    canvas: CanvasVideo?,
    isPlaying: Boolean,
    modifier: Modifier,
) {
    Box(modifier.widthIn(max = 420.dp).aspectRatio(1f).clip(RoundedCornerShape(24.dp))) {
        AsyncImage(
            model = song.thumbnailUrl?.resize(1080, 1080),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (canvas != null) {
            CanvasArtworkPlayer(
                source = canvas.source,
                primaryUrl = canvas.animated,
                fallbackUrl = canvas.videoUrl,
                isPlaying = isPlaying,
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** The tall canvas of the song, else the square one; null when there is none or canvas is off. */
@Composable
private fun rememberFeedCanvas(song: MediaMetadata): CanvasVideo? {
    val tall: CanvasPlaybackViewModel = hiltViewModel(key = "drop_feed_tall")
    val square: CanvasPlaybackViewModel = hiltViewModel(key = "drop_feed_square")
    val tallState by tall.state.collectAsStateWithLifecycle()
    val squareState by square.state.collectAsStateWithLifecycle()
    val request =
        remember(song.id) {
            val country = Locale.getDefault().country
            CanvasPlaybackRequest(
                mediaId = song.id,
                title = song.title,
                artist = song.artists.firstOrNull()?.name.orEmpty(),
                storefront = if (country.length == 2) country.lowercase(Locale.ROOT) else "us",
                requireVertical = true,
            )
        }
    val squareRequest = remember(request) { request.copy(requireVertical = false) }
    var askedFor by remember { mutableStateOf<CanvasPlaybackRequest?>(null) }
    LaunchedEffect(request) {
        square.setRequest(null)
        tall.setRequest(request)
        // The state still belongs to the song before until it starts loading.
        delay(CANVAS_SETTLE_MS)
        askedFor = request
    }
    val noTall = askedFor == request && (tallState is CanvasPlaybackState.Empty || tallState is CanvasPlaybackState.Error)
    LaunchedEffect(noTall, squareRequest) { if (noTall) square.setRequest(squareRequest) }
    return (tallState as? CanvasPlaybackState.Success)?.takeIf { it.request == request }?.video
        ?: (squareState as? CanvasPlaybackState.Success)?.takeIf { it.request == squareRequest }?.video
}

@Composable
private fun CardDetails(
    song: MediaMetadata,
    isActive: Boolean,
    isLiked: Boolean,
    isDisliked: Boolean,
    showHint: Boolean,
    errorText: String?,
    connection: PlayerConnection,
    onLikeClick: () -> Unit,
    onLessClick: () -> Unit,
    onFromStart: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().heightIn(min = 92.dp), contentAlignment = Alignment.BottomStart) {
            if (errorText != null) {
                Text(errorText, style = MaterialTheme.typography.bodyLarge)
            } else if (isActive) {
                FeedLyrics(song.id)
            }
        }
        if (showHint) {
            Text(
                stringResource(R.string.resona_drop_feed_hint),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.background(Color.White.copy(alpha = 0.16f), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    song.title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    song.artists.joinToString { it.name },
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            RoundButton(R.drawable.more_vert, stringResource(R.string.more_options), onMenu, size = 48.dp, filled = false)
        }
        SongProgress(connection, isActive)
        Row(horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth()) {
            RoundButton(
                icon = if (isDisliked) R.drawable.resona_undo else R.drawable.close,
                label = stringResource(if (isDisliked) R.string.resona_drop_feed_take_back else R.string.resona_less_like_this),
                onClick = onLessClick,
                enabled = isActive,
            )
            RoundButton(R.drawable.replay, stringResource(R.string.resona_drop_feed_from_start), onFromStart, enabled = isActive)
            RoundButton(
                icon = if (isLiked) R.drawable.favorite else R.drawable.favorite_border,
                label = stringResource(if (isLiked) R.string.action_remove_like else R.string.action_like),
                onClick = onLikeClick,
                tint = if (isLiked) LikeColor else Color.White,
                enabled = isActive,
            )
        }
    }
}

/** The line being sung, word by word, and the next one. Empty without synced lyrics. */
@Composable
private fun FeedLyrics(songId: String) {
    val live by ResonaLiveLyrics.state.collectAsStateWithLifecycle()
    val state = live?.takeIf { it.songId == songId } ?: return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AnimatedContent(
            targetState = state.line,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
            label = "dropFeedLine",
        ) { line ->
            if (line != null) {
                Text(
                    sungText(line, if (line == state.line) state.wordIndex else line.words.lastIndex),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (state.nextText.isNotEmpty()) {
            Text(
                state.nextText,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White.copy(alpha = 0.5f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun sungText(
    line: LiveLine,
    wordIndex: Int,
) = buildAnnotatedString {
    if (line.words.isEmpty()) {
        append(line.text)
        return@buildAnnotatedString
    }
    line.words.forEachIndexed { index, word ->
        withStyle(SpanStyle(color = Color.White.copy(alpha = if (index <= wordIndex) 1f else 0.5f))) { append(word.text) }
    }
}

@Composable
private fun SongProgress(
    connection: PlayerConnection,
    isActive: Boolean,
) {
    val progress by produceState(0f, connection, isActive) {
        while (isActive) {
            val duration = connection.player.duration
            value = if (duration > 0) (connection.player.currentPosition.toFloat() / duration).coerceIn(0f, 1f) else 0f
            delay(PROGRESS_STEP_MS)
        }
    }
    LinearProgressIndicator(
        progress = { progress },
        color = Color.White,
        trackColor = Color.White.copy(alpha = 0.25f),
        drawStopIndicator = {},
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
    )
}

@Composable
private fun RoundButton(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    tint: Color = Color.White,
    size: Dp = 60.dp,
    filled: Boolean = true,
    enabled: Boolean = true,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(if (filled) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Icon(painterResource(icon), contentDescription = label, tint = tint, modifier = Modifier.size(28.dp))
    }
}

@Composable
private fun PlaybackSign(
    isWaiting: Boolean,
    isPaused: Boolean,
    modifier: Modifier,
) {
    // Short loading is normal at the start of a card and needs no sign.
    var waitedLong by remember { mutableStateOf(false) }
    LaunchedEffect(isWaiting) {
        waitedLong = false
        if (isWaiting) {
            delay(WAITING_SIGN_AFTER_MS)
            waitedLong = true
        }
    }
    when {
        waitedLong -> CircularProgressIndicator(color = Color.White, modifier = modifier)
        isPaused ->
            Box(modifier.size(84.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.play), contentDescription = null, tint = Color.White, modifier = Modifier.size(44.dp))
            }
    }
}

/** Grows while the card is dragged; [strength] 1 = letting go decides. */
@Composable
private fun DecisionSign(
    @DrawableRes icon: Int,
    color: Color,
    modifier: Modifier,
    strength: () -> Float,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            modifier
                .graphicsLayer {
                    val value = strength().coerceIn(0f, 1f)
                    alpha = value
                    scaleX = 0.6f + 0.4f * value
                    scaleY = 0.6f + 0.4f * value
                }.size(120.dp)
                .background(color, CircleShape),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = Color.White, modifier = Modifier.size(64.dp))
    }
}

private const val CANVAS_SETTLE_MS = 50L
private const val PROGRESS_STEP_MS = 300L
private const val WAITING_SIGN_AFTER_MS = 500L
