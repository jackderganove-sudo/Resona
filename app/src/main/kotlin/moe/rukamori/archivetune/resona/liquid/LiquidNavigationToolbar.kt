/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 *
 * The tab pill follows Kyant0/AndroidLiquidGlass's LiquidBottomTabs
 * (catalog/components, Copyright 2025 Kyant0, Apache License 2.0): a glass pill,
 * a glass drop over the selected tab that can be dragged between tabs and
 * magnifies a tinted copy of the tabs. Layout (pill + separate search circle)
 * after Convx (GPL-3.0) and ArchiveTune's Apple Music navigation mode.
 */

package moe.rukamori.archivetune.resona.liquid

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.constants.NavigationBarMaxWidth
import moe.rukamori.archivetune.ui.screens.Screens
import kotlin.math.abs
import kotlin.math.sign

private val PillHeight = 64.dp
private val PillPadding = 4.dp
private val DropHeight = PillHeight - PillPadding * 2
private val CapsuleShape = RoundedCornerShape(percent = 50)

private val LocalLiquidTabScale = staticCompositionLocalOf { { 1f } }

/**
 * Floating Liquid Glass navigation: the main tabs in a glass pill with a glass
 * drop on the selected tab, search as a separate glass circle on the right.
 * Only used when [resonaLiquidActive] and the app backdrop is recorded.
 */
@Composable
fun LiquidNavigationToolbar(
    items: List<Screens>,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    isSelected: (Screens) -> Boolean,
    onItemClick: (Screens) -> Unit,
) {
    val tabs = remember(items) { items.filterNot { it == Screens.Search } }
    val hasSearch = Screens.Search in items
    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Horizontal)),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = NavigationBarMaxWidth)
                .fillMaxWidth()
                .height(PillHeight),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (tabs.isNotEmpty()) {
                LiquidTabs(
                    tabs = tabs,
                    backdrop = backdrop,
                    selectedIndex = tabs.indexOfFirst(isSelected),
                    onTabClick = { onItemClick(tabs[it]) },
                    modifier = Modifier.weight(1f),
                )
            }
            if (hasSearch) {
                LiquidSearchCircle(
                    backdrop = backdrop,
                    selected = isSelected(Screens.Search),
                    onClick = { onItemClick(Screens.Search) },
                )
            }
        }
    }
}

@Composable
private fun LiquidSearchCircle(
    backdrop: Backdrop,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val tint = resonaLiquidTint()
    val title = stringResource(Screens.Search.titleId)
    // Press animation like the tab pill (Emil 20.12.): the glass swells, leans a little
    // towards the finger and a light spot follows the touch.
    val pressScope = rememberCoroutineScope()
    val highlight = remember(pressScope) { InteractiveHighlight(pressScope) }
    Box(
        modifier = Modifier
            .size(PillHeight)
            .graphicsLayer {
                val progress = highlight.pressProgress
                val scale = 1f + 0.14f * progress
                scaleX = scale
                scaleY = scale
                val maxShift = 6.dp.toPx()
                translationX = (highlight.offset.x * 0.08f).coerceIn(-maxShift, maxShift) * progress
                translationY = (highlight.offset.y * 0.08f).coerceIn(-maxShift, maxShift) * progress
            }
            .resonaLiquidSurface(backdrop, CapsuleShape, tint)
            .then(highlight.modifier)
            .clip(CapsuleShape)
            .then(highlight.gestureModifier)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics {
                contentDescription = title
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        // Selected: the same light drop as on the tab pill, so search reads as active.
        if (selected) {
            Box(
                Modifier
                    .size(DropHeight)
                    .clip(CapsuleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)),
            )
        }
        Icon(
            painter = painterResource(if (selected) Screens.Search.iconIdActive else Screens.Search.iconIdInactive),
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(28.dp),
        )
    }
}

@Composable
private fun LiquidTabs(
    tabs: List<Screens>,
    backdrop: Backdrop,
    selectedIndex: Int,
    onTabClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint = resonaLiquidTint()
    val accent = MaterialTheme.colorScheme.primary
    val contentColor = MaterialTheme.colorScheme.onSurface
    val dropFill = contentColor.copy(alpha = 0.1f)
    val tabsCount = tabs.size
    val tabsBackdrop = rememberLayerBackdrop()
    val currentOnTabClick by rememberUpdatedState(onTabClick)
    val currentSelected by rememberUpdatedState(selectedIndex)

    BoxWithConstraints(modifier, contentAlignment = Alignment.CenterStart) {
        val density = LocalDensity.current
        val maxWidthPx = constraints.maxWidth.toFloat()
        val tabWidth = with(density) { (maxWidthPx - (PillPadding * 2).toPx()) / tabsCount }

        val offsetAnimation = remember { Animatable(0f) }
        val panelOffset by remember(density, maxWidthPx) {
            derivedStateOf {
                val fraction = (offsetAnimation.value / maxWidthPx).fastCoerceIn(-1f, 1f)
                with(density) { 4.dp.toPx() * fraction.sign * EaseOut.transform(abs(fraction)) }
            }
        }

        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val animationScope = rememberCoroutineScope()
        val dampedDragAnimation = remember(animationScope, tabsCount) {
            DampedDragAnimation(
                animationScope = animationScope,
                initialValue = selectedIndex.coerceAtLeast(0).toFloat(),
                valueRange = 0f..(tabsCount - 1).coerceAtLeast(1).toFloat(),
                visibilityThreshold = 0.001f,
                initialScale = 1f,
                pressedScale = 78f / 56f,
                onDragStarted = {},
                onDragStopped = {
                    val target = targetValue.fastRoundToInt().fastCoerceIn(0, tabsCount - 1)
                    // Dropping on another tab navigates there; otherwise the drop slides back.
                    animateToValue(target.toFloat())
                    if (target != currentSelected) currentOnTabClick(target)
                    animationScope.launch { offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f)) }
                },
                onDrag = { _, dragAmount ->
                    updateValue(
                        (targetValue + dragAmount.x / tabWidth * if (isLtr) 1f else -1f)
                            .fastCoerceIn(0f, (tabsCount - 1).toFloat()),
                    )
                    animationScope.launch { offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x) }
                },
            )
        }
        // The drop follows the selected tab (taps, back navigation, deep links).
        LaunchedEffect(dampedDragAnimation, selectedIndex) {
            if (selectedIndex >= 0 && dampedDragAnimation.targetValue != selectedIndex.toFloat()) {
                dampedDragAnimation.animateToValue(selectedIndex.toFloat())
            }
        }

        val interactiveHighlight = remember(animationScope, tabWidth) {
            InteractiveHighlight(
                animationScope = animationScope,
                position = { size, _ ->
                    Offset(
                        if (isLtr) (dampedDragAnimation.value + 0.5f) * tabWidth + panelOffset
                        else size.width - (dampedDragAnimation.value + 0.5f) * tabWidth + panelOffset,
                        size.height / 2f,
                    )
                },
            )
        }

        // The glass pill with the visible tabs.
        Row(
            Modifier
                .graphicsLayer { translationX = panelOffset }
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { CapsuleShape },
                    effects = {
                        vibrancy()
                        blur(ResonaLiquid.BLUR.toPx())
                        lens(ResonaLiquid.LENS_HEIGHT.toPx(), ResonaLiquid.LENS_AMOUNT.toPx(), depthEffect = true, chromaticAberration = true)
                    },
                    highlight = { ResonaLiquid.rim },
                    shadow = { ResonaLiquid.dropShadow },
                    innerShadow = { ResonaLiquid.edgeShadow },
                    layerBlock = {
                        val progress = dampedDragAnimation.pressProgress
                        val scale = lerp(1f, 1f + 16.dp.toPx() / size.width, progress)
                        scaleX = scale
                        scaleY = scale
                    },
                    onDrawSurface = { drawRect(tint.copy(alpha = ResonaLiquid.TINT_OPACITY)) },
                )
                .then(interactiveHighlight.modifier)
                .height(PillHeight)
                .fillMaxWidth()
                .padding(PillPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { index, screen ->
                LiquidTab(screen, index == selectedIndex, contentColor, accent) { onTabClick(index) }
            }
        }

        // An accent-tinted copy of the tabs, invisible itself: the drop magnifies it.
        CompositionLocalProvider(
            LocalLiquidTabScale provides { lerp(1f, 1.2f, dampedDragAnimation.pressProgress) },
        ) {
            Row(
                Modifier
                    .clearAndSetSemantics {}
                    .alpha(0f)
                    .layerBackdrop(tabsBackdrop)
                    .graphicsLayer { translationX = panelOffset }
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = { CapsuleShape },
                        effects = {
                            val progress = dampedDragAnimation.pressProgress
                            vibrancy()
                            blur(ResonaLiquid.BLUR.toPx())
                            lens(24.dp.toPx() * progress, 24.dp.toPx() * progress)
                        },
                        highlight = {
                            Highlight.Default.copy(alpha = dampedDragAnimation.pressProgress)
                        },
                        onDrawSurface = { drawRect(tint.copy(alpha = ResonaLiquid.TINT_OPACITY)) },
                    )
                    .height(DropHeight)
                    .fillMaxWidth()
                    .padding(horizontal = PillPadding)
                    .graphicsLayer(colorFilter = ColorFilter.tint(accent)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEachIndexed { index, screen ->
                    LiquidTab(screen, true, accent, accent) { onTabClick(index) }
                }
            }
        }

        // The glass drop over the selected tab; none while search (the circle) is active.
        if (selectedIndex >= 0) Box(
            Modifier
                .padding(horizontal = PillPadding)
                .graphicsLayer {
                    translationX =
                        if (isLtr) dampedDragAnimation.value * tabWidth + panelOffset
                        else size.width - (dampedDragAnimation.value + 1f) * tabWidth + panelOffset
                }
                .then(interactiveHighlight.gestureModifier)
                .then(dampedDragAnimation.modifier)
                .drawBackdrop(
                    backdrop = rememberCombinedBackdrop(backdrop, tabsBackdrop),
                    shape = { CapsuleShape },
                    effects = {
                        val progress = dampedDragAnimation.pressProgress
                        lens(10.dp.toPx() * progress, 14.dp.toPx() * progress, chromaticAberration = true)
                    },
                    highlight = { Highlight.Default.copy(alpha = dampedDragAnimation.pressProgress) },
                    shadow = { Shadow(alpha = dampedDragAnimation.pressProgress) },
                    innerShadow = {
                        val progress = dampedDragAnimation.pressProgress
                        InnerShadow(radius = 8.dp * progress, alpha = progress)
                    },
                    layerBlock = {
                        scaleX = dampedDragAnimation.scaleX
                        scaleY = dampedDragAnimation.scaleY
                        val velocity = dampedDragAnimation.velocity / 10f
                        scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                        scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                    },
                    onDrawSurface = {
                        val progress = dampedDragAnimation.pressProgress
                        drawRect(dropFill, alpha = 1f - progress)
                        drawRect(Color.Black.copy(alpha = 0.03f * progress))
                    },
                )
                .height(DropHeight)
                .fillMaxWidth(1f / tabsCount),
        )
    }
}

@Composable
private fun RowScope.LiquidTab(
    screen: Screens,
    selected: Boolean,
    color: Color,
    selectedColor: Color,
    onClick: () -> Unit,
) {
    val scale = LocalLiquidTabScale.current
    val title = stringResource(screen.titleId)
    Column(
        Modifier
            .clip(CapsuleShape)
            .clickable(interactionSource = null, indication = null, role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected }
            .fillMaxHeight()
            .weight(1f)
            .graphicsLayer {
                val s = scale()
                scaleX = s
                scaleY = s
            },
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(if (selected) screen.iconIdActive else screen.iconIdInactive),
            contentDescription = null,
            tint = if (selected) selectedColor else color,
            modifier = Modifier.size(26.dp),
        )
        Text(
            text = title,
            color = if (selected) selectedColor else color,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}
