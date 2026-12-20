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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalAnimationsDisabled
import kotlin.random.Random

/**
 * Cover change "ink" transition (look after DrizL Music, own implementation):
 * when [key] (the playing song) changes, the last frame of the old cover stays on
 * top and dissolves in organic ink blots that grow from left to right; the blots
 * darken first and then open onto the new cover. Works on any cover container,
 * whatever it draws (pager, AsyncImage, canvas), because it freezes the drawn frame.
 *
 * Android 13+ (AGSL); older devices get a short crossfade. Off when the app's
 * animations are disabled.
 */
@Composable
fun Modifier.resonaCoverInk(key: Any?): Modifier =
    this then CoverInkElement(key = key, enabled = !LocalAnimationsDisabled.current)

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

private data class CoverInkElement(
    val key: Any?,
    val enabled: Boolean,
) : ModifierNodeElement<CoverInkNode>() {
    override fun create() = CoverInkNode(key, enabled)

    override fun update(node: CoverInkNode) {
        node.key = key
        node.enabled = enabled
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "resonaCoverInk"
        properties["key"] = key
    }
}

private class CoverInkNode(
    var key: Any?,
    var enabled: Boolean,
) : Modifier.Node(),
    DrawModifierNode {
    private var live: GraphicsLayer? = null
    private var frozen: GraphicsLayer? = null
    private var hasLiveFrame = false
    private var drawnKey: Any? = null
    private var progress = Animatable(1f)
    private var seed = 0f
    private var job: Job? = null
    private var shader: RuntimeShader? = null

    override fun onAttach() {
        val context = requireGraphicsContext()
        live = context.createGraphicsLayer()
        frozen = context.createGraphicsLayer()
        hasLiveFrame = false
        drawnKey = key
    }

    override fun onDetach() {
        job?.cancel()
        val context = requireGraphicsContext()
        live?.let(context::releaseGraphicsLayer)
        frozen?.let(context::releaseGraphicsLayer)
        live = null
        frozen = null
        hasLiveFrame = false
    }

    override fun ContentDrawScope.draw() {
        val current = live
        val old = frozen
        if (current == null || old == null || size.width <= 0f || size.height <= 0f) {
            drawContent()
            return
        }

        if (key != drawnKey) {
            if (enabled && hasLiveFrame) {
                // The live layer still holds the last frame of the old song: freeze it.
                live = old
                frozen = current
                seed = Random.nextFloat() * 50f
                startTransition()
            }
            drawnKey = key
        }

        val target = live ?: return
        target.record { this@draw.drawContent() }
        hasLiveFrame = true
        drawLayer(target)

        val p = progress.value
        val oldFrame = frozen
        if (p < 1f && oldFrame != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                oldFrame.alpha = 1f
                oldFrame.renderEffect = inkEffect(p)
            } else {
                oldFrame.renderEffect = null
                oldFrame.alpha = 1f - p
            }
            drawLayer(oldFrame)
        }
    }

    private fun startTransition() {
        job?.cancel()
        // A fresh Animatable at 0 so this very frame already draws the old cover on top.
        val anim = Animatable(0f)
        progress = anim
        job =
            coroutineScope.launch {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    delay(CoverInk.HOLD_MS)
                    anim.animateTo(1f, tween(CoverInk.DURATION_MS, easing = FastOutSlowInEasing))
                } else {
                    anim.animateTo(1f, tween(CoverInk.FALLBACK_DURATION_MS))
                }
            }
    }

    private fun ContentDrawScope.inkEffect(p: Float): androidx.compose.ui.graphics.RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val s = shader ?: RuntimeShader(CoverInk.AGSL).also { shader = it }
        s.setFloatUniform("size", size.width, size.height)
        s.setFloatUniform("progress", p)
        s.setFloatUniform("seed", seed)
        return RenderEffect.createRuntimeShaderEffect(s, "content").asComposeRenderEffect()
    }
}
