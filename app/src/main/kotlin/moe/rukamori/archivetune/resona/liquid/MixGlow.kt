/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.liquid

import android.graphics.BlurMaskFilter
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import moe.rukamori.archivetune.LocalAnimationsDisabled
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.playback.SmartMixStatus

/**
 * Song change glow (look after DrizL Music): while Smart Mix crossfades two songs,
 * and briefly after any song change, the progress bar glows and a shimmering
 * "Mixing" label shows under it.
 */
private object MixGlow {
    const val PULSE_MS = 1400L
    const val FADE_MS = 450
}

/** True while Smart Mix is crossfading into the next song. */
@Composable
fun resonaSmartMixing(): Boolean {
    val connection = LocalPlayerConnection.current ?: return false
    val status by connection.service.smartMixStatus.collectAsState()
    return status is SmartMixStatus.Mixing
}

/** 0..1 glow strength for the progress bar: on while mixing and for a moment after a song change. */
@Composable
fun rememberResonaMixGlow(): State<Float> {
    val connection = LocalPlayerConnection.current
    val mixing = resonaSmartMixing()
    val animationsDisabled = LocalAnimationsDisabled.current
    val metadata = connection?.mediaMetadata?.collectAsState()?.value
    val songId = metadata?.id
    var pulse by remember { mutableStateOf(false) }
    var lastId by remember { mutableStateOf(songId) }
    LaunchedEffect(songId) {
        if (songId == lastId) return@LaunchedEffect
        lastId = songId
        pulse = true
        delay(MixGlow.PULSE_MS)
        pulse = false
    }
    return animateFloatAsState(
        targetValue = if (!animationsDisabled && (mixing || pulse)) 1f else 0f,
        animationSpec = tween(MixGlow.FADE_MS),
        label = "resonaMixGlow",
    )
}

/** Soft white glow along the horizontal centre line (the slider track) behind the content. */
fun Modifier.resonaMixGlow(
    glow: () -> Float,
    color: Color = Color.White,
): Modifier =
    drawBehind {
        val g = glow()
        if (g <= 0.01f) return@drawBehind
        val cy = size.height / 2f
        val half = 3.dp.toPx()
        val radius = half
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            paint.color = color.copy(alpha = 0.85f * g).toArgb()
            paint.maskFilter = BlurMaskFilter(14.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
            native.drawRoundRect(0f, cy - half * 1.6f, size.width, cy + half * 1.6f, radius, radius, paint)
            paint.maskFilter = null
            paint.color = color.copy(alpha = 0.7f * g).toArgb()
            native.drawRoundRect(0f, cy - half, size.width, cy + half, radius, radius, paint)
        }
    }

/** Label whose letters light up in a sweeping shimmer, with a soft glow. */
@Composable
fun ResonaShimmerText(
    text: String,
    color: Color,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    var width by remember { mutableFloatStateOf(1f) }
    val transition = rememberInfiniteTransition(label = "resonaShimmer")
    val sweep by transition.animateFloat(
        initialValue = -0.5f,
        targetValue = 1.5f,
        animationSpec = infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart),
        label = "resonaShimmerSweep",
    )
    val center = sweep * width
    val brush =
        Brush.linearGradient(
            colors = listOf(color.copy(alpha = 0.55f), Color.White, color.copy(alpha = 0.55f)),
            start = Offset(center - width * 0.35f, 0f),
            end = Offset(center + width * 0.35f, 0f),
        )
    Text(
        text = text,
        style =
            style.copy(
                brush = brush,
                shadow = Shadow(color = Color.White.copy(alpha = 0.75f), blurRadius = 14f),
            ),
        maxLines = 1,
        modifier = modifier.onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) },
    )
}
