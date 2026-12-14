package dev.jackderganove.resona.desktop.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.sources.indexAt
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.cos
import kotlin.math.sin

/** Dominant colours of a cover (3 colours from image regions), cached per URL. */
object CoverColors {
    private val cache = ConcurrentHashMap<String, List<Color>>()
    private val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()

    fun load(url: String): List<Color>? {
        cache[url]?.let { return it }
        val bytes = runCatching { client.send(HttpRequest.newBuilder(URI(url)).GET().build(), HttpResponse.BodyHandlers.ofByteArray()).body() }.getOrNull() ?: return null
        val img = runCatching { javax.imageio.ImageIO.read(bytes.inputStream()) }.getOrNull() ?: return null
        fun avg(x0: Double, y0: Double, x1: Double, y1: Double): Color {
            var r = 0L
            var g = 0L
            var b = 0L
            var n = 0
            val xs = (img.width * x0).toInt() until (img.width * x1).toInt().coerceAtMost(img.width)
            val ys = (img.height * y0).toInt() until (img.height * y1).toInt().coerceAtMost(img.height)
            for (y in ys step 3) for (x in xs step 3) {
                val p = img.getRGB(x, y)
                r += (p shr 16) and 255
                g += (p shr 8) and 255
                b += p and 255
                n++
            }
            if (n == 0) return Color.DarkGray
            return Color(r / n / 255f, g / n / 255f, b / n / 255f)
        }
        val list = listOf(avg(0.0, 0.0, 0.5, 0.5), avg(0.5, 0.0, 1.0, 0.5), avg(0.0, 0.5, 1.0, 1.0)).map(::tame)
        cache[url] = list
        return list
    }

    /** Darkens and saturates a little so white lyrics stay readable (like the apps' gradient). */
    private fun tame(c: Color): Color {
        val hsv = FloatArray(3)
        java.awt.Color.RGBtoHSB((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt(), hsv)
        val rgb = java.awt.Color.HSBtoRGB(hsv[0], (hsv[1] * 1.15f).coerceAtMost(0.85f), hsv[2].coerceIn(0.18f, 0.55f))
        return Color(rgb or (0xFF shl 24))
    }
}

/** Slowly moving gradient from the cover colours (Android: GradientBackground). */
@Composable
fun CoverGradientBackground(colors: List<Color>, modifier: Modifier = Modifier) {
    val c0 by animateColorAsState(colors.getOrElse(0) { Color(0xFF2A1260) }, tween(900))
    val c1 by animateColorAsState(colors.getOrElse(1) { Color(0xFF120824) }, tween(900))
    val c2 by animateColorAsState(colors.getOrElse(2) { Color(0xFF1F1A2A) }, tween(900))
    val tr = rememberInfiniteTransition()
    val phase by tr.animateFloat(0f, (2 * Math.PI).toFloat(), infiniteRepeatable(tween(24_000, easing = LinearEasing), RepeatMode.Restart))
    Canvas(modifier.fillMaxSize()) {
        drawRect(Color(0xFF0E0B14))
        val w = size.width
        val h = size.height
        fun blob(c: Color, cx: Float, cy: Float, r: Float) = drawCircle(Brush.radialGradient(listOf(c.copy(alpha = 0.9f), c.copy(alpha = 0f)), Offset(cx, cy), r), r, Offset(cx, cy))
        blob(c0, w * (0.25f + 0.1f * cos(phase)), h * (0.3f + 0.1f * sin(phase)), maxOf(w, h) * 0.7f)
        blob(c1, w * (0.8f + 0.08f * sin(phase * 1.3f)), h * (0.25f + 0.12f * cos(phase)), maxOf(w, h) * 0.6f)
        blob(c2, w * (0.55f + 0.1f * sin(phase * 0.7f)), h * (0.9f + 0.06f * cos(phase * 1.1f)), maxOf(w, h) * 0.75f)
        drawRect(Color.Black.copy(alpha = 0.25f))
    }
}

@Composable
fun NowPlayingScreen(model: AppModel) {
    val st by model.player.state.collectAsState()
    val t = st.queue.current
    val s = model.strings
    var colors by remember { mutableStateOf<List<Color>>(emptyList()) }
    LaunchedEffect(t?.thumbnail) {
        val url = t?.thumbnail ?: return@LaunchedEffect
        colors = withContext(Dispatchers.IO) { CoverColors.load(hiRes(url)) } ?: emptyList()
    }
    // Cover pulse: level meter only while this screen is visible.
    val pulseOn = model.settings.bool("player.pulse", true)
    DisposableEffect(pulseOn) {
        model.player.pulseEnabled = pulseOn
        onDispose { model.player.pulseEnabled = false }
    }
    var pulse by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(pulseOn, st.playing) {
        var avg = -30.0
        while (isActive && pulseOn && st.playing) {
            val db = model.player.levelDb()
            if (db != null && db > -90) {
                avg = avg * 0.97 + db * 0.03
                val over = ((db - avg) / 6.0).coerceIn(0.0, 1.0)
                pulse = (pulse * 0.6f + over.toFloat() * 0.4f)
            } else {
                pulse *= 0.8f
            }
            delay(33)
        }
        pulse = 0f
    }
    val breathe = rememberInfiniteTransition()
    val drift by breathe.animateFloat(0f, 1f, infiniteRepeatable(tween(6_000), RepeatMode.Reverse))
    Box(Modifier.fillMaxSize()) {
        if (model.glass) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(colors.ifEmpty { listOf(Color(0x332A1260), Color(0x33120824)) }.map { it.copy(alpha = 0.35f) })))
        } else {
            CoverGradientBackground(colors)
        }
        Row(Modifier.fillMaxSize().padding(28.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(Modifier.widthIn(max = 420.dp).weight(0.42f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
                val scale = 1f + (if (st.playing) 0.015f * drift else 0f) + pulse * 0.05f
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .shadow(24.dp, RoundedCornerShape(18.dp))
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0x33FFFFFF)),
                ) {
                    t?.thumbnail?.let { AsyncImage(model = hiRes(it), contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                }
                Spacer(Modifier.height(18.dp))
                Text(t?.title ?: s.nothingPlaying, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (t != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t.artists, color = Color.White.copy(alpha = 0.75f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        Spacer(Modifier.width(8.dp))
                        SourceBadge(t.source)
                    }
                }
                Spacer(Modifier.height(10.dp))
                PlayerExtras(model, light = true)
            }
            Column(Modifier.weight(0.58f).fillMaxHeight()) {
                if (st.sections.isNotEmpty()) {
                    Tracklist(model, st.sections, st.positionS)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FilterChip(selected = model.translate, onClick = { model.changeTranslate(!model.translate) }, label = { Text(s.t("Übersetzung", "Translation")) }, leadingIcon = { Icon(Icons.Filled.Translate, null, Modifier.size(16.dp)) })
                        Spacer(Modifier.width(6.dp))
                        TextButton(onClick = { model.navigate(Screen.LyricsEditor) }, enabled = t != null) {
                            Icon(Icons.Filled.Edit, null, Modifier.size(16.dp), tint = Color.White)
                            Spacer(Modifier.width(4.dp))
                            Text(s.t("Bearbeiten / Sync", "Edit / sync"), color = Color.White)
                        }
                        IconButton(onClick = { model.loadLyrics(t, refresh = true) }, enabled = t != null) { Icon(Icons.Filled.Refresh, s.t("Neu laden", "Reload"), tint = Color.White) }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { model.miniLyrics = !model.miniLyrics }) { Text(s.t("Mini-Lyrics", "Mini lyrics"), color = Color.White) }
                    }
                    LyricsView(model, Modifier.weight(1f), Color.White)
                }
            }
        }
    }
}

/** Mix tracklist (Mixcloud/SoundCloud sets) with the current section, click to jump. */
@Composable
private fun Tracklist(model: AppModel, sections: List<moe.rukamori.archivetune.sources.MixSection>, pos: Double) {
    val cur = sections.indexAt(pos)
    Text(model.strings.t("Trackliste", "Tracklist"), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
    LazyColumn {
        itemsIndexed(sections) { i, sec ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (i == cur) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable { model.player.seek(sec.startSeconds.toDouble()) }
                    .padding(8.dp),
            ) {
                Text(formatTime(sec.startSeconds.toDouble()), color = Color.White.copy(alpha = 0.7f), modifier = Modifier.width(64.dp))
                Text(sec.label, color = Color.White, fontWeight = if (i == cur) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

/** "YouTube Music" / "SoundCloud" / "Mixcloud" badge like on Android/iPad. */
@Composable
fun SourceBadge(source: String) {
    val (label, color) =
        when (source) {
            "soundcloud" -> "SoundCloud" to Color(0xFFFF5500)
            "mixcloud" -> "Mixcloud" to Color(0xFF5000FF)
            "file" -> return
            else -> return
        }
    Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(color).padding(horizontal = 6.dp, vertical = 2.dp))
}

fun hiRes(url: String): String = dev.jackderganove.resona.desktop.player.YouTubeTracks.sizedThumbnail(url, 720)
