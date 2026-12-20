/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FabPosition
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import androidx.compose.material3.DropdownMenu as MaterialDropdownMenu
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost as MaterialSnackbarHost
import androidx.compose.material3.Scaffold as MaterialScaffold
import androidx.compose.material3.TopAppBar as MaterialTopAppBar

/**
 * Haze state of the screen content behind the current top app bar. Provided
 * by [Scaffold] (its content is the source) or by [ProvideTopBarGlass] on
 * screens that lay the bar over their own list.
 */
val LocalTopBarHaze = staticCompositionLocalOf<HazeState?> { null }

/** For screens without a Scaffold: wrap list + bar, mark the list with [resonaTopBarGlassSource]. */
@Composable
fun ProvideTopBarGlass(content: @Composable () -> Unit) {
    val haze = rememberHazeState()
    CompositionLocalProvider(LocalTopBarHaze provides haze, content = content)
}

/** Marks the scrolling content that the glass top bar blurs. */
@Composable
fun Modifier.resonaTopBarGlassSource(): Modifier {
    val haze = LocalTopBarHaze.current ?: return this
    return this.hazeSource(haze)
}

/**
 * Material's Scaffold (same signature, swapped in by import) whose content is
 * the blur source for the glass [TopAppBar] — content scrolling under the bar
 * shows through frosted.
 */
@Composable
fun Scaffold(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    floatingActionButtonPosition: FabPosition = FabPosition.End,
    containerColor: Color = MaterialTheme.colorScheme.background,
    contentColor: Color = contentColorFor(containerColor),
    contentWindowInsets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
    content: @Composable (PaddingValues) -> Unit,
) {
    val haze = rememberHazeState()
    CompositionLocalProvider(LocalTopBarHaze provides haze) {
        MaterialScaffold(
            modifier = modifier,
            topBar = topBar,
            bottomBar = bottomBar,
            snackbarHost = snackbarHost,
            floatingActionButton = floatingActionButton,
            floatingActionButtonPosition = floatingActionButtonPosition,
            containerColor = containerColor,
            contentColor = contentColor,
            contentWindowInsets = contentWindowInsets,
        ) { padding ->
            // The screen's background is part of the blur source: without it
            // the bar blurred only transparent pixels and showed its opaque base.
            Box(
                Modifier
                    .fillMaxSize()
                    .hazeSource(haze)
                    .background(containerColor),
            ) {
                content(padding)
            }
        }
    }
}

/**
 * Material's TopAppBar with the app's glass (same signature, swapped in by
 * import). Where the caller's colours give the bar a solid container, that
 * container becomes the cover-tinted glass; a transparent container (bar over
 * artwork) stays transparent. With a scroll behaviour the glass fades in as
 * content scrolls under the bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    expandedHeight: Dp = TopAppBarDefaults.TopAppBarExpandedHeight,
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
    colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors(),
    scrollBehavior: TopAppBarScrollBehavior? = null,
    /** Blur source behind the bar; screens without a Scaffold pass their list's state. */
    hazeState: HazeState? = LocalTopBarHaze.current,
) {
    val restingGlass = colors.containerColor.alpha > 0f
    val scrolledGlass = colors.scrolledContainerColor.alpha > 0f
    val overlap = scrollBehavior?.state?.overlappedFraction ?: 0f
    val target = when {
        restingGlass -> 1f
        scrolledGlass -> if (overlap > 0.01f) 1f else 0f
        else -> 0f
    }
    val glassAlpha by animateFloatAsState(target, label = "topBarGlass")
    Box(modifier) {
        if (glassAlpha > 0f) {
            ResonaGlassBackground(
                hazeState = hazeState,
                edge = false,
                allSources = true,
                modifier = Modifier
                    .matchParentSize()
                    .alpha(glassAlpha),
            )
        }
        MaterialTopAppBar(
            title = title,
            navigationIcon = navigationIcon,
            actions = actions,
            expandedHeight = expandedHeight,
            windowInsets = windowInsets,
            colors = colors.copy(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
            scrollBehavior = scrollBehavior,
        )
    }
}

/**
 * Material's DropdownMenu with the app's glass colour and edge (same
 * signature, swapped in by import). Popups are their own windows, so the
 * tint stays nearly opaque instead of blurring.
 */
@Composable
fun DropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    scrollState: ScrollState = rememberScrollState(),
    properties: PopupProperties = PopupProperties(focusable = true),
    shape: Shape = RoundedCornerShape(16.dp),
    containerColor: Color = Color.Unspecified,
    content: @Composable ColumnScope.() -> Unit,
) {
    MaterialDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        offset = offset,
        scrollState = scrollState,
        properties = properties,
        shape = shape,
        containerColor = containerColor.takeOrElse { resonaGlassPopupColor() },
        tonalElevation = 0.dp,
        border = resonaGlassEdge(),
        content = content,
    )
}

/** Material's SnackbarHost whose snackbars are glass (same signature, swapped in by import). */
@Composable
fun SnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    snackbar: @Composable (SnackbarData) -> Unit = { ResonaGlassSnackbar(it) },
) {
    MaterialSnackbarHost(hostState = hostState, modifier = modifier, snackbar = snackbar)
}

@Composable
fun ResonaGlassSnackbar(data: SnackbarData) {
    val shape = RoundedCornerShape(16.dp)
    Snackbar(
        snackbarData = data,
        modifier = Modifier.border(resonaGlassEdge(), shape),
        shape = shape,
        containerColor = resonaGlassPopupColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        actionColor = MaterialTheme.colorScheme.primary,
        dismissActionContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
