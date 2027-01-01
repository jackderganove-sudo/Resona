/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */
package moe.rukamori.archivetune.resona.artistmap

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import kotlin.math.sqrt

/** What part of the map is on the screen. The map is measured in dp, the screen in pixels. */
@Stable
class ArtistMapCamera {
    /** The point of the map in the middle of the free area. */
    var center by mutableStateOf(Offset.Zero)
        private set
    var zoom by mutableFloatStateOf(1f)
        private set

    /** True until the user moves or taps something: the camera then keeps the whole map in view. */
    var followsMap = true

    /** False when the user switched animations off in the settings. */
    var animated = true

    /** The area not covered by the title bar and the card, in pixels. */
    private var area by mutableStateOf(Rect.Zero)
    private var density = 1f

    /** False until the screen was measured once. */
    val isReady get() = area.width > 0f && area.height > 0f

    /** Bubbles shrink slower than the distances, so they can still be tapped on a map seen from far away. */
    val bubbleScale get() = sqrt(zoom).coerceIn(0.62f, 1.35f)

    fun measure(
        area: Rect,
        density: Float,
    ) {
        this.area = area
        this.density = density
    }

    fun toScreen(point: Offset): Offset = area.center + (point - center) * (zoom * density)

    /** Pan and pinch: the spot under the fingers stays under the fingers. */
    fun transform(
        fingers: Offset,
        pan: Offset,
        zoomBy: Float,
        bounds: Rect,
    ) {
        val newZoom = (zoom * zoomBy).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val spot = center + (fingers - area.center) / (zoom * density)
        val moved = spot - (fingers + pan - area.center) / (newZoom * density)
        zoom = newZoom
        center = Offset(moved.x.coerceIn(bounds.left, bounds.right), moved.y.coerceIn(bounds.top, bounds.bottom))
    }

    suspend fun glideTo(
        target: Offset,
        targetZoom: Float,
    ) {
        val fromCenter = center
        val fromZoom = zoom
        val toZoom = targetZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (!animated) {
            center = target
            zoom = toZoom
            return
        }
        Animatable(0f).animateTo(1f, tween(MOVE_MILLIS, easing = FastOutSlowInEasing)) {
            center = lerp(fromCenter, target, value)
            zoom = fromZoom + (toZoom - fromZoom) * value
        }
    }

    suspend fun showAll(bounds: Rect) {
        if (!isReady) return
        val width = bounds.width + 2 * MARGIN
        val height = bounds.height + 2 * MARGIN
        glideTo(bounds.center, minOf(area.width / density / width, area.height / density / height).coerceIn(MIN_FIT_ZOOM, 1f))
    }

    companion object {
        const val MIN_ZOOM = 0.25f
        const val MAX_ZOOM = 2f
        private const val MIN_FIT_ZOOM = 0.4f
        private const val MARGIN = 56f
        const val MOVE_MILLIS = 550
    }
}

/** The points all bubbles lie between. */
fun ArtistMap.bounds(): Rect {
    if (nodes.isEmpty()) return Rect.Zero
    val all = nodes.values
    return Rect(all.minOf { it.x }, all.minOf { it.y }, all.maxOf { it.x }, all.maxOf { it.y })
}

/** Lets the bubbles glide from one map to the next; new ones grow out of the artist that was tapped. */
@Stable
class ArtistMapMotion(
    map: ArtistMap,
) {
    private data class Spot(
        val place: Offset,
        val presence: Float,
    )

    private var from by mutableStateOf(emptyMap<String, Spot>())
    private var to by mutableStateOf(map.places())
    private val progress = Animatable(1f)

    suspend fun moveTo(
        map: ArtistMap,
        animated: Boolean,
    ) {
        val target = map.places()
        if (target == to) return
        from = map.nodes.values.associate { it.id to Spot(place(it), presence(it)) }
        to = target
        progress.snapTo(if (animated) 0f else 1f)
        progress.animateTo(1f, tween(ArtistMapCamera.MOVE_MILLIS, easing = FastOutSlowInEasing))
    }

    fun place(node: MapNode): Offset {
        val target = to[node.id] ?: return node.parent?.let(::placeOf) ?: Offset(node.x, node.y)
        val start = from[node.id] ?: return target
        return lerp(start.place, target, progress.value)
    }

    /** 0 = not there yet, 1 = fully there. */
    fun presence(node: MapNode): Float {
        if (node.id !in to) return 0f
        val start = from[node.id] ?: return 1f
        return start.presence + (1f - start.presence) * progress.value
    }

    private fun placeOf(id: String): Offset? {
        val target = to[id] ?: return null
        val start = from[id] ?: return target
        return lerp(start.place, target, progress.value)
    }

    private fun ArtistMap.places() = nodes.mapValues { (_, node) -> Offset(node.x, node.y) }
}
