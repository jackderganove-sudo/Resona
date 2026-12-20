/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.liquid

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import moe.rukamori.archivetune.LocalAnimationsDisabled
import kotlin.random.Random

/**
 * Cover change "ink" transition (look after DrizL Music, own implementation).
 * Put it as the last child of a (clipped) cover box: when [key] (the playing
 * song) changes, the previous cover image is drawn on top and dissolves in
 * organic ink blots that grow from left to right; the blots darken first and
 * then open onto the new cover underneath.
 *
 * The old cover is drawn again from its URL (Coil's memory cache), not frozen
 * from the screen: freezing a recorded frame kept references to live children
 * and broke the animated (video) covers (Pixel test 1, 20.12.).
 *
 * Android 13+ (AGSL); older devices get a short fade. Nothing when the app's
 * animations are disabled.
 */
@Composable
fun ResonaCoverInkOverlay(
    key: Any?,
    imageUrl: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val animationsDisabled = LocalAnimationsDisabled.current
    var lastKey by remember { mutableStateOf(key) }
    var lastUrl by remember { mutableStateOf(imageUrl) }
    var oldUrl by remember { mutableStateOf<String?>(null) }
    var seed by remember { mutableStateOf(0f) }
    val progress = remember { Animatable(1f) }

    // Same song, URL upgraded (e.g. higher resolution): just remember it.
    if (key == lastKey && imageUrl != lastUrl && imageUrl != null) lastUrl = imageUrl

    LaunchedEffect(key) {
        if (key == lastKey) return@LaunchedEffect
        val previous = lastUrl
        lastKey = key
        lastUrl = imageUrl
        if (animationsDisabled || previous == null || previous == imageUrl) {
            oldUrl = null
            return@LaunchedEffect
        }
        oldUrl = previous
        seed = Random.nextFloat() * 50f
        progress.snapTo(0f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            delay(CoverInk.HOLD_MS)
            progress.animateTo(1f, tween(CoverInk.DURATION_MS, easing = FastOutSlowInEasing))
        } else {
            progress.animateTo(1f, tween(CoverInk.FALLBACK_DURATION_MS))
        }
        oldUrl = null
    }

    val url = oldUrl ?: return
    val shader = remember { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) RuntimeShader(CoverInk.AGSL) else null }
    AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = contentScale,
        modifier =
            modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = progress.value
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null) {
                        shader.setFloatUniform("size", size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f))
                        shader.setFloatUniform("progress", p)
                        shader.setFloatUniform("seed", seed)
                        renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
                    } else {
                        alpha = 1f - p
                    }
                },
    )
}

private object CoverInk {
    const val DURATION_MS = 950
    /** Time for the new cover to load before the blots open. */
    const val HOLD_MS = 90L
    const val FALLBACK_DURATION_MS = 320

    const val AGSL = """
uniform shader content;
uniform float2 size;
uniform float progress;
uniform float seed;

float hash(float2 p) {
    p = fract(p * float2(123.34, 456.21) + seed);
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float noise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    float a = hash(i);
    float b = hash(i + float2(1.0, 0.0));
    float c = hash(i + float2(0.0, 1.0));
    float d = hash(i + float2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float fbm(float2 p) {
    float v = 0.0;
    float amp = 0.5;
    for (int i = 0; i < 4; i++) {
        v += amp * noise(p);
        p *= 2.03;
        amp *= 0.5;
    }
    return v;
}

half4 main(float2 coord) {
    half4 old = content.eval(coord);
    float2 uv = coord / max(size.x, 1.0);
    // Blot field: noise plus a left-to-right sweep, so the blots travel across the cover.
    float field = fbm(uv * 3.2) * 0.62 + (coord.x / max(size.x, 1.0)) * 0.38;
    float front = progress * 1.32 - 0.08;
    // 0 inside the opened holes (new cover shows), 1 where the old cover remains.
    float keep = smoothstep(front - 0.17, front - 0.10, field);
    // Dark ink just behind the front, before the hole opens.
    float ink = 1.0 - smoothstep(front - 0.05, front + 0.02, field);
    half3 rgb = old.rgb * half(1.0 - 0.88 * ink);
    return half4(rgb * half(keep), old.a * half(keep));
}
"""
}
