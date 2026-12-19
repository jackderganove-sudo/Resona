/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 *
 * Adapted from Kyant0/AndroidLiquidGlass's LiquidSlider (catalog/components,
 * Copyright 2025 Kyant0, Apache License 2.0): at rest a solid capsule thumb; while
 * pressed it grows into a glass lens that magnifies and refracts the track, with a
 * colour fringe at its edge. Changes for Resona: player colours, a finished
 * callback for seeking, accessibility, no page backdrop needed.
 */

package moe.rukamori.archivetune.resona.liquid

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import kotlinx.coroutines.flow.collectLatest

private val Capsule = RoundedCornerShape(percent = 50)

@Composable
fun ResonaLiquidSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    activeColor: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier,
    trackHeight: Dp = 6.dp,
    thumbColor: Color = Color.White,
) {
    val range = if (valueRange.endInclusive > valueRange.start) valueRange else valueRange.start..(valueRange.start + 1f)
    val currentValue by rememberUpdatedState(value.coerceIn(range))
    val currentOnChange by rememberUpdatedState(onValueChange)
    val currentOnFinished by rememberUpdatedState(onValueChangeFinished)
    val trackBackdrop = rememberLayerBackdrop()

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(32.dp)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(currentValue, range)
                setProgress { target ->
                    currentOnChange(target.coerceIn(range))
                    currentOnFinished()
                    true
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val trackWidth = constraints.maxWidth
        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val animationScope = rememberCoroutineScope()
        var didDrag by remember { mutableStateOf(false) }
        var downX by remember { mutableStateOf(0f) }
        val span = range.endInclusive - range.start
        fun valueAt(x: Float): Float {
            val delta = span * (x / trackWidth)
            return (if (isLtr) range.start + delta else range.endInclusive - delta).coerceIn(range)
        }
        val dampedDragAnimation = remember(animationScope, range) {
            DampedDragAnimation(
                animationScope = animationScope,
                initialValue = currentValue,
                valueRange = range,
                visibilityThreshold = span / 1000f,
                initialScale = 1f,
                pressedScale = 1.5f,
                // The whole slider takes the gesture (the thumb alone is small): a touch away
                // from the thumb first moves it there, a touch without movement is a tap.
                onDragStarted = { position ->
                    didDrag = false
                    downX = position.x
                    val thumbX = trackWidth * progress.let { if (isLtr) it else 1f - it }
                    if (kotlin.math.abs(position.x - thumbX) > trackWidth * 0.06f) {
                        val target = valueAt(position.x)
                        updateValue(target)
                        currentOnChange(target)
                    }
                },
                onDragStopped = {
                    if (!didDrag) {
                        val target = valueAt(downX)
                        animateToValue(target)
                        currentOnChange(target)
                    } else {
                        currentOnChange(targetValue)
                    }
                    currentOnFinished()
                },
                onDrag = { _, dragAmount ->
                    if (!didDrag) didDrag = dragAmount.x != 0f
                    val delta = span * (dragAmount.x / trackWidth)
                    val next = (if (isLtr) targetValue + delta else targetValue - delta).coerceIn(range)
                    updateValue(next)
                    currentOnChange(next)
                },
            )
        }
        LaunchedEffect(dampedDragAnimation) {
            snapshotFlow { currentValue }
                .collectLatest { v ->
                    if (!dampedDragAnimation.isPressed && dampedDragAnimation.targetValue != v) {
                        dampedDragAnimation.updateValue(v)
                    }
                }
        }

        Box(Modifier.layerBackdrop(trackBackdrop)) {
            Box(
                Modifier
                    .clip(Capsule)
                    .background(inactiveColor)
                    .height(trackHeight)
                    .fillMaxWidth(),
            )
            Box(
                Modifier
                    .clip(Capsule)
                    .background(activeColor)
                    .height(trackHeight)
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val width = (constraints.maxWidth * dampedDragAnimation.progress.fastCoerceIn(0f, 1f)).fastRoundToInt()
                        layout(width, placeable.height) { placeable.place(0, 0) }
                    },
            )
        }

        Box(
            Modifier
                .graphicsLayer {
                    translationX =
                        (-size.width / 2f + trackWidth * dampedDragAnimation.progress)
                            .fastCoerceIn(-size.width / 4f, trackWidth - size.width * 3f / 4f) * if (isLtr) 1f else -1f
                }
                .drawBackdrop(
                    backdrop = rememberBackdrop(trackBackdrop) { drawBackdrop ->
                        val progress = dampedDragAnimation.pressProgress
                        scale(lerp(2f / 3f, 1f, progress), lerp(0f, 1f, progress)) { drawBackdrop() }
                    },
                    shape = { Capsule },
                    effects = {
                        val progress = dampedDragAnimation.pressProgress
                        blur(8.dp.toPx() * (1f - progress))
                        lens(10.dp.toPx() * progress, 14.dp.toPx() * progress, chromaticAberration = true)
                    },
                    highlight = {
                        val progress = dampedDragAnimation.pressProgress
                        Highlight.Ambient.copy(
                            width = Highlight.Ambient.width / 1.5f,
                            blurRadius = Highlight.Ambient.blurRadius / 1.5f,
                            alpha = progress,
                        )
                    },
                    shadow = { Shadow(radius = 4.dp, color = Color.Black.copy(alpha = 0.08f)) },
                    innerShadow = {
                        val progress = dampedDragAnimation.pressProgress
                        InnerShadow(radius = 4.dp * progress, alpha = progress)
                    },
                    layerBlock = {
                        scaleX = dampedDragAnimation.scaleX
                        scaleY = dampedDragAnimation.scaleY
                        val velocity = dampedDragAnimation.velocity / 10f
                        scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                        scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                    },
                    onDrawSurface = {
                        drawRect(thumbColor.copy(alpha = 1f - dampedDragAnimation.pressProgress))
                    },
                )
                .size(40.dp, 24.dp),
        )

        // Gesture surface over the whole slider.
        Box(
            Modifier
                .matchParentSize()
                .then(dampedDragAnimation.modifier),
        )
    }
}
