package dev.jackderganove.resona.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.jackderganove.resona.desktop.data.Track
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val ContentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp)

@Composable
fun CurrentScreen(model: AppModel) {
    when (val s = model.screen) {
        Screen.Home -> HomeScreen(model)
        Screen.Search -> SearchScreen(model)
        Screen.Library -> LibraryScreen(model)
        Screen.History -> HistoryScreen(model)
        Screen.Liked -> TrackListScreen(model, model.strings.liked, model.liked)
        Screen.Settings -> SettingsScreen(model, model.mprisActive, model.syncHub)
        Screen.NowPlaying -> NowPlayingScreen(model)
        Screen.LyricsEditor -> LyricsEditorScreen(model)
        Screen.Downloads -> DownloadsScreen(model)
        Screen.Import -> ImportScreen(model)
        is Screen.Mix -> {
            val mix = model.mixes.firstOrNull { it.mix.kind == s.kind }
            if (mix == null) {
                EmptyHint(model.strings.forYouHint)
            } else {
                TrackListScreen(model, model.strings.mixTitle(mix.mix), mix.tracks, subtitle = model.strings.mixSubtitle(mix.mix), onSave = { model.saveMix(mix) })
            }
        }
        is Screen.PlaylistScreen -> {
            val p = model.playlists.firstOrNull { it.id == s.id }
            TrackListScreen(model, p?.name.orEmpty(), model.openPlaylist, onDelete = { model.deletePlaylist(s.id) }, onRemove = { t -> model.removeFromPlaylist(s.id, t) })
        }
    }
}

// ---------------- Home ----------------

@Composable
fun HomeScreen(model: AppModel) {
    val st by model.player.state.collectAsState()
    val s = model.strings
    LazyColumn(contentPadding = ContentPadding, modifier = Modifier.fillMaxSize()) {
        item { SectionTitle(s.forYou) }
        item {
            if (model.mixes.isEmpty()) {
                Text(s.forYouHint, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 16.dp))
            } else {
                LazyRow(horizontalArrangement = RowGap, modifier = Modifier.padding(bottom = 16.dp)) {
                    items(model.mixes, key = { it.mix.kind }) { mix -> MixCard(model, mix) }
                }
            }
        }
        item { SectionTitle(s.recentlyPlayed) }
        val recent = model.recent.distinctBy { it.track.id }.take(20)
        if (recent.isEmpty()) item { EmptyHint(s.emptyHistory) }
        items(recent, key = { "r" + it.track.id }) { e ->
            TrackRow(model, e.track, st.queue.current?.id, onClick = { model.player.playRadio(e.track) })
        }
    }
}

@Composable
private fun MixCard(model: AppModel, mix: MixUi) {
    Column(
        Modifier.width(180.dp).clip(RoundedCornerShape(12.dp)).clickable { model.navigate(Screen.Mix(mix.mix.kind)) }.padding(4.dp),
    ) {
        Collage(mix.tracks.map { it.thumbnail }, 172)
        Spacer(Modifier.height(8.dp))
        Text(model.strings.mixTitle(mix.mix), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            model.strings.mixSubtitle(mix.mix),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 2×2 cover collage like on Android/iPad. */
@Composable
private fun Collage(urls: List<String?>, sizeDp: Int) {
    val half = (sizeDp / 2).dp
    Column(Modifier.size(sizeDp.dp).clip(RoundedCornerShape(10.dp))) {
        for (row in 0 until 2) {
            Row {
                for (col in 0 until 2) Artwork(urls.getOrNull(row * 2 + col), half, corner = 0.dp)
            }
        }
    }
}

// ---------------- Search ----------------

@Composable
fun SearchScreen(model: AppModel) {
    val st by model.player.state.collectAsState()
    val s = model.strings
    val fieldFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(model.searchFocusRequest) { if (model.searchFocusRequest > 0) runCatching { fieldFocus.requestFocus() } }
    Column(Modifier.fillMaxSize().padding(ContentPadding)) {
        OutlinedTextField(
            value = model.query,
            onValueChange = model::onQueryChange,
            placeholder = { Text(s.searchHint) },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { model.search() }),
            modifier = Modifier.fillMaxWidth().focusRequester(fieldFocus).onEnter { model.search() }.trackTextFocus(model),
        )
        if (model.suggestions.isNotEmpty()) {
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                model.suggestions.forEach { q -> AssistChip(onClick = { model.search(q) }, label = { Text(q, maxLines = 1) }) }
            }
        }
        Spacer(Modifier.height(8.dp))
        // "Alle" like on Android/iPad: YouTube Music first, then SoundCloud and Mixcloud.
        val tabs = listOf("all" to s.t("Alle", "All"), "youtube" to "YouTube Music", "soundcloud" to "SoundCloud", "mixcloud" to "Mixcloud")
        androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((k, label) in tabs) androidx.compose.material3.FilterChip(selected = model.searchTab == k, onClick = { model.searchTab = k }, label = { Text(label) })
        }
        Spacer(Modifier.height(8.dp))
        val tab = model.searchTab
        when {
            model.searching -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            model.searchFailed && tab != "soundcloud" && tab != "mixcloud" -> EmptyHint(s.searchFailed)
            model.searched && model.results.isEmpty() && model.sourceResults.values.all { it.isEmpty() } -> EmptyHint(s.noResults)
            else ->
                LazyColumn(Modifier.fillMaxSize()) {
                    if (tab == "all" || tab == "youtube") {
                        val yt = if (tab == "all") model.results.take(8) else model.results
                        if (tab == "all" && yt.isNotEmpty()) item { SectionTitle("YouTube Music") }
                        items(yt, key = { "yt-" + it.id }) { t -> TrackRow(model, t, st.queue.current?.id, onClick = { model.player.playRadio(t) }) }
                    }
                    for (src in listOf("soundcloud", "mixcloud")) {
                        if (tab != "all" && tab != src) continue
                        val list = model.sourceResults[src].orEmpty().let { if (tab == "all") it.take(6) else it }
                        if (list.isEmpty()) continue
                        if (tab == "all") item { SectionTitle(if (src == "soundcloud") "SoundCloud" else "Mixcloud", Modifier.padding(top = 12.dp)) }
                        items(list, key = { src + it.id }) { t -> TrackRow(model, t, st.queue.current?.id, onClick = { model.player.playRadio(t) }) }
                    }
                }
        }
    }
}

// ---------------- Library ----------------

@Composable
fun LibraryScreen(model: AppModel) {
    val s = model.strings
    LazyColumn(contentPadding = ContentPadding, modifier = Modifier.fillMaxSize()) {
        item { SectionTitle(s.library) }
        item {
            ListItem(
                headlineContent = { Text(s.liked) },
                supportingContent = { Text(s.songs(model.liked.size)) },
                leadingContent = { Icon(Icons.Filled.Favorite, null, tint = MaterialTheme.colorScheme.primary) },
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { model.navigate(Screen.Liked) },
            )
        }
        item { SectionTitle(s.playlists, Modifier.padding(top = 12.dp)) }
        if (model.playlists.isEmpty() && model.liked.isEmpty()) item { EmptyHint(s.emptyLibrary) }
        items(model.playlists, key = { it.id }) { p ->
            ListItem(
                headlineContent = { Text(p.name) },
                supportingContent = { Text(s.songs(p.size)) },
                leadingContent = { Icon(Icons.AutoMirrored.Filled.QueueMusic, null) },
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { model.navigate(Screen.PlaylistScreen(p.id)) },
            )
        }
    }
}

// ---------------- History ----------------

@Composable
fun HistoryScreen(model: AppModel) {
    val st by model.player.state.collectAsState()
    val s = model.strings
    val fmt = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withLocale(s.locale)
    LazyColumn(contentPadding = ContentPadding, modifier = Modifier.fillMaxSize()) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(s.history, Modifier.weight(1f))
                OutlinedButton(onClick = model::toggleHistory) { Text(if (model.historyEnabled) s.historyOff else s.historyOn) }
            }
        }
        if (model.recent.isEmpty()) item { EmptyHint(s.emptyHistory) }
        itemsIndexed(model.recent, key = { i, e -> "$i-${e.timestampMs}" }) { _, e ->
            val time = Instant.ofEpochMilli(e.timestampMs).atZone(ZoneId.systemDefault()).format(fmt)
            TrackRow(
                model,
                e.track,
                st.queue.current?.id,
                onClick = { model.player.playRadio(e.track) },
                subtitleExtra = if (e.skipped) "$time · ${s.skippedMark}" else time,
            )
        }
    }
}

// ---------------- generic list (mix, playlist, liked) ----------------

@Composable
fun TrackListScreen(
    model: AppModel,
    title: String,
    tracks: List<Track>,
    subtitle: String? = null,
    onSave: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onRemove: ((Track) -> Unit)? = null,
) {
    val st by model.player.state.collectAsState()
    val s = model.strings
    LazyColumn(contentPadding = ContentPadding, modifier = Modifier.fillMaxSize()) {
        item {
            Column(Modifier.padding(bottom = 12.dp)) {
                Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    listOfNotNull(subtitle, s.songs(tracks.size)).joinToString(" · "),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { model.player.play(tracks) }, enabled = tracks.isNotEmpty()) {
                        Icon(Icons.Filled.PlayArrow, null)
                        Spacer(Modifier.width(6.dp))
                        Text(s.play)
                    }
                    OutlinedButton(onClick = { model.player.play(tracks.shuffled()) }, enabled = tracks.isNotEmpty()) {
                        Icon(Icons.Filled.Shuffle, null)
                        Spacer(Modifier.width(6.dp))
                        Text(s.shuffle)
                    }
                    if (onSave != null) {
                        OutlinedButton(onClick = onSave) {
                            Icon(Icons.Filled.PlaylistAdd, null)
                            Spacer(Modifier.width(6.dp))
                            Text(s.saveAsPlaylist)
                        }
                    }
                    if (onDelete != null) {
                        var ask by remember { androidx.compose.runtime.mutableStateOf(false) }
                        OutlinedButton(onClick = { ask = true }) { Text(s.deletePlaylist) }
                        if (ask) ConfirmDialog(s.confirmDeletePlaylist(title), s.deletePlaylist, s.cancel, onDismiss = { ask = false }) { ask = false; onDelete() }
                    }
                }
            }
        }
        itemsIndexed(tracks, key = { i, t -> "$i-${t.id}" }) { i, t ->
            TrackRow(
                model,
                t,
                st.queue.current?.id,
                onClick = { model.player.play(tracks, i) },
                extraMenu = onRemove?.let { r -> listOf(androidx.compose.foundation.ContextMenuItem(s.t("Aus Playlist entfernen", "Remove from playlist")) { r(t) }) } ?: emptyList(),
            )
        }
    }
}

@Composable
fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest))
