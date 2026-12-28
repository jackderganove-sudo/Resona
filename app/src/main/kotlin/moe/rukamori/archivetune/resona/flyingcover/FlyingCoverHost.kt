/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.flyingcover

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.currentCoroutineContext
import moe.rukamori.archivetune.ui.component.immersiveArtworkScrim
import moe.rukamori.archivetune.ui.component.immersiveArtworkUrl
import kotlin.math.roundToInt

/** Wraps the pages ([content] = the NavHost) and draws the flying cover on top of them. */
@Composable
fun FlyingCoverHost(
    covers: FlyingCovers,
    navController: NavController,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        propagateMinConstraints = true,
        modifier =
            modifier
                .onPlaced { covers.container = it }
                .pointerInput(covers) { rememberTaps(covers) },
    ) {
        CompositionLocalProvider(LocalFlyingCovers provides covers, content = content)
        covers.flight?.let { flight ->
            key(flight) { FlyingCover(covers, flight) }
        }
    }
    DisposableEffect(covers, navController) {
        navController.addOnDestinationChangedListener(covers.navigationListener)
        onDispose { navController.removeOnDestinationChangedListener(covers.navigationListener) }
    }
}

/** Only watches: every touch still reaches the pages. */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.rememberTaps(covers: FlyingCovers) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
            if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
            if (change.changedToUpIgnoreConsumed()) {
                if (change.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) {
                    covers.onTap(change.position)
                }
                break
            }
        }
    }
}

@Composable
private fun FlyingCover(
    covers: FlyingCovers,
    flight: CoverFlight,
) {
    val alpha = remember { Animatable(1f) }
    val maxHeaderHeight = with(LocalDensity.current) { HeaderMaxHeight.toPx() }

    LaunchedEffect(flight) {
        fun move(progress: Float) {
            val target =
                if (flight.opening) {
                    covers.headerBounds(flight.toPage) ?: expectedHeader(covers, maxHeaderHeight)
                } else {
                    val listCover = covers.listCoverFor(flight.toPage, flight.cover)
                    flight.hiddenListCover = listCover
                    covers.boundsOf(listCover?.coordinates) ?: flight.cover.bounds
                }
            flight.moveTo(progress, target)
        }
        if (flight.opening) fly(OpenMillis, OpenEasing, ::move) else fly(CloseMillis, CloseEasing, ::move)

        if (flight.opening) {
            // Stay on top until the header has its picture, otherwise it would flash.
            flight.landed = true
            val landedAt = withFrameNanos { it }
            do {
                val now = withFrameNanos { it }
                move(1f)
            } while (!headerHasPicture(covers, flight) && now - landedAt < HeaderWaitNanos)
            alpha.animateTo(0f, tween(FadeMillis)) { move(1f) }
        } else if (flight.hiddenListCover == null) {
            // The list changed meanwhile: there is no cover to land on.
            alpha.animateTo(0f, tween(FadeMillis))
        }
        if (covers.flight === flight) covers.flight = null
    }

    val context = LocalContext.current
    val largeImage =
        remember(flight) {
            val width = covers.container?.size?.width?.coerceAtLeast(1) ?: 1
            ImageRequest
                .Builder(context)
                .data(immersiveArtworkUrl(flight.largeUrl))
                .size(width, minOf(width, maxHeaderHeight.roundToInt()))
                .build()
        }

    Box(
        modifier =
            Modifier
                .layout { measurable, constraints ->
                    val bounds = flight.bounds
                    val placeable =
                        measurable.measure(
                            Constraints.fixed(
                                bounds.width.roundToInt().coerceAtLeast(1),
                                bounds.height.roundToInt().coerceAtLeast(1),
                            ),
                        )
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.place(bounds.left.roundToInt(), bounds.top.roundToInt())
                    }
                }.graphicsLayer {
                    this.alpha = alpha.value
                    shape = RoundedCornerShape(lerp(flight.cover.cornerRadius, 0f, flight.openness))
                    clip = true
                }.drawWithContent {
                    drawContent()
                    covers.headerOf(if (flight.opening) flight.toPage else flight.fromPage)?.let { header ->
                        drawRect(immersiveArtworkScrim(header.backdrop, header.fadeStart), alpha = flight.openness)
                    }
                },
    ) {
        // The picture that is certainly loaded lies below, the other one fades in over it.
        if (flight.largePicture != null) {
            LoadedPicture(flight.largePicture, Modifier.fillMaxSize())
            ListImages(flight.cover.images, Modifier.graphicsLayer { this.alpha = 1f - flight.openness })
        } else {
            ListImages(flight.cover.images)
            AsyncImage(
                model = largeImage,
                contentDescription = null,
                onSuccess = { if (flight.opening) flight.cover.picture = it.result.image },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = flight.openness },
            )
        }
    }
}

/**
 * Runs [onProgress] from 0 to 1. Building the other page makes the first frames slow; a slow frame
 * counts only as [MaxFrameNanos], so the cover pauses instead of skipping the start of its way.
 */
private suspend fun fly(
    millis: Int,
    easing: Easing,
    onProgress: (Float) -> Unit,
) {
    val scale = currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f
    val duration = millis * 1_000_000f * scale
    var elapsed = 0L
    var lastFrame = withFrameNanos { it }
    while (elapsed < duration) {
        onProgress(easing.transform(elapsed / duration))
        val frame = withFrameNanos { it }
        elapsed += (frame - lastFrame).coerceAtMost(MaxFrameNanos)
        lastFrame = frame
    }
    onProgress(1f)
}

/** The cover as the list shows it: one picture, or a mosaic of four. */
@Composable
private fun ListImages(
    images: List<Any>,
    modifier: Modifier = Modifier,
) {
    if (images.size < 4) {
        ListImage(images.firstOrNull(), modifier.fillMaxSize())
        return
    }
    Column(modifier.fillMaxSize()) {
        images.take(4).chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().weight(1f)) {
                row.forEach { ListImage(it, Modifier.fillMaxHeight().weight(1f)) }
            }
        }
    }
}

@Composable
private fun ListImage(
    model: Any?,
    modifier: Modifier,
) = AsyncImage(model = model, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)

private fun headerHasPicture(
    covers: FlyingCovers,
    flight: CoverFlight,
): Boolean {
    val header = covers.headerOf(flight.toPage) ?: return false
    return header.picture != null || flight.cover.picture != null
}

/** Where the header will be, for the first frames before the page is laid out. */
private fun expectedHeader(
    covers: FlyingCovers,
    maxHeight: Float,
): Rect {
    val width = covers.container?.size?.width?.toFloat() ?: 0f
    return Rect(0f, 0f, width, minOf(width, maxHeight))
}

private val OpenEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private val CloseEasing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
private const val MaxFrameNanos = 20_000_000L
private val HeaderMaxHeight = 560.dp
private const val OpenMillis = 420
private const val CloseMillis = 360
private const val FadeMillis = 180
private const val HeaderWaitNanos = 600_000_000L
