package dev.jackderganove.resona.desktop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.jackderganove.resona.desktop.lyrics.LyricLine
import dev.jackderganove.resona.desktop.lyrics.LyricWord
import dev.jackderganove.resona.desktop.lyrics.Lyrics
import dev.jackderganove.resona.desktop.player.PlayerController
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Smooth playback time for animations: mpv reports the position a few times per second,
 * frames interpolate in between (speed-aware), like Android's LiveLyricsTimeline.
 */
@Composable
fun rememberSmoothTime(player: PlayerController): Double {
    val st by player.state.collectAsState()
    var t by remember { mutableDoubleStateOf(st.positionS) }
    LaunchedEffect(st.positionS, st.playing, st.tempo.speed) {
        val base = st.positionS
        val start = System.nanoTime()
        t = base
        while (st.playing) {
            withFrameNanos { now ->
                val dt = (now - start).coerceAtLeast(0) / 1e9
                // Never run ahead more than 0.5 s of the last reported position.
                t = base + minOf(dt * st.tempo.speed, 0.5)
            }
        }
    }
    return t
}

/** Synced lyrics with word animation (fill, glow, bounce, wave) and optional depth blur. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LyricsView(
    model: AppModel,
    modifier: Modifier = Modifier,
    textColor: Color = Color.White,
) {
    val lyrics = model.lyrics
    val s = model.strings
    if (lyrics == null) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (model.lyricsLoading) {
                CircularProgressIndicator(color = textColor)
            } else {
                Text(s.t("Keine Songtexte gefunden", "No lyrics found"), color = textColor.copy(alpha = 0.7f))
            }
        }
        return
    }
    val time = rememberSmoothTime(model.player)
    val active = lyrics.indexAt(time)
    val list = rememberLazyListState()
    BoxWithConstraints(modifier.fillMaxSize()) {
        val half = (maxHeight.value * 0.38f).dp
        LaunchedEffect(active) {
            if (active >= 0) list.animateScrollToItem(active, -half.value.toInt().coerceAtLeast(0) * 1)
        }
        LazyColumn(state = list, contentPadding = PaddingValues(top = half, bottom = maxHeight), modifier = Modifier.fillMaxSize()) {
            itemsIndexed(lyrics.lines, key = { i, _ -> i }) { i, line ->
                val distance = if (active < 0) i + 1 else abs(i - active)
                val isActive = i == active
                val alpha = when {
                    !lyrics.synced -> 0.92f
                    isActive -> 1f
                    i < active -> 0.45f
                    else -> 0.6f
                }
                val blur = if (model.depthBlur && lyrics.synced && !isActive) (minOf(distance, 4) * 1.2f).dp else 0.dp
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = lyrics.synced && line.start >= 0) { model.player.seek(line.start) }
                        .padding(vertical = 8.dp, horizontal = 8.dp)
                        .graphicsLayer {
                            this.alpha = alpha
                            val sc = if (isActive) 1f else 0.96f
                            scaleX = sc
                            scaleY = sc
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                        }
                        .then(if (blur > 0.dp) Modifier.blur(blur) else Modifier),
                ) {
                    val style = TextStyle(fontSize = model.lyricsSize.sp, fontWeight = FontWeight.Bold, lineHeight = (model.lyricsSize * 1.25f).sp)
                    if (isActive && line.words.isNotEmpty() && lyrics.synced) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy((model.lyricsSize / 4).dp)) {
                            for (w in line.words) AnimatedWord(w, time, model.lyricsStyle, style, textColor)
                        }
                    } else {
                        Text(line.text.ifBlank { "♪" }, style = style, color = textColor)
                    }
                    val tr = model.translation?.getOrNull(i)?.takeIf { it.isNotBlank() && it != line.text }
                    if (tr != null) {
                        Text(tr, style = TextStyle(fontSize = (model.lyricsSize * 0.55f).sp), color = textColor.copy(alpha = 0.75f), modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
            item {
                Text(
                    s.t("Quelle: ", "Source: ") + lyrics.provider + if (lyrics.wordsEstimated) s.t(" · Wörter geschätzt", " · words estimated") else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = textColor.copy(alpha = 0.5f),
                    textAlign = TextAlign.Start,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

/** Progress of a word 0..1 at [t]. */
private fun progress(w: LyricWord, t: Double): Float = when {
    t <= w.start -> 0f
    t >= w.end -> 1f
    else -> ((t - w.start) / (w.end - w.start)).toFloat()
}

@Composable
private fun AnimatedWord(w: LyricWord, t: Double, styleName: String, base: TextStyle, color: Color) {
    val p = progress(w, t)
    val dim = color.copy(alpha = 0.38f)
    val text = w.text
    val st = if (w.background) base.copy(fontSize = base.fontSize * 0.7f) else base
    when (styleName) {
        "glow" -> {
            val on = p > 0f
            Text(
                text,
                style = st.copy(shadow = if (on && p < 1f || p in 0.01f..0.999f) Shadow(color.copy(alpha = 0.9f), blurRadius = 18f) else if (on) Shadow(color.copy(alpha = 0.35f), blurRadius = 8f) else null),
                color = if (on) color else dim,
            )
        }
        "bounce" -> {
            val lift = if (p > 0f && p < 1f) sin(p * PI).toFloat() else 0f
            Text(
                text,
                style = st,
                color = if (p > 0f) color else dim,
                modifier = Modifier.graphicsLayer {
                    translationY = -lift * st.fontSize.value * 0.35f
                    val sc = 1f + lift * 0.08f
                    scaleX = sc
                    scaleY = sc
                },
            )
        }
        "wave" -> {
            // The whole active line waves gently; sung words light up.
            val phase = (t * 2 * PI + w.start * 3).toFloat()
            Text(
                text,
                style = st,
                color = if (p > 0f) color else dim,
                modifier = Modifier.graphicsLayer { translationY = sin(phase) * st.fontSize.value * 0.08f },
            )
        }
        else -> {
            // Fill: the word fills from left to right while it is sung (karaoke).
            val brush = Brush.horizontalGradient(0f to color, p to color, (p + 0.001f).coerceAtMost(1f) to dim, 1f to dim)
            Text(text, style = st.copy(brush = brush))
        }
    }
}

/** Two lines (current + next) for the mini lyrics window. */
@Composable
fun MiniLyricsLines(model: AppModel, color: Color) {
    val lyrics: Lyrics? = model.lyrics
    val time = rememberSmoothTime(model.player)
    val i = lyrics?.indexAt(time) ?: -1
    val cur: LyricLine? = lyrics?.lines?.getOrNull(i)
    val next: LyricLine? = lyrics?.lines?.getOrNull(i + 1)
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        when {
            lyrics == null -> Text(model.strings.t("Keine Songtexte", "No lyrics"), color = color.copy(alpha = 0.7f))
            !lyrics.synced -> Text(model.strings.t("Songtext nicht synchronisiert", "Lyrics not synced"), color = color.copy(alpha = 0.7f))
            else -> {
                val style = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                if (cur != null && cur.words.isNotEmpty()) {
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                        for (w in cur.words) AnimatedWord(w, time, model.lyricsStyle, style, color)
                    }
                } else {
                    Text(cur?.text ?: "…", style = style, color = color)
                }
                Text(next?.text.orEmpty(), style = TextStyle(fontSize = 15.sp, textAlign = TextAlign.Center), color = color.copy(alpha = 0.6f), modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}
