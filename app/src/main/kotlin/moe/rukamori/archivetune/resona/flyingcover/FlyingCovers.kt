/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.flyingcover

import android.os.Bundle
import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination
import coil3.Image

/** Null outside the pages (player, menus, search bar): covers there never fly. */
val LocalFlyingCovers = staticCompositionLocalOf<FlyingCovers?> { null }

/** One cover on its way between a list and the header of the opened page. */
@Stable
internal class CoverFlight(
    val fromPage: String,
    val toPage: String,
    val opening: Boolean,
    val cover: OpenedCover,
    val largeUrl: String,
    val largePicture: Image?,
    private val startBounds: Rect,
    private val startOpenness: Float,
    listCover: ListCoverNode?,
) {
    var bounds by mutableStateOf(startBounds)
        private set

    /** 0 = looks like the cover in the list, 1 = looks like the page header. */
    var openness by mutableFloatStateOf(startOpenness)
        private set

    /** The flying picture replaces this cover, so the list leaves its place empty. */
    var hiddenListCover by mutableStateOf(listCover)

    /** The cover has arrived: the header below shows its own picture again. */
    var landed by mutableStateOf(false)

    /** On the way back without a cover to land on, because the list has changed: fades out while flying. */
    val visibility: Float
        get() = if (opening || hiddenListCover != null || startOpenness <= 0f) 1f else (openness / startOpenness).coerceIn(0f, 1f)

    fun moveTo(
        progress: Float,
        target: Rect,
    ) {
        bounds = lerp(startBounds, target, progress)
        openness = startOpenness + ((if (opening) 1f else 0f) - startOpenness) * progress
    }
}

/** Remembered per opened page, so that going back leads to the same cover in the list. */
internal class OpenedCover(
    val fromPage: String,
    val url: String,
    val images: List<Any>,
    val bounds: Rect,
    val cornerRadius: Float,
) {
    /** The loaded large picture, for headers that have to show it in their very first frame. */
    var picture by mutableStateOf<Image?>(null)
}

/**
 * "Flying covers": the tapped cover glides from the list into the header of the page it opens,
 * and back again.
 *
 * Nothing has to be wired per list: covers and headers register themselves, the last tap tells
 * which cover was meant, and the navigation controller tells when a page opens or closes.
 */
@Stable
class FlyingCovers {
    var enabled = false

    internal var flight by mutableStateOf<CoverFlight?>(null)
    internal var container: LayoutCoordinates? = null

    private val listCovers = LinkedHashSet<ListCoverNode>()
    private val headers = LinkedHashSet<HeaderCoverNode>()
    private val openedCovers = LinkedHashMap<String, OpenedCover>()
    private var currentPage: String? = null
    private var tapPosition = Offset.Zero
    private var tapTime = 0L

    internal fun register(node: ListCoverNode) {
        listCovers += node
    }

    internal fun unregister(node: ListCoverNode) {
        listCovers -= node
    }

    internal fun register(node: HeaderCoverNode) {
        headers += node
    }

    internal fun unregister(node: HeaderCoverNode) {
        headers -= node
    }

    internal fun onTap(position: Offset) {
        tapPosition = position
        tapTime = SystemClock.uptimeMillis()
    }

    /** The list cover that led to [page]; shown there until the page has its own picture. */
    internal fun openedCover(page: String?): OpenedCover? = openedCovers[page]

    /** True while pages should cross-fade in place, because a cover connects the two. */
    fun connects(
        from: NavBackStackEntry,
        to: NavBackStackEntry,
    ): Boolean {
        val current = flight ?: return false
        return current.fromPage == from.id && current.toPage == to.id
    }

    internal val navigationListener =
        NavController.OnDestinationChangedListener { controller, destination, arguments ->
            controller.currentBackStackEntry?.id?.let { page ->
                onPageChanged(
                    page = page,
                    previousPage = controller.previousBackStackEntry?.id,
                    hasCoverHeader = hasCoverHeader(destination, arguments),
                )
            }
        }

    private fun onPageChanged(
        page: String,
        previousPage: String?,
        hasCoverHeader: Boolean,
    ) {
        val oldPage = currentPage
        currentPage = page
        if (oldPage == null || oldPage == page) return
        val opened = openedCovers[oldPage]
        flight =
            when {
                opened?.fromPage == page -> {
                    openedCovers.remove(oldPage)
                    if (enabled) flightBack(opened, oldPage, page) else null
                }

                enabled && hasCoverHeader && previousPage == oldPage -> flightInto(oldPage, page)

                else -> null
            }
        tapTime = 0L
    }

    private fun flightInto(
        oldPage: String,
        page: String,
    ): CoverFlight? {
        if (SystemClock.uptimeMillis() - tapTime > TapMaxAgeMillis) return null
        val node = tappedCover(oldPage) ?: return null
        val bounds = boundsOf(node.coordinates) ?: return null
        val cover = OpenedCover(oldPage, node.url, node.images, bounds, node.cornerRadius(bounds.size))
        // Large pictures are only kept for the newest page.
        openedCovers.values.forEach { it.picture = null }
        openedCovers[page] = cover
        while (openedCovers.size > MaxOpenedCovers) openedCovers.remove(openedCovers.keys.first())
        return CoverFlight(
            fromPage = oldPage,
            toPage = page,
            opening = true,
            cover = cover,
            largeUrl = cover.url,
            largePicture = null,
            startBounds = bounds,
            startOpenness = 0f,
            listCover = node,
        )
    }

    private fun flightBack(
        cover: OpenedCover,
        oldPage: String,
        page: String,
    ): CoverFlight? {
        // Going back while the cover is still on its way in: turn around where it is.
        val interrupted = flight?.takeIf { it.toPage == oldPage && !it.landed }
        val start = interrupted?.bounds ?: visibleHeaderBounds(oldPage) ?: return null
        val header = headerOf(oldPage)
        return CoverFlight(
            fromPage = oldPage,
            toPage = page,
            opening = false,
            cover = cover,
            largeUrl = header?.url ?: cover.url,
            largePicture = header?.picture ?: cover.picture,
            startBounds = start,
            startOpenness = interrupted?.openness ?: 1f,
            listCover = null,
        )
    }

    /**
     * The cover that belongs to the tapped row, tile or card: the one that shares the smallest
     * enclosing element with the tap. No answer when several covers would fit equally well.
     */
    private fun tappedCover(page: String): ListCoverNode? {
        val container = container?.takeIf { it.isAttached } ?: return null
        val maxArea = container.size.width.toFloat() * container.size.height * TapElementMaxShare
        val candidates =
            listCovers.mapNotNull { node ->
                if (node.page != page || boundsOf(node.coordinates)?.let(::isVisible) != true) return@mapNotNull null
                var element = node.coordinates
                while (element != null && element !== container) {
                    val bounds = boundsOf(element) ?: break
                    if (bounds.contains(tapPosition)) return@mapNotNull node to bounds.width * bounds.height
                    element = element.parentCoordinates
                }
                null
            }
        return smallestUnambiguous(candidates, maxArea)
    }

    internal fun headerOf(page: String): HeaderCoverNode? = headers.lastOrNull { it.page == page }

    internal fun headerBounds(page: String): Rect? = boundsOf(headerOf(page)?.coordinates)

    private fun visibleHeaderBounds(page: String): Rect? =
        headerBounds(page)?.takeIf { it.bottom > it.height * HeaderMinVisibleShare }

    /** Finds the cover again after the list was rebuilt; the same picture can appear more than once. */
    internal fun listCoverFor(
        page: String,
        cover: OpenedCover,
    ): ListCoverNode? =
        listCovers
            .filter { it.page == page && it.url == cover.url }
            .mapNotNull { node -> boundsOf(node.coordinates)?.takeIf(::isVisible)?.let { node to it } }
            .minByOrNull { (_, bounds) -> (bounds.center - cover.bounds.center).getDistanceSquared() }
            ?.first

    internal fun boundsOf(coordinates: LayoutCoordinates?): Rect? {
        val container = container?.takeIf { it.isAttached } ?: return null
        if (coordinates == null || !coordinates.isAttached) return null
        return container.localBoundingBoxOf(coordinates, clipBounds = false).takeUnless { it.isEmpty }
    }

    private fun isVisible(bounds: Rect): Boolean {
        val size = container?.size ?: return false
        return bounds.overlaps(Rect(0f, 0f, size.width.toFloat(), size.height.toFloat()))
    }

    private companion object {
        const val TapMaxAgeMillis = 500L
        const val TapElementMaxShare = 0.5f
        const val HeaderMinVisibleShare = 0.35f
        const val MaxOpenedCovers = 32
    }
}

/** The item with the smallest area, unless it is too large or another one ties with it. */
internal fun <T> smallestUnambiguous(
    candidates: List<Pair<T, Float>>,
    maxArea: Float,
): T? {
    val smallest = candidates.minByOrNull { it.second }?.takeIf { it.second <= maxArea } ?: return null
    return smallest.first.takeIf { candidates.count { it.second == smallest.second } == 1 }
}

/** Pages whose first element is a large cover across the whole width. */
internal fun routeHasCoverHeader(
    route: String?,
    artistId: String?,
): Boolean =
    when (route) {
        "album/{albumId}",
        "online_playlist/{playlistId}",
        "local_playlist/{playlistId}",
        "spotify_playlist/{playlistId}",
        -> true

        // DJs of other sources open a plain list instead of the artist page.
        "artist/{artistId}" -> artistId?.startsWith("mixcloud:") != true && artistId?.startsWith("soundcloud:") != true

        else -> false
    }

private fun hasCoverHeader(
    destination: NavDestination,
    arguments: Bundle?,
): Boolean = routeHasCoverHeader(destination.route, arguments?.getString("artistId"))
