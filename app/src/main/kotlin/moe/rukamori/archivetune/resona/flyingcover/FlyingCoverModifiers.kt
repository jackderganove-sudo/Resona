/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.flyingcover

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.node.requireLayoutDirection
import androidx.compose.ui.platform.InspectorInfo
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavBackStackEntry

@Composable
private fun currentPage(): String? = (LocalViewModelStoreOwner.current as? NavBackStackEntry)?.id

/**
 * Lets this list cover fly into the page it opens. [images] are the exact models it shows (one, or
 * four for a mosaic), so that the flying copy comes from the memory cache without a gap.
 */
@Composable
fun Modifier.flyingCover(
    url: String?,
    shape: Shape,
    images: List<Any>,
): Modifier {
    val covers = LocalFlyingCovers.current ?: return this
    val page = currentPage() ?: return this
    if (url.isNullOrBlank()) return this
    return this then ListCoverElement(covers, page, url, shape, images)
}

/** Marks the large header picture a cover flies into. */
@Composable
internal fun Modifier.flyingCoverHeader(
    url: String?,
    isLoaded: Boolean,
    backdrop: Color,
    fadeStart: Float,
): Modifier {
    val covers = LocalFlyingCovers.current ?: return this
    val page = currentPage() ?: return this
    return this then HeaderCoverElement(covers, page, url, isLoaded, backdrop, fadeStart)
}

/** Address of the cover that opened this page, or null if none flew in. */
@Composable
fun openedCoverUrl(): String? = LocalFlyingCovers.current?.coverUrlFor(currentPage())

private data class ListCoverElement(
    val covers: FlyingCovers,
    val page: String,
    val url: String,
    val shape: Shape,
    val images: List<Any>,
) : ModifierNodeElement<ListCoverNode>() {
    override fun create() = ListCoverNode(covers, page, url, shape, images)

    override fun update(node: ListCoverNode) {
        node.page = page
        node.url = url
        node.shape = shape
        node.images = images
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "flyingCover"
        properties["url"] = url
    }
}

internal class ListCoverNode(
    private val covers: FlyingCovers,
    var page: String,
    var url: String,
    var shape: Shape,
    var images: List<Any>,
) : Modifier.Node(),
    DrawModifierNode {
    val coordinates: LayoutCoordinates? get() = if (isAttached) requireLayoutCoordinates() else null

    override fun onAttach() = covers.register(this)

    override fun onDetach() = covers.unregister(this)

    /** Corner radius in pixels; free forms such as the cookie count as round. */
    fun cornerRadius(size: Size): Float =
        when (val outline = shape.createOutline(size, requireLayoutDirection(), requireDensity())) {
            is Outline.Rectangle -> 0f
            is Outline.Rounded -> outline.roundRect.topLeftCornerRadius.x
            is Outline.Generic -> size.minDimension / 2f
        }

    override fun ContentDrawScope.draw() {
        if (covers.flight?.hiddenListCover !== this@ListCoverNode) drawContent()
    }
}

private data class HeaderCoverElement(
    val covers: FlyingCovers,
    val page: String,
    val url: String?,
    val isLoaded: Boolean,
    val backdrop: Color,
    val fadeStart: Float,
) : ModifierNodeElement<HeaderCoverNode>() {
    override fun create() = HeaderCoverNode(covers, page, url, isLoaded, backdrop, fadeStart)

    override fun update(node: HeaderCoverNode) {
        node.page = page
        node.url = url
        node.isLoaded = isLoaded
        node.backdrop = backdrop
        node.fadeStart = fadeStart
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "flyingCoverHeader"
        properties["url"] = url
    }
}

internal class HeaderCoverNode(
    private val covers: FlyingCovers,
    var page: String,
    var url: String?,
    var isLoaded: Boolean,
    var backdrop: Color,
    var fadeStart: Float,
) : Modifier.Node(),
    DrawModifierNode {
    val coordinates: LayoutCoordinates? get() = if (isAttached) requireLayoutCoordinates() else null

    override fun onAttach() = covers.register(this)

    override fun onDetach() = covers.unregister(this)

    override fun ContentDrawScope.draw() {
        val flight = covers.flight
        val coverIsAway = flight != null && !flight.landed && (page == flight.fromPage || page == flight.toPage)
        if (!coverIsAway) drawContent()
    }
}
