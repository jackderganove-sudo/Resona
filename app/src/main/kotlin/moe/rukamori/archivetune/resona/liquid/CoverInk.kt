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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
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
    // Keep drawing the current cover opaque, also outside a change, so a pager that jumps
    // underneath on "next" never shows through (big player, Pixel test 7). Off while the
    // user drags the pager and when an animated canvas cover plays underneath.
    holdCurrent: Boolean = false,
    // The user swiped to the new cover himself: no blots, the pager already showed it.
    skipTransition: Boolean = false,
    // Loaded invisibly ahead of time (next song's cover), so the blots can start at once.
    preloadUrl: String? = null,
) {
    val animationsDisabled = LocalAnimationsDisabled.current
    val holder = remember { CoverInkHolder(key, imageUrl) }
    val progress = remember { Animatable(1f) }
    // The new cover is drawn by the overlay itself during the change and a little after
    // it, so a pager that is still jumping/scrolling underneath never shows through
    // (Pixel test 6: blank frames and blots opening onto an empty area in the big player).
    val currentAlpha = remember { Animatable(0f) }
    // Bumped on every song change so the effect below restarts.
    var generation by remember { mutableStateOf(0) }

    // Detect the song change during composition, so this very frame already draws the
    // old cover on top (Pixel test 2: a LaunchedEffect let the new cover flash for 2-6 frames).
    if (key != holder.key) {
        val previous = holder.url
        holder.key = key
        holder.url = imageUrl
        if (!animationsDisabled && !skipTransition && previous != null) {
            holder.oldUrl = previous
            holder.seed = Random.nextFloat() * 50f
            holder.loadedUrl = null
            // Until the effect below has reset the progress, draw the old cover whole
            // (Pixel test 8: the new cover flashed for ~3 frames on every "next").
            holder.starting = true
            generation++
        }
    } else if (imageUrl != null && imageUrl != holder.url) {
        // Same song, URL arrives late or is upgraded (thumbnail swap): follow it.
        holder.url = imageUrl
    }

    LaunchedEffect(generation) {
        if (holder.oldUrl == null) return@LaunchedEffect
        progress.snapTo(0f)
        currentAlpha.snapTo(1f)
        holder.starting = false
        // Wait (up to 0.65 s; Pixel test 4: 1.2 s left the old cover too long) until the new cover is loaded, so the blots never open onto
        // an empty box (Pixel test 2).
        // The mini player's URL arrives a frame after the song id (Pixel test 4: blots
        // opened onto an empty circle), so wait for a URL that differs from the old one.
        val ready =
            withTimeoutOrNull(CoverInk.LOAD_TIMEOUT_MS) {
                snapshotFlow { holder.url != holder.oldUrl && holder.loadedUrl != null && holder.loadedUrl == holder.url }
                    .first { it }
            }
        if (ready == null && holder.url == holder.oldUrl) {
            // Same cover on the next song: nothing to reveal.
            holder.oldUrl = null
            progress.snapTo(1f)
            currentAlpha.snapTo(0f)
            return@LaunchedEffect
        }
        delay(CoverInk.HOLD_MS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            progress.animateTo(1f, tween(CoverInk.DURATION_MS, easing = FastOutSlowInEasing))
        } else {
            progress.animateTo(1f, tween(CoverInk.FALLBACK_DURATION_MS))
        }
        holder.oldUrl = null
        delay(CoverInk.AFTER_HOLD_MS)
        currentAlpha.animateTo(0f, tween(CoverInk.AFTER_FADE_MS))
    }

    val shader = remember { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) RuntimeShader(CoverInk.AGSL) else null }
    val oldUrl = holder.oldUrl
    val currentUrl = holder.url
    // Both images stay composed by URL: the current one invisibly, so it is already loaded
    // when it becomes the old cover on the next change, and its load tells when to start.
    if (preloadUrl != null && preloadUrl != currentUrl && preloadUrl != oldUrl) {
        androidx.compose.runtime.key("preload", preloadUrl) {
            AsyncImage(
                model = preloadUrl,
                contentDescription = null,
                contentScale = contentScale,
                modifier = modifier.fillMaxSize().graphicsLayer { alpha = 0f },
            )
        }
    }
    // The new cover first, the old cover with the blots on top of it.
    for (url in listOfNotNull(currentUrl.takeIf { it != oldUrl }, oldUrl)) {
        androidx.compose.runtime.key(url) {
            val isOld = url == oldUrl
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = contentScale,
                onSuccess = { if (url == holder.url) holder.loadedUrl = url },
                modifier =
                    modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            if (!isOld) {
                                alpha = if (holdCurrent) 1f else currentAlpha.value
                                renderEffect = null
                                return@graphicsLayer
                            }
                            val p = if (holder.starting) 0f else progress.value
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null) {
                                alpha = 1f
                                shader.setFloatUniform("size", size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f))
                                shader.setFloatUniform("progress", p)
                                shader.setFloatUniform("seed", holder.seed)
                                renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
                            } else {
                                alpha = 1f - p
                            }
                        },
            )
        }
    }
}

/** Plain state of one cover box; Compose state where the UI must follow it. */
private class CoverInkHolder(
    var key: Any?,
    url: String?,
) {
    var url by mutableStateOf(url)
    var oldUrl by mutableStateOf<String?>(null)
    var loadedUrl by mutableStateOf<String?>(null)
    var seed by mutableStateOf(0f)
    var starting by mutableStateOf(false)
}

private object CoverInk {
    const val DURATION_MS = 950
    /** Time for the new cover to load before the blots open. */
    const val HOLD_MS = 40L
    const val FALLBACK_DURATION_MS = 320
    const val LOAD_TIMEOUT_MS = 650L
    /** How long the overlay keeps showing the new cover after the blots, then fades out. */
    const val AFTER_HOLD_MS = 450L
    const val AFTER_FADE_MS = 220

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
    float keep = smoothstep(front - 0.20, front - 0.08, field);
    // Soft ink just behind the front, before the hole opens (Pixel test 8: the old
    // 0.88 darkening read as black shadows with hard edges).
    float ink = 1.0 - smoothstep(front - 0.10, front + 0.06, field);
    half3 rgb = old.rgb * half(1.0 - 0.45 * ink);
    return half4(rgb * half(keep), old.a * half(keep));
}
"""
}
