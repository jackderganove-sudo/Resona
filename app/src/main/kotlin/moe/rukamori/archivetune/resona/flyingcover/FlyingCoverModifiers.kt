/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.flyingcover

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.node.requireLayoutDirection
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavBackStackEntry
import coil3.Image as CoilImage
import coil3.compose.AsyncImage
import coil3.compose.asPainter
import moe.rukamori.archivetune.ui.component.immersiveArtworkUrl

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
    picture: CoilImage?,
    backdrop: Color,
    fadeStart: Float,
): Modifier {
    val covers = LocalFlyingCovers.current ?: return this
    val page = currentPage() ?: return this
    return this then HeaderCoverElement(covers, page, url, picture, backdrop, fadeStart)
}

/** Address of the cover that opened this page, or null if none flew in. */
@Composable
fun openedCoverUrl(): String? = openedCover()?.url

@Composable
private fun openedCover(): OpenedCover? = LocalFlyingCovers.current?.openedCover(currentPage())

/**
 * The cover that opened this page, below the header's own picture. It stays there for good: the
 * header picture fades in, and without something below it the header would go dark meanwhile.
 */
@Composable
internal fun OpenedCoverPicture(modifier: Modifier = Modifier) {
    val cover = openedCover() ?: return
    val picture = cover.picture
    if (picture != null) {
        LoadedPicture(picture, modifier)
    } else {
        AsyncImage(
            model = immersiveArtworkUrl(cover.url),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onSuccess = { cover.picture = it.result.image },
            modifier = modifier,
        )
    }
}

/** Draws an already loaded picture at once; AsyncImage would need a frame or two to look it up. */
@Composable
internal fun LoadedPicture(
    picture: CoilImage,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Image(
        painter = remember(picture) { picture.asPainter(context) },
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier,
    )
}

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
        if (covers.flight?.hiddenListCover !== this@ListCoverNode) drawContent() else drawInvisibly()
    }
}

/** Pictures fade in from their first draw on: let that happen now, not after the cover has landed. */
private fun ContentDrawScope.drawInvisibly() = clipRect(0f, 0f, 0f, 0f) { this@drawInvisibly.drawContent() }

private data class HeaderCoverElement(
    val covers: FlyingCovers,
    val page: String,
    val url: String?,
    val picture: CoilImage?,
    val backdrop: Color,
    val fadeStart: Float,
) : ModifierNodeElement<HeaderCoverNode>() {
    override fun create() = HeaderCoverNode(covers, page, url, picture, backdrop, fadeStart)

    override fun update(node: HeaderCoverNode) {
        node.page = page
        node.url = url
        node.picture = picture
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
    var picture: CoilImage?,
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
        if (!coverIsAway) drawContent() else drawInvisibly()
    }
}
