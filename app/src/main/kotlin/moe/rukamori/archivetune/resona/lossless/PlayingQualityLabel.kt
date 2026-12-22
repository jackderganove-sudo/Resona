/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.lossless

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import moe.rukamori.archivetune.LocalAnimationsDisabled
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.playback.SmartMixStatus

private const val SWEEP_MS = 1300
private const val REST_MS = 1700L
private val GLOW_BLEED = 14.dp

/**
 * Glowing "Lossless" (or codec and bitrate) of the song playing now; empty while the quality is
 * unknown. While Smart Mix crossfades it is hidden, because the "Mixing" label uses the same place,
 * unless [showWhileMixing] is set (layouts with an own chip for the quality).
 */
@Composable
fun ResonaPlayingQuality(
    color: Color,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.labelMedium,
    showWhileMixing: Boolean = false,
) {
    val connection = LocalPlayerConnection.current ?: return
    val format by connection.currentFormat.collectAsStateWithLifecycle(initialValue = null)
    val metadata by connection.mediaMetadata.collectAsStateWithLifecycle()
    val isPlaying by connection.isPlaying.collectAsStateWithLifecycle()
    val mixStatus by connection.service.smartMixStatus.collectAsStateWithLifecycle()
    val duration = metadata?.duration ?: 0
    val label =
        remember(format, metadata?.id, duration) {
            // Right after a song change the format still belongs to the previous song.
            format?.takeIf { it.id == metadata?.id }?.let {
                PlayingQuality.label(it.mimeType, it.codecs, it.bitrate, it.contentLength, duration)
            }
        }
    if (label == null || (!showWhileMixing && mixStatus is SmartMixStatus.Mixing)) return
    ResonaGlowText(
        text = label,
        color = color,
        style = style.copy(fontWeight = FontWeight.Bold),
        animate = isPlaying && !LocalAnimationsDisabled.current,
        modifier = modifier.testTag("player_quality"),
    )
}

/**
 * Text with a soft glow and a light sweeping over the letters. The sweep only redraws (no
 * recomposition) and rests between two passes, because this label is visible for the whole song.
 */
@Composable
private fun ResonaGlowText(
    text: String,
    color: Color,
    style: TextStyle,
    animate: Boolean,
    modifier: Modifier = Modifier,
) {
    val sweep = remember { Animatable(0f) }
    LaunchedEffect(animate) {
        sweep.snapTo(0f)
        while (animate) {
            sweep.animateTo(1f, tween(SWEEP_MS, easing = LinearEasing))
            sweep.snapTo(0f)
            delay(REST_MS)
        }
    }
    Text(
        text = text,
        color = color.copy(alpha = if (animate) 0.7f else 0.9f),
        style = style.copy(shadow = Shadow(color = color.copy(alpha = 0.75f), blurRadius = 14f)),
        maxLines = 1,
        modifier =
            modifier
                .bleed(GLOW_BLEED)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val progress = sweep.value
                    if (progress > 0f) {
                        val center = (progress * 2f - 0.5f) * size.width
                        val half = size.width * 0.35f
                        drawRect(
                            brush =
                                Brush.linearGradient(
                                    colors = listOf(color.copy(alpha = 0f), color.copy(alpha = 1f), color.copy(alpha = 0f)),
                                    start = Offset(center - half, 0f),
                                    end = Offset(center + half, 0f),
                                ),
                            blendMode = BlendMode.SrcAtop,
                        )
                    }
                }.padding(GLOW_BLEED),
    )
}

/** The content may draw [margin] beyond the space it takes: the layer above would cut the glow off at the letters. */
private fun Modifier.bleed(margin: Dp): Modifier =
    layout { measurable, constraints ->
        val px = margin.roundToPx()
        val placeable = measurable.measure(constraints.offset(2 * px, 2 * px))
        layout(constraints.constrainWidth(placeable.width - 2 * px), constraints.constrainHeight(placeable.height - 2 * px)) {
            placeable.place(-px, -px)
        }
    }
