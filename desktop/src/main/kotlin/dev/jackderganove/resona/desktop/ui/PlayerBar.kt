package dev.jackderganove.resona.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun PlayerBar(model: AppModel) {
    val st by model.player.state.collectAsState()
    val s = model.strings
    val track = st.queue.current
    var dragging by remember { mutableStateOf<Float?>(null) }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // left: song
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                // Cover/title open the full player (lyrics, background) like tapping the mini player on Android.
                Artwork(track?.thumbnail, 56.dp, Modifier.clickable(enabled = track != null) { model.navigate(Screen.NowPlaying) })
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f, fill = false).clickable(enabled = track != null) { model.navigate(Screen.NowPlaying) }) {
                    Text(track?.title ?: s.nothingPlaying, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (track != null) {
                        Text(track.artists, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (track != null) {
                    IconButton(onClick = model.player::toggleLike) {
                        Icon(
                            if (st.liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            s.like,
                            tint = if (st.liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            // middle: transport
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = model.player::shuffleUpcoming, enabled = st.queue.hasNext) { Icon(Icons.Filled.Shuffle, s.shuffle) }
                IconButton(onClick = model.player::previous, enabled = track != null) { Icon(Icons.Filled.SkipPrevious, null) }
                FilledIconButton(onClick = model.player::togglePlay, enabled = track != null, modifier = Modifier.size(48.dp)) {
                    if (st.buffering && track != null) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    } else {
                        Icon(if (st.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, null)
                    }
                }
                IconButton(onClick = model.player::next, enabled = st.queue.hasNext) { Icon(Icons.Filled.SkipNext, null) }
                IconButton(onClick = { model.miniPlayer = !model.miniPlayer }) {
                    Icon(Icons.Filled.PictureInPictureAlt, s.miniPlayer, tint = if (model.miniPlayer) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                }
                IconButton(onClick = { model.showQueue = !model.showQueue }) {
                    Icon(Icons.AutoMirrored.Filled.QueueMusic, s.queue, tint = if (model.showQueue) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                }
            }
            // right: volume
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                PlayerExtras(model)
                Icon(Icons.AutoMirrored.Filled.VolumeUp, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Slider(value = st.volume / 100f, onValueChange = { model.player.setVolume((it * 100).toInt()) }, modifier = Modifier.width(110.dp))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val pos = dragging?.toDouble() ?: st.positionS
            Text(formatTime(pos), style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(56.dp))
            Slider(
                value = if (st.durationS > 0) (pos / st.durationS).toFloat().coerceIn(0f, 1f) else 0f,
                onValueChange = { dragging = (it * st.durationS).toFloat() },
                onValueChangeFinished = {
                    dragging?.let { model.player.seek(it.toDouble()) }
                    dragging = null
                },
                enabled = track != null && st.durationS > 0,
                modifier = Modifier.weight(1f).height(24.dp),
            )
            Text(formatTime(st.durationS), style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(56.dp).padding(start = 8.dp))
        }
    }
}

@Composable
fun QueuePanel(model: AppModel) {
    val st by model.player.state.collectAsState()
    val s = model.strings
    val list = rememberLazyListState()
    LaunchedEffect(st.queue.index) { if (st.queue.index >= 0) list.animateScrollToItem(st.queue.index) }
    Column(Modifier.width(340.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.queue, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (st.queue.tracks.isNotEmpty()) {
                    val left = st.queue.remainingMs(st.positionS, st.durationS, st.tempo.speed)
                    Text(s.t("Noch ", "") + formatTime(left / 1000.0) + s.t("", " left") + " · " + s.t("Ende ", "ends ") + java.time.LocalTime.now().plusSeconds(left / 1000).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (st.radioLoading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            androidx.compose.material3.TextButton(onClick = model.player::clearUpcoming, enabled = st.queue.hasNext) { Text(s.t("Leeren", "Clear")) }
        }
        Spacer(Modifier.height(8.dp))
        if (st.queue.tracks.isEmpty()) {
            Text(s.emptyQueue, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
                itemsIndexed(st.queue.tracks, key = { i, t -> "$i-${t.id}" }) { i, t ->
                    val current = i == st.queue.index
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (current) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
                            .clickable { model.player.jumpTo(i) }
                            .padding(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Artwork(t.thumbnail, 36.dp)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            Text(t.artists, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (!current) {
                            Box(Modifier.size(28.dp).clip(RoundedCornerShape(14.dp)).clickable { model.player.removeAt(i) }, contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Close, s.remove, Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
