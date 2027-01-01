/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.retro

import android.view.HapticFeedbackConstants
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalAnimationsDisabled
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.EnableHapticFeedbackKey
import moe.rukamori.archivetune.constants.HidePlayerThumbnailKey
import moe.rukamori.archivetune.constants.SwipeThumbnailKey
import moe.rukamori.archivetune.ui.player.LocalPlayerArtworkMorph
import moe.rukamori.archivetune.ui.player.playerArtworkMorph
import moe.rukamori.archivetune.ui.player.rememberOfflineArtworkImageRequest
import moe.rukamori.archivetune.ui.player.rememberThumbnailSwapState
import moe.rukamori.archivetune.ui.utils.highRes
import moe.rukamori.archivetune.utils.rememberLowDataModeActive
import moe.rukamori.archivetune.utils.rememberPreference
import kotlin.math.abs

/**
 * What the record player and the cassette need from the player: its position and its way to seek.
 * [scrubMs] is the place the user is dragging to, [visible] is false while something covers the player.
 */
@Stable
class RetroPlayback(
    val positionMs: () -> Long,
    val durationMs: () -> Long,
    val scrubMs: () -> Long?,
    val visible: () -> Boolean,
    val onSeek: (Long) -> Unit,
    val onSeekFinished: () -> Unit,
)

/** Takes the place of the cover in the player. Swiping changes the song and a double tap jumps, as on the cover. */
@Composable
fun RetroPlayerStage(
    style: RetroPlayerStyle,
    playback: RetroPlayback,
    stageSize: Dp,
    onJumped: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val connection = LocalPlayerConnection.current ?: return
    val context = LocalContext.current
    val view = LocalView.current
    val mediaMetadata by connection.mediaMetadata.collectAsState()
    val isPlaying by connection.isPlaying.collectAsState()
    val parameters by connection.playbackParameters.collectAsState()
    val canSkipPrevious by connection.canSkipPrevious.collectAsState()
    val canSkipNext by connection.canSkipNext.collectAsState()
    val swipeEnabled by rememberPreference(SwipeThumbnailKey, true)
    val haptics by rememberPreference(EnableHapticFeedbackKey, true)
    val coverHidden by rememberPreference(HidePlayerThumbnailKey, false)
    val animationsDisabled = LocalAnimationsDisabled.current
    val rightToLeft = LocalLayoutDirection.current == LayoutDirection.Rtl
    val source by rememberUpdatedState(playback)
    val scope = rememberCoroutineScope()

    fun tick(kind: Int) {
        if (haptics) view.performHapticFeedback(kind)
    }

    val clock = remember { RetroClock() }
    var progress by remember { mutableFloatStateOf(0f) }
    var recordAngle by remember { mutableFloatStateOf(0f) }
    val visible = playback.visible()
    val speed = parameters.speed

    LaunchedEffect(visible, isPlaying, speed, animationsDisabled) {
        if (!visible) return@LaunchedEffect
        var lastFrame = 0L
        var lastReport = Long.MIN_VALUE
        var reportAge = 0f
        while (true) {
            // Nothing moves while paused, so look only now and then; same without animations.
            if (animationsDisabled || clock.resting) {
                delay(if (source.scrubMs() != null) 16L else 150L)
                lastFrame = 0L
            }
            withFrameNanos { now ->
                val elapsed = if (lastFrame == 0L) 16f else ((now - lastFrame) / 1_000_000f).coerceIn(0f, 60f)
                lastFrame = now
                val scrub = source.scrubMs()
                val report = scrub ?: source.positionMs()
                if (report != lastReport) {
                    lastReport = report
                    reportAge = 0f
                } else {
                    reportAge += elapsed
                }
                val running = isPlaying && scrub == null
                // The player's position arrives in steps; between them time simply goes on.
                val target = if (running) report + (reportAge.coerceAtMost(400f) * speed).toLong() else report
                if (animationsDisabled) {
                    clock.jumpTo(target)
                } else {
                    clock.advance(elapsed, target, running, speed, turning = isPlaying)
                    recordAngle = clock.recordAngle
                }
                val duration = source.durationMs()
                progress = if (duration > 0L) (clock.positionMs / duration).toFloat().coerceIn(0f, 1f) else 0f
            }
        }
    }

    // Swiping carries the record (or the cassette) away and brings the next one.
    val shift = remember { Animatable(0f) }
    val swipe =
        if (!swipeEnabled || !visible) {
            Modifier
        } else {
            Modifier.pointerInput(rightToLeft) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        scope.launch { shift.snapTo(shift.value + amount) }
                    },
                    onDragCancel = { scope.launch { shift.animateTo(0f) } },
                    onDragEnd = {
                        scope.launch {
                            val moved = shift.value
                            val forward = (moved < 0f) != rightToLeft
                            val allowed = if (forward) canSkipNext else canSkipPrevious
                            if (abs(moved) > size.width * 0.22f && allowed) {
                                val away = if (moved < 0f) -size.width.toFloat() else size.width.toFloat()
                                shift.animateTo(away, tween(150))
                                if (forward) connection.player.seekToNext() else connection.player.seekToPreviousMediaItem()
                                shift.snapTo(-away)
                                shift.animateTo(0f, tween(260))
                            } else {
                                shift.animateTo(0f)
                            }
                        }
                    },
                )
            }
        }
    val jump =
        Modifier.pointerInput(rightToLeft) {
            detectTapGestures(
                onDoubleTap = { at ->
                    tick(HapticFeedbackConstants.CONTEXT_CLICK)
                    val player = connection.player
                    val forward = (at.x > size.width / 2f) != rightToLeft
                    if (forward) {
                        val end = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                        player.seekTo((player.currentPosition + JUMP_MS).coerceAtMost(end))
                    } else {
                        player.seekTo((player.currentPosition - JUMP_MS).coerceAtLeast(0L))
                    }
                    connection.service.forceDiscordSync("thumbnail_double_tap_skip")
                    onJumped(
                        context.getString(
                            if (forward) R.string.seek_forward_dynamic else R.string.seek_backward_dynamic,
                            (JUMP_MS / 1000L).toInt(),
                        ),
                    )
                },
            )
        }

    val lift by animateFloatAsState(
        targetValue = if (isPlaying && playback.scrubMs() == null) 0f else 1f,
        animationSpec = tween(if (animationsDisabled) 0 else 280),
        label = "retroArmLift",
    )
    val colors = MaterialTheme.colorScheme
    val swap =
        rememberThumbnailSwapState(
            videoId = mediaMetadata?.id,
            ytmUrl = mediaMetadata?.thumbnailUrl?.highRes(),
            lowDataMode = rememberLowDataModeActive(),
            isMusicVideo = mediaMetadata?.isMusicVideo ?: false,
        )
    val coverUrl = swap.displayUrl.takeUnless { coverHidden }
    val morph = LocalPlayerArtworkMorph.current

    Box(modifier.then(swipe).then(jump), contentAlignment = Alignment.Center) {
        // The needle lies on the right and the tape runs to the right in every language.
        val stage = Modifier.size(stageSize).graphicsLayer { translationX = shift.value }
        when (style) {
            RetroPlayerStyle.RECORD ->
                Turntable(
                    progress = { progress },
                    recordAngle = { recordAngle },
                    lift = { lift },
                    accent = colors.primary,
                    gestureKey = mediaMetadata?.id,
                    onArmGrab = { tick(HapticFeedbackConstants.CONTEXT_CLICK) },
                    onArmDrag = { share -> source.onSeek((share * source.durationMs()).toLong()) },
                    onArmRelease = {
                        tick(HapticFeedbackConstants.CLOCK_TICK)
                        source.onSeekFinished()
                    },
                    armEnabled = visible && playback.durationMs() > 0L,
                    labelModifier =
                        Modifier.playerArtworkMorph(
                            morph = morph,
                            cornerRadius = stageSize * ToneArm.LABEL_RADIUS,
                            imageUrl = coverUrl,
                            enabled = !coverHidden,
                        ),
                    modifier = stage,
                ) { RetroCover(coverUrl) }

            RetroPlayerStyle.CASSETTE ->
                Cassette(
                    progress = { progress },
                    durationMs = playback.durationMs().coerceAtLeast(1L),
                    title = mediaMetadata?.title.orEmpty(),
                    artist = mediaMetadata?.artists?.joinToString { it.name }.orEmpty(),
                    accent = colors.primary,
                    secondAccent = colors.tertiary,
                    modifier = stage,
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .playerArtworkMorph(
                                morph = morph,
                                cornerRadius = CoverCorner,
                                imageUrl = coverUrl,
                                enabled = !coverHidden,
                            ).clip(RoundedCornerShape(CoverCorner)),
                    ) { RetroCover(coverUrl) }
                }

            RetroPlayerStyle.NONE -> Unit
        }
    }
}

@Composable
private fun RetroCover(url: String?) {
    Crossfade(targetState = url, label = "retroCover") { shown ->
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            if (shown == null) {
                Icon(
                    painterResource(R.drawable.about_splash),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxSize(0.5f),
                )
            } else {
                AsyncImage(
                    model = rememberOfflineArtworkImageRequest(shown),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/** The metal wheel for the position in the song, in place of the player's slider. */
@Composable
fun SeekWheel(
    sliderPosition: Long?,
    position: Long,
    duration: Long,
    color: Color,
    onValueChange: (Long) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val connection = LocalPlayerConnection.current
    val songId = connection?.mediaMetadata?.collectAsState()?.value?.id
    val length = duration.coerceAtLeast(0L).toFloat()
    // A new song starts with a wheel that stands still.
    key(songId) {
        MetalWheel(
            value = (sliderPosition ?: position).toFloat().coerceIn(0f, length),
            valueRange = 0f..length,
            unitsPerWidth = seekSpanPerWheel(length),
            onValueChange = { onValueChange(it.toLong()) },
            onValueChangeFinished = onValueChangeFinished,
            accent = MaterialTheme.colorScheme.primary,
            lineColor = color,
            enabled = length > 0f,
            coast = true,
            onDetent = rememberWheelTick(),
            modifier = modifier,
        )
    }
}

/** A short tick in the hand, or nothing when vibration is switched off in the app. */
@Composable
private fun rememberWheelTick(): () -> Unit {
    val view = LocalView.current
    val haptics by rememberPreference(EnableHapticFeedbackKey, true)
    return { if (haptics) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
}

private const val JUMP_MS = 5_000L
private val CoverCorner = 10.dp
