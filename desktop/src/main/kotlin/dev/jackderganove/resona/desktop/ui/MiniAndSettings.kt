package dev.jackderganove.resona.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.jackderganove.resona.desktop.BuildInfo
import dev.jackderganove.resona.desktop.system.Platform

/** Small always-on-top window: cover, title, transport, progress. */
@Composable
fun MiniPlayer(model: AppModel) {
    val st by model.player.state.collectAsState()
    val t = st.queue.current
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Artwork(t?.thumbnail, 64.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(t?.title ?: model.strings.nothingPlaying, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (t != null) {
                    Text(t.artists, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    IconButton(onClick = model.player::previous, enabled = t != null) { Icon(Icons.Filled.SkipPrevious, model.strings.previous) }
                    FilledIconButton(onClick = model.player::togglePlay, enabled = t != null, modifier = Modifier.size(40.dp)) {
                        Icon(if (st.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, model.strings.playPause)
                    }
                    IconButton(onClick = model.player::next, enabled = st.queue.hasNext) { Icon(Icons.Filled.SkipNext, model.strings.next) }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { if (st.durationS > 0) (st.positionS / st.durationS).toFloat().coerceIn(0f, 1f) else 0f },
            modifier = Modifier.fillMaxWidth().height(3.dp),
        )
    }
}

@Composable
fun SettingsScreen(model: AppModel, mprisActive: Boolean, hub: dev.jackderganove.resona.desktop.sync.SyncHub?) {
    val s = model.strings
    LazyColumn(contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp), modifier = Modifier.fillMaxSize()) {
        item { SectionTitle(s.settings) }
        item {
            ListItem(
                headlineContent = { Text(s.recordHistory) },
                supportingContent = { Text(s.recordHistoryHint) },
                trailingContent = { Switch(checked = model.historyEnabled, onCheckedChange = { model.toggleHistory() }) },
            )
        }
        item {
            ListItem(
                headlineContent = { Text(s.closeToTray) },
                supportingContent = { Text(if (model.traySupported) s.closeToTrayHint else s.noTray) },
                trailingContent = { Switch(checked = model.closeToTray, onCheckedChange = model::changeCloseToTray, enabled = model.traySupported) },
            )
        }
        item {
            ListItem(
                headlineContent = { Text(s.miniOnTop) },
                trailingContent = { Switch(checked = model.miniOnTop, onCheckedChange = model::changeMiniOnTop) },
            )
        }
        item { PlayerSettingsSection(model) }
        item { AppSection(model) }
        item { SyncSection(model, hub) }
        item { SectionTitle(s.about, Modifier.padding(top = 16.dp)) }
        item {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Resona Desktop · " + s.version(BuildInfo.VERSION))
                Text(if (mprisActive) s.mediaKeys else s.mediaKeysOff, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    if (Platform.isMac) s.t(
                        "Tastatur: Leertaste Play/Pause · ←/→ 5 s spulen · ⌘←/⌘→ Titel zurück/vor · ↑/↓ Lautstärke · ⌘F Suche · ⌘L Player/Lyrics · ⌘D Drop · ⌘M Mini-Lyrics · Esc zurück",
                        "Keys: Space play/pause · ←/→ seek 5 s · ⌘←/⌘→ previous/next · ↑/↓ volume · ⌘F search · ⌘L player/lyrics · ⌘D drop · ⌘M mini lyrics · Esc back",
                    ) else s.t(
                        "Tastatur: Leertaste Play/Pause · ←/→ 5 s spulen · Strg+←/→ Titel zurück/vor · ↑/↓ Lautstärke · Strg+F Suche · Strg+L Player/Lyrics · Strg+D Drop · Strg+M Mini-Lyrics · Esc zurück · Medientasten über MPRIS",
                        "Keys: Space play/pause · ←/→ seek 5 s · Ctrl+←/→ previous/next · ↑/↓ volume · Ctrl+F search · Ctrl+L player/lyrics · Ctrl+D drop · Ctrl+M mini lyrics · Esc back · media keys via MPRIS",
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
