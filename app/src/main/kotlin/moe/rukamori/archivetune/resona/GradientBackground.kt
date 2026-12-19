/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.size.Size
import coil3.toBitmap
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.ui.player.CanvasArtworkPlaybackCache
import moe.rukamori.archivetune.utils.rememberEnumPreference
import moe.rukamori.archivetune.utils.rememberPreference
import kotlin.coroutines.cancellation.CancellationException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Player background, never video (Resona, same as the iPad). CANVAS: the
 * song's canvas clip is sampled into a colour timeline (eight 24×24 frames,
 * decoded once) that plays in step with the clip — songs without a canvas
 * get the animated cover; COVER: slowly flowing cover colours;
 * COVER_ANIMATED (round 15): slowly turning, heavily blurred cover for every
 * song; STATIC: cover colours, still.
 */
enum class ResonaGradientMode {
    /** ArchiveTune's animated glow (six drifting colour lights); default (Emil, 18.12.2026). */
    GLOW_ANIMATED,
    CANVAS,
    COVER,
    COVER_ANIMATED,
    STATIC,
    ;

    /** The ArchiveTune player background style this mode is drawn with. */
    val playerBackgroundStyle: moe.rukamori.archivetune.constants.PlayerBackgroundStyle
        get() =
            if (this == GLOW_ANIMATED) {
                moe.rukamori.archivetune.constants.PlayerBackgroundStyle.GLOW_ANIMATED
            } else {
                moe.rukamori.archivetune.constants.PlayerBackgroundStyle.GRADIENT
            }

    companion object {
        val Default = GLOW_ANIMATED

        fun fromPreference(value: String?): ResonaGradientMode =
            entries.firstOrNull { it.name == value } ?: Default
    }
}

val ResonaGradientModeKey = stringPreferencesKey("resona_player_gradient")

/** Same rules as the iPad's CanvasColorQuantizer (ARGB ints instead of BGRA bytes). */
object ResonaColorQuantizer {
    data class Rgb(val r: Double, val g: Double, val b: Double) {
        val max get() = max(r, max(g, b))
        val min get() = min(r, min(g, b))
        val saturation get() = if (max <= 0) 0.0 else (max - min) / max
        val luminance get() = 0.2126 * r + 0.7152 * g + 0.0722 * b
        fun mix(o: Rgb, t: Double) = Rgb(r + (o.r - r) * t, g + (o.g - g) * t, b + (o.b - b) * t)
        fun toColor() = Color(r.toFloat().coerceIn(0f, 1f), g.toFloat().coerceIn(0f, 1f), b.toFloat().coerceIn(0f, 1f))
    }

    fun dominant(argb: IntArray): List<Rgb> {
        class Bucket { var r = 0.0; var g = 0.0; var b = 0.0; var n = 0.0 }
        val buckets = HashMap<Int, Bucket>()
        for (p in argb) {
            val r = (p shr 16 and 0xFF) / 255.0
            val g = (p shr 8 and 0xFF) / 255.0
            val b = (p and 0xFF) / 255.0
            val key = ((r * 15).toInt() shl 8) or ((g * 15).toInt() shl 4) or (b * 15).toInt()
            val bucket = buckets.getOrPut(key) { Bucket() }
            bucket.r += r; bucket.g += g; bucket.b += b; bucket.n += 1
        }
        val ranked = buckets.values.map { Rgb(it.r / it.n, it.g / it.n, it.b / it.n) to it.n }
            .map { (rgb, n) -> rgb to n * (0.25 + rgb.saturation) * (if (rgb.max < 0.08) 0.2 else 1.0) }
            .sortedByDescending { it.second }
        val picked = ArrayList<Rgb>()
        for ((rgb, _) in ranked) {
            if (picked.size >= 4) break
            if (picked.all { abs(it.r - rgb.r) + abs(it.g - rgb.g) + abs(it.b - rgb.b) > 0.12 }) picked += rgb
        }
        if (picked.isEmpty()) return emptyList()
        val first = picked.first()
        while (picked.size < 4) picked += picked[0].mix(first, 0.3)
        return picked.sortedByDescending { it.luminance }
    }

    /** Keeps white text readable: brightness 0.12…0.62, saturation ≤ 0.85. */
    fun readable(colors: List<Rgb>): List<Rgb> = colors.map { c ->
        val v = c.max
        val s = c.saturation
        val targetV = v.coerceIn(0.12, 0.62)
        val targetS = min(s, 0.85)
        if (v <= 0) return@map Rgb(targetV, targetV, targetV)
        // Scale value, then pull towards grey for saturation.
        val scaled = Rgb(c.r / v * targetV, c.g / v * targetV, c.b / v * targetV)
        val grey = Rgb(targetV, targetV, targetV)
        if (s <= targetS || s == 0.0) scaled else grey.mix(scaled, targetS / s)
    }
}

object CanvasColorTimeline {
    data class Timeline(val frames: List<List<Color>>, val durationMs: Long)

    private val cache = ConcurrentHashMap<String, Timeline>()
    private const val FRAMES = 8
    private const val SIDE = 24

    suspend fun forMedia(mediaId: String): Timeline? {
        cache[mediaId]?.let { return it }
        val timeline = withContext(Dispatchers.IO) {
            runCatching {
                val artwork = CanvasArtworkPlaybackCache.get(mediaId, preferCachedOnly = false) ?: return@runCatching null
                val url = artwork.videoUrl ?: artwork.preferredAnimationUrl ?: return@runCatching null
                build(url)
            }.getOrNull()
        } ?: return null
        cache[mediaId] = timeline
        return timeline
    }

    private fun build(url: String): Timeline? {
        val retriever = MediaMetadataRetriever()
        try {
            if (url.startsWith("http")) retriever.setDataSource(url, emptyMap()) else retriever.setDataSource(url.removePrefix("file://"))
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
            if (durationMs <= 0) return null
            val frames = (0 until FRAMES).mapNotNull { i ->
                val timeUs = durationMs * 1000 * i / FRAMES
                val bitmap =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, SIDE, SIDE)
                    } else {
                        retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { Bitmap.createScaledBitmap(it, SIDE, SIDE, true) }
                    } ?: return@mapNotNull null
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                val colors = ResonaColorQuantizer.readable(ResonaColorQuantizer.dominant(pixels))
                colors.takeIf { it.size == 4 }?.map { it.toColor() }
            }
            return if (frames.size >= 2) Timeline(frames, durationMs) else null
        } finally {
            runCatching { retriever.release() }
        }
    }
}

private fun Context.powerSave(): Boolean = (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true

/**
 * The cover, small (96 px) and blurred once in software, so drawing it
 * full screen every frame is only a scaled, rotated bitmap — no per-frame
 * blur (RenderEffect) needed.
 */
object BlurredCoverCache {
    private const val SIDE = 96
    private const val RADIUS = 7
    private val cache = LruCache<String, ImageBitmap>(4)

    suspend fun load(context: Context, url: String): ImageBitmap? {
        cache.get(url)?.let { return it }
        val bitmap =
            withContext(Dispatchers.IO) {
                try {
                    val result =
                        context.imageLoader.execute(
                            ImageRequest
                                .Builder(context)
                                .data(url)
                                .size(Size(SIDE, SIDE))
                                .allowHardware(false)
                                .build(),
                        )
                    result.image?.toBitmap()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            } ?: return null
        val blurred =
            withContext(Dispatchers.Default) {
                val scaled = Bitmap.createScaledBitmap(bitmap, SIDE, SIDE, true)
                val pixels = IntArray(SIDE * SIDE)
                scaled.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
                repeat(3) { boxBlur(pixels, SIDE, SIDE, RADIUS) }
                Bitmap.createBitmap(pixels, SIDE, SIDE, Bitmap.Config.ARGB_8888).asImageBitmap()
            }
        cache.put(url, blurred)
        return blurred
    }

    /** One separable box-blur pass (three passes ≈ Gaussian), edges clamped. */
    internal fun boxBlur(pixels: IntArray, w: Int, h: Int, r: Int) {
        val tmp = IntArray(pixels.size)
        blurLine(pixels, tmp, w, h, r, horizontal = true)
        blurLine(tmp, pixels, w, h, r, horizontal = false)
    }

    private fun blurLine(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val length = if (horizontal) w else h
        val window = 2 * r + 1
        for (line in 0 until lines) {
            fun at(i: Int): Int {
                val c = i.coerceIn(0, length - 1)
                return if (horizontal) src[line * w + c] else src[c * w + line]
            }
            var sr = 0
            var sg = 0
            var sb = 0
            for (i in -r..r) {
                val p = at(i)
                sr += p shr 16 and 0xFF
                sg += p shr 8 and 0xFF
                sb += p and 0xFF
            }
            for (i in 0 until length) {
                val out = (0xFF shl 24) or ((sr / window) shl 16) or ((sg / window) shl 8) or (sb / window)
                if (horizontal) dst[line * w + i] = out else dst[i * w + line] = out
                val add = at(i + r + 1)
                val remove = at(i - r)
                sr += (add shr 16 and 0xFF) - (remove shr 16 and 0xFF)
                sg += (add shr 8 and 0xFF) - (remove shr 8 and 0xFF)
                sb += (add and 0xFF) - (remove and 0xFF)
            }
        }
    }
}

private sealed interface CanvasState {
    data object Loading : CanvasState
    data object None : CanvasState
    data class Ready(val timeline: CanvasColorTimeline.Timeline) : CanvasState
}

/**
 * The background: four colours as soft radial blobs over a vertical
 * gradient, or (round 15) the turning blurred cover; drifting slowly while
 * music plays, still when paused, in the background or in battery saver;
 * colour/cover changes fade over ~0.9 s; a dark lower part keeps controls
 * readable. All motion is read in the draw phase only (no recomposition per
 * frame). Optional bass pulse: the cover / blobs swell slightly with the
 * bass of the app's own playback ([ResonaBassMeter]).
 */
@Composable
fun ResonaGradientBackground(
    mediaId: String?,
    coverColors: List<Color>,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    coverUrl: String? = null,
) {
    val context = LocalContext.current
    val modeSetting by rememberEnumPreference(ResonaGradientModeKey, ResonaGradientMode.Default)
    val bassPulseSetting by rememberPreference(ResonaBassPulseKey, false)
    // Measure builds: the bench file may override both (LyricsDepthBench, round 15 device tests).
    val mode = LyricsDepthBench.background
        ?.let { b -> ResonaGradientMode.entries.firstOrNull { it.name.equals(b, ignoreCase = true) } }
        ?: modeSetting
    val bassPulse = LyricsDepthBench.bassPulse ?: bassPulseSetting
    val powerSave = remember(isPlaying) { context.powerSave() }
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val visible = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val moving = isPlaying && mode != ResonaGradientMode.STATIC && !powerSave && visible

    val canvasState by produceState<CanvasState>(CanvasState.Loading, mediaId, mode, powerSave, LyricsDepthBench.noCanvas) {
        value = CanvasState.Loading
        value =
            if (mode == ResonaGradientMode.CANVAS && !powerSave && mediaId != null && !LyricsDepthBench.noCanvas) {
                CanvasColorTimeline.forMedia(mediaId)?.let { CanvasState.Ready(it) } ?: CanvasState.None
            } else {
                CanvasState.None
            }
    }
    val timeline = (canvasState as? CanvasState.Ready)?.timeline
    val showCover =
        mode == ResonaGradientMode.COVER_ANIMATED ||
            (mode == ResonaGradientMode.CANVAS && canvasState == CanvasState.None)
    val cover by produceState<ImageBitmap?>(null, coverUrl, showCover) {
        if (showCover && coverUrl != null) value = BlurredCoverCache.load(context, coverUrl)
    }
    val coverAlpha by animateFloatAsState(if (showCover && cover != null) 1f else 0f, tween(900), label = "coverAlpha")

    val coverFour = remember(coverColors) {
        val base = coverColors.ifEmpty { listOf(Color(0xFF2B3A55)) }
        List(4) { base[it % base.size] }.map { c ->
            val rgb = ResonaColorQuantizer.readable(listOf(ResonaColorQuantizer.Rgb(c.red.toDouble(), c.green.toDouble(), c.blue.toDouble()))).first()
            rgb.toColor()
        }
    }
    var frameIndex by remember(mediaId) { mutableStateOf(0) }
    LaunchedEffect(timeline, moving) {
        val t = timeline ?: return@LaunchedEffect
        val step = max(500L, t.durationMs / t.frames.size)
        while (isActive && moving) {
            delay(step)
            frameIndex = (frameIndex + 1) % t.frames.size
        }
    }
    val source = timeline?.frames?.getOrNull(frameIndex) ?: coverFour
    val c0 by animateColorAsState(source[0], tween(900), label = "g0")
    val c1 by animateColorAsState(source[1], tween(900), label = "g1")
    val c2 by animateColorAsState(source[2], tween(900), label = "g2")
    val c3 by animateColorAsState(source[3], tween(900), label = "g3")

    // Bass pulse: the processors only measure while a moving background asks for it.
    val pulsing = bassPulse && moving
    DisposableEffect(pulsing) {
        if (pulsing) ResonaBassMeter.acquire()
        onDispose { if (pulsing) ResonaBassMeter.release() }
    }

    // Measure builds: one log line per second with the pulse level the background reads
    // (numbers only), to check on the device that the pulse reaches the screen.
    if (moe.rukamori.archivetune.BuildConfig.RESONA_MEASURE) {
        LaunchedEffect(pulsing) {
            if (!pulsing) return@LaunchedEffect
            var n = 0
            var sum = 0f
            var peak = 0f
            var nonZero = 0
            while (isActive) {
                delay(20)
                val now = SystemClock.elapsedRealtime()
                val level = ResonaBassMeter.level(now)
                n++; sum += level; peak = max(peak, level); if (level > 0.05f) nonZero++
                if (n == 50) {
                    android.util.Log.i(
                        "ResonaBass",
                        "level mean=%.3f peak=%.3f active=%d/50 lead=%sms latency=%dms".format(sum / n, peak, nonZero, ResonaBassMeter.leadMs(now), ResonaBassMeter.latencyMs),
                    )
                    n = 0; sum = 0f; peak = 0f; nonZero = 0
                }
            }
        }
    }

    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(moving, pulsing) {
        if (!moving) return@LaunchedEffect
        var last = 0L
        while (isActive) {
            withFrameNanos { now ->
                if (last != 0L) phase += (now - last) / 1_000_000_000f
                last = now
            }
            // ~30 fps is plenty for a slow drift; the bass pulse wants every frame.
            if (!pulsing) delay(33)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val t = phase
            val pulse = if (pulsing) ResonaBassMeter.level(SystemClock.elapsedRealtime()) else 0f
            fun wave(period: Float, offset: Float) = sin(t * 2f * Math.PI.toFloat() / period + offset)
            val image = cover
            if (coverAlpha < 1f || image == null) {
                drawRect(Brush.verticalGradient(listOf(c0, c1, c3)))
                val swell = 1f + 0.12f * pulse
                val blobs = listOf(
                    Triple(c0, Offset(w * (0.3f + 0.15f * wave(19f, 0f)), h * (0.25f + 0.08f * wave(23f, 1f))), max(w, h) * 0.55f * swell),
                    Triple(c1, Offset(w * (0.75f + 0.12f * wave(17f, 2f)), h * (0.45f + 0.1f * wave(21f, 0.5f))), max(w, h) * 0.5f * swell),
                    Triple(c2, Offset(w * (0.4f + 0.18f * cos(t * 2f * Math.PI.toFloat() / 22f)), h * (0.7f + 0.06f * wave(18f, 3f))), max(w, h) * 0.5f * swell),
                )
                for ((color, center, radius) in blobs) {
                    drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.85f), color.copy(alpha = 0f)), center, radius), radius, center)
                }
            }
            if (image != null && coverAlpha > 0f) {
                drawTurningCover(image, t, pulse, coverAlpha, ::wave)
            }
            // Calm, darker lower part for title, times and controls.
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.08f), Color.Transparent, Color.Black.copy(alpha = 0.32f))))
        }
    }
}

/**
 * Three copies of the blurred cover, large and turning at different speeds
 * (one revolution in 60 / 80 / 100 s) around drifting centres, then dimmed
 * so white text stays readable. The bass pulse scales them up to 7 % and
 * lifts the dimming a little.
 */
private fun DrawScope.drawTurningCover(
    image: ImageBitmap,
    t: Float,
    pulse: Float,
    alpha: Float,
    wave: (Float, Float) -> Float,
) {
    val w = size.width
    val h = size.height
    val base = max(w, h) * 1.5f
    val swell = 1f + 0.07f * pulse
    val src = IntSize(image.width, image.height)
    fun layer(center: Offset, degrees: Float, scale: Float, layerAlpha: Float) {
        val side = (base * scale).toInt()
        withTransform({
            rotate(degrees, center)
            scale(swell, swell, center)
        }) {
            drawImage(
                image = image,
                srcSize = src,
                dstOffset = IntOffset((center.x - side / 2f).toInt(), (center.y - side / 2f).toInt()),
                dstSize = IntSize(side, side),
                alpha = alpha * layerAlpha,
                filterQuality = FilterQuality.Low,
            )
        }
    }
    layer(Offset(w * 0.5f, h * 0.45f), t * 6f, 1f, 1f)
    layer(Offset(w * (0.3f + 0.1f * wave(23f, 0.7f)), h * (0.3f + 0.05f * wave(19f, 2f))), 40f - t * 4.5f, 0.8f, 0.55f)
    layer(Offset(w * (0.7f + 0.08f * wave(21f, 1.3f)), h * (0.72f + 0.05f * wave(17f, 0.2f))), 120f + t * 3.6f, 0.75f, 0.45f)
    drawRect(Color.Black.copy(alpha = alpha * (0.34f - 0.1f * pulse)))
}
