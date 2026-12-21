/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.liquid

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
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
 * organic ink blots that grow from random spots; the blots darken first and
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
            progress.animateTo(1f, tween(CoverInk.DURATION_MS, easing = LinearEasing))
        } else {
            progress.animateTo(1f, tween(CoverInk.FALLBACK_DURATION_MS))
        }
        holder.oldUrl = null
        delay(CoverInk.AFTER_HOLD_MS)
        currentAlpha.animateTo(0f, tween(CoverInk.AFTER_FADE_MS))
    }

    val shader =
        remember {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // A shader that fails to compile falls back to the plain fade instead of crashing.
                runCatching { RuntimeShader(CoverInk.AGSL) }.getOrNull()
            } else {
                null
            }
        }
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
    const val DURATION_MS = 900
    /** Time for the new cover to load before the blots open. */
    const val HOLD_MS = 40L
    const val FALLBACK_DURATION_MS = 320
    const val LOAD_TIMEOUT_MS = 650L
    /** How long the overlay keeps showing the new cover after the blots, then fades out. */
    const val AFTER_HOLD_MS = 450L
    const val AFTER_FADE_MS = 220

    // Ink blots: a few round blots at random spots grow with wobbly edges until they
    // cover the whole cover. No lattice noise (Pixel test 8: value noise showed hard
    // vertical edges on the device GPU).
    const val AGSL = """
uniform shader content;
uniform float2 size;
uniform float progress;
uniform float seed;

float rnd(float n) {
    return fract(sin(n * 12.9898 + seed * 78.233) * 43758.5453);
}

half4 main(float2 coord) {
    half4 old = content.eval(coord);
    float2 uv = coord / max(size, float2(1.0));
    // Distance to the nearest blot centre, in that blot's own (wobbly) radius.
    float d = 100.0;
    for (int i = 0; i < 9; i++) {
        float fi = float(i);
        // One blot per cell of a jittered 3x3 grid, so no corner is left far from a blot
        // (test 12: random spots left a corner that only faded out at the end).
        float gx = mod(fi, 3.0);
        float gy = floor(fi / 3.0);
        float2 c = float2(
            (gx + 0.5 + (rnd(fi * 3.1 + 1.0) - 0.5) * 0.7) / 3.0,
            (gy + 0.5 + (rnd(fi * 5.7 + 2.0) - 0.5) * 0.7) / 3.0);
        float r = 0.20 + 0.08 * rnd(fi * 7.3 + 3.0);
        float2 v = uv - c;
        float a = atan(v.y, v.x);
        // Round blots with an organic edge (test 9: shared sine wobble made diagonal streaks).
        float w = 1.0 + 0.07 * sin(a * 3.0 + fi * 1.7 + seed) + 0.035 * sin(a * 7.0 - fi * 2.3 + seed);
        d = min(d, length(v) / (r * w));
    }
    // Starts below zero, so nothing opens before the blots grow (test 9: early specks).
    // Grows evenly over the whole animation (test 10: it filled the cover in 1-2 frames).
    // Linear time, radius scaled so the blots meet at ~85 % (test 11: an ease-out curve
    // and a larger radius covered the cover within ~150 ms, then a corner lingered).
    // Covers ~5 / 20 / 63 / 95 % of the cover at 10 / 20 / 40 / 60 % of the time.
    float radius = progress * 1.85 - 0.05;
    // Narrow edge: no grey see-through seam or double exposure (test 9).
    float keep = smoothstep(radius, radius + 0.04, d);
    keep *= 1.0 - smoothstep(0.92, 1.0, progress);
    // No ink shade (test 10: it read as a grey halo on light covers).
    return half4(old.rgb * half(keep), old.a * half(keep));
}
"""
}
