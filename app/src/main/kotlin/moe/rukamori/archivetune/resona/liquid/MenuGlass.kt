/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.liquid

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import coil3.compose.AsyncImage
import moe.rukamori.archivetune.resona.ResonaGlass
import moe.rukamori.archivetune.resona.ResonaWindowBlurBehind
import moe.rukamori.archivetune.resona.rememberCrossWindowBlur
import moe.rukamori.archivetune.resona.resonaGlassEdge
import moe.rukamori.archivetune.resona.resonaReadableSheetColor
import moe.rukamori.archivetune.resona.resonaSheetColor
import moe.rukamori.archivetune.ui.component.BackAwareModalBottomSheet

/** Text fields and small tiles sit on a row or card, so they need a little more body. */
private const val FIELD_OPACITY = 0.55f

/** Material's scrim behind a modal sheet. */
private const val SHEET_DIM = 0.32f
private const val HIDE_MS = 150L
/** Short: the window above is still sliding away and covers it. */
private const val SHOW_MS = 40L

private fun View.fadeTo(alpha: Float, durationMs: Long) {
    animate().cancel()
    if (durationMs == 0L) this.alpha = alpha else animate().alpha(alpha).setDuration(durationMs)
}

/** The scheme's container colours with the queue's see-through values, or solid again. */
internal fun ColorScheme.withGlassContainers(glass: Boolean): ColorScheme {
    val row = if (glass) ResonaSheetGlass.ROW_OPACITY else 1f
    val field = if (glass) FIELD_OPACITY else 1f
    val highlight = if (glass) ResonaSheetGlass.CURRENT_OPACITY else 1f
    return copy(
        surfaceContainerLowest = surfaceContainerLowest.copy(alpha = row),
        surfaceContainerLow = surfaceContainerLow.copy(alpha = row),
        surfaceContainer = surfaceContainer.copy(alpha = row),
        surfaceContainerHigh = surfaceContainerHigh.copy(alpha = row),
        surfaceContainerHighest = surfaceContainerHighest.copy(alpha = field),
        // Tonal buttons and highlighted cards, like the queue's playing song.
        primaryContainer = primaryContainer.copy(alpha = highlight),
        secondaryContainer = secondaryContainer.copy(alpha = highlight),
        tertiaryContainer = tertiaryContainer.copy(alpha = highlight),
    )
}

/** A glass window that stays invisible while other glass windows opened from it are open. */
internal class GlassWindow(private val fadeTo: (alpha: Float, durationMs: Long) -> Unit) {
    private val above = mutableSetOf<Any>()

    /** Two windows can be open at once (the playlist dialog and "create playlist"): the last one counts. */
    fun setCovered(by: Any, covered: Boolean, closed: Boolean = false) {
        val before = above.isNotEmpty()
        if (covered) above.add(by) else above.remove(by)
        val now = above.isNotEmpty()
        when {
            now && !before -> fadeTo(0f, HIDE_MS)
            // At once if the window above is gone: a fade would show the bare player first, as a flash.
            !now && (before || closed) -> fadeTo(1f, if (closed) 0L else SHOW_MS)
        }
    }
}

/** The glass window this content is in, null in the app's own window. */
private val LocalResonaGlassWindow = staticCompositionLocalOf<GlassWindow?> { null }

/**
 * For a window opened from another glass menu: fades that menu out while this one is open.
 * Two layers of tint and scrim on top of each other hide the cover (Pixel test 24.12.2026).
 * With [open] false (the new window slides away) it comes back already.
 * Call outside the new window's own [ResonaGlassContent].
 */
@Composable
private fun HideGlassWindowBelow(glass: Boolean, open: Boolean = true) {
    val below = LocalResonaGlassWindow.current
    if (!glass || below == null) return
    val self = remember { Any() }
    LaunchedEffect(below, open) { below.setCovered(self, open) }
    DisposableEffect(below) {
        onDispose { below.setCovered(self, covered = false, closed = true) }
    }
}

/** A dialog's window dims what is behind it more than a sheet's scrim does: use the sheet's value. */
@Composable
private fun SheetDimBehind(glass: Boolean) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    if (!glass || window == null) return
    DisposableEffect(window) {
        window.setDimAmount(SHEET_DIM)
        onDispose { }
    }
}

/**
 * Content of a blurred menu, sheet or dialog in the queue's look: every card, row and field
 * that uses the theme's container colours becomes see-through. With [glass] off (no window
 * blur) the containers are solid, also inside another glass menu.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ResonaGlassContent(glass: Boolean, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val colors = remember(scheme, glass) { scheme.withGlassContainers(glass) }
    // Only dialog and sheet windows: a page lies in the app's window, which must stay visible.
    val view = LocalView.current
    val window = remember(view) { if (view.parent is DialogWindowProvider) GlassWindow(view::fadeTo) else null }
    MaterialTheme(
        colorScheme = colors,
        motionScheme = MaterialTheme.motionScheme,
        shapes = MaterialTheme.shapes,
        typography = MaterialTheme.typography,
    ) {
        CompositionLocalProvider(
            LocalResonaSheetGlass provides glass,
            LocalResonaGlassWindow provides window,
            content = content,
        )
    }
}

/** Colour of a menu window: the queue's readable glass over the blur, else nearly opaque. */
@Composable
fun resonaMenuColor(glass: Boolean): Color = if (glass) resonaReadableSheetColor() else resonaSheetColor(false)

/** Body of a dialog window as glass. Call directly inside the dialog's content. */
@Composable
fun ResonaGlassDialogSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RectangleShape,
    content: @Composable () -> Unit,
) {
    val glass = rememberCrossWindowBlur()
    ResonaWindowBlurBehind(glass)
    SheetDimBehind(glass)
    HideGlassWindowBelow(glass)
    Surface(
        modifier = modifier,
        shape = shape,
        color = resonaMenuColor(glass),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = if (shape == RectangleShape) null else resonaGlassEdge(),
    ) {
        ResonaGlassContent(glass, content)
    }
}

/** Modal bottom sheet that is as high as its content, in the queue's glass look. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResonaGlassBottomSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(),
    sheetMaxWidth: Dp = BottomSheetDefaults.SheetMaxWidth,
    content: @Composable ColumnScope.() -> Unit,
) {
    val glass = rememberCrossWindowBlur()
    BackAwareModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        sheetMaxWidth = sheetMaxWidth,
        containerColor = resonaMenuColor(glass),
        contentColor = MaterialTheme.colorScheme.onSurface,
        // The edge is drawn by the content: a border on the sheet's own modifier doesn't
        // move along when the sheet is lower than the screen.
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        ResonaWindowBlurBehind(glass)
        HideGlassWindowBelow(glass, open = sheetState.targetValue != SheetValue.Hidden)
        Column(
            Modifier
                .fillMaxWidth()
                .border(resonaGlassEdge(), BottomSheetDefaults.ExpandedShape)
                .windowInsetsPadding(BottomSheetDefaults.modalWindowInsets),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally)) { BottomSheetDefaults.DragHandle() }
            ResonaGlassContent(glass) { this@Column.content() }
        }
    }
}

/** Fill of a neutral button or tile: the white wash of the queue's buttons on glass, else [solid]. */
@Composable
fun resonaMenuButtonColor(solid: Color): Color =
    if (LocalResonaSheetGlass.current) Color.White.copy(alpha = ResonaSheetGlass.BUTTON_OPACITY) else solid

/** Card in a menu: a glass surface inside a glass menu, else the usual solid card. */
@Composable
fun ResonaMenuCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val glass = LocalResonaSheetGlass.current
    val shape = MaterialTheme.shapes.extraLarge
    val color = MaterialTheme.colorScheme.surfaceContainerHigh
    Surface(
        shape = shape,
        color = if (glass) Color.Transparent else color,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = if (glass) modifier.resonaSheetGlass(shape, color) else modifier,
        content = content,
    )
}

/** Whether a [ResonaGlassPage] is glass here, for parts outside its content (the top bar). */
@Composable
fun resonaPageGlass(): Boolean = ResonaGlass.blurAvailable && MaterialTheme.colorScheme.surface != Color.Black

/**
 * Full page in the queue's look: the page is no window of its own, so instead of the app
 * behind it, it blurs the cover of the playing song ([artworkUrl]) under the sheet's glass.
 * Stays solid with pure black and without blur (before Android 12).
 */
@Composable
fun ResonaGlassPage(
    artworkUrl: String?,
    modifier: Modifier = Modifier,
    /** For the background together with [content], e.g. as blur source of the top bar in [overlay]. */
    contentModifier: Modifier = Modifier,
    overlay: @Composable BoxScope.() -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    val surface = MaterialTheme.colorScheme.surface
    val glass = resonaPageGlass()
    Box(modifier.fillMaxSize()) {
        Box(contentModifier.fillMaxSize().background(surface).clipToBounds()) {
            if (glass) {
                AsyncImage(
                    model = artworkUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize().blur(PAGE_BLUR),
                )
                // The scrim that also lies behind a sheet, then the sheet's own glass.
                Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = SHEET_DIM)).background(resonaReadableSheetColor()))
            }
            ResonaGlassContent(glass) { content() }
        }
        overlay()
    }
}

private val PAGE_BLUR = 72.dp
