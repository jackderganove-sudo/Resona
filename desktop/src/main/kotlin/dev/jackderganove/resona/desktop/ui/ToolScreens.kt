package dev.jackderganove.resona.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.jackderganove.resona.desktop.lyrics.AISync
import dev.jackderganove.resona.desktop.system.Platform
import dev.jackderganove.resona.desktop.lyrics.LyricLine
import dev.jackderganove.resona.desktop.lyrics.LyricsParser
import dev.jackderganove.resona.desktop.lyrics.LyricsService
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val Pad = PaddingValues(horizontal = 24.dp, vertical = 16.dp)

/**
 * Lyrics editor like Android's: edit the text (LRC), shift all times, self-sync (tap Space at the
 * start of every line while the song plays), AI sync, choose other provider lyrics, save as own version.
 */
@Composable
fun LyricsEditorScreen(model: AppModel) {
    val st by model.player.state.collectAsState()
    val t = st.queue.current
    val s = model.strings
    val scope = rememberCoroutineScope()
    if (t == null) {
        EmptyHint(s.nothingPlaying)
        return
    }
    var text by remember(t.id) { mutableStateOf(model.lyrics?.let { if (it.synced) LyricsParser.toLrc(it.lines) else it.lines.joinToString("\n") { l -> l.text } }.orEmpty()) }
    var tapMode by remember(t.id) { mutableStateOf(false) }
    var tapIndex by remember(t.id) { mutableIntStateOf(0) }
    var tapLines by remember(t.id) { mutableStateOf<List<LyricLine>>(emptyList()) }
    var ai by remember(t.id) { mutableStateOf<AISync.Phase>(AISync.Phase.Idle) }
    var aiJob by remember { mutableStateOf<Job?>(null) }
    var candidates by remember(t.id) { mutableStateOf<List<dev.jackderganove.resona.desktop.lyrics.Lyrics>?>(null) }
    val focus = remember { FocusRequester() }

    fun plainLines(): List<String> = LyricsParser.parse(text, "").lines.map { it.text }.filter { it.isNotBlank() }

    fun save(raw: String) {
        model.setLyrics(t, LyricsParser.parse(raw, LyricsService.OWN), own = true)
        model.snackbar = s.t("Als eigene Version gespeichert", "Saved as own version")
    }

    Column(Modifier.fillMaxSize().padding(Pad)) {
        SectionTitle(s.t("Songtext bearbeiten", "Edit lyrics") + " · " + t.title)
        if (tapMode) {
            Text(
                s.t("Selbst-Sync: Leertaste am Anfang jeder Zeile drücken, Rücktaste = Zeile zurück, Esc = fertig.", "Self-sync: press Space at the start of each line, Backspace = back one line, Esc = done."),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LaunchedEffect(Unit) { focus.requestFocus() }
            val list = rememberLazyListState()
            LaunchedEffect(tapIndex) { if (tapIndex > 2) list.animateScrollToItem(tapIndex - 2) }
            LazyColumn(
                state = list,
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .focusable()
                        .onPreviewKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (e.key) {
                                Key.Spacebar, Key.Enter -> {
                                    if (tapIndex < tapLines.size) {
                                        tapLines = tapLines.toMutableList().also { it[tapIndex] = it[tapIndex].copy(start = model.player.state.value.positionS) }
                                        tapIndex++
                                    }
                                    true
                                }
                                Key.Backspace -> {
                                    if (tapIndex > 0) {
                                        tapIndex--
                                        model.player.seek((tapLines[tapIndex].start - 2).coerceAtLeast(0.0))
                                    }
                                    true
                                }
                                Key.Escape -> {
                                    text = LyricsParser.toLrc(tapLines.filter { it.start >= 0 })
                                    tapMode = false
                                    true
                                }
                                else -> false
                            }
                        },
            ) {
                itemsIndexed(tapLines) { i, l ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(if (i == tapIndex) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface).padding(8.dp)) {
                        Text(if (l.start >= 0) LyricsParser.stamp(l.start) else "--:--.--", fontFamily = FontFamily.Monospace, modifier = Modifier.width(90.dp))
                        Text(l.text, fontWeight = if (i == tapIndex) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    text = LyricsParser.toLrc(tapLines.filter { it.start >= 0 })
                    tapMode = false
                }) { Text(s.t("Fertig", "Done")) }
                OutlinedButton(onClick = { tapMode = false }) { Text(s.t("Abbrechen", "Cancel")) }
            }
            return@Column
        }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.weight(1f).fillMaxWidth().trackTextFocus(model),
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            label = { Text("LRC") },
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { save(text) }, enabled = text.isNotBlank()) { Text(s.t("Speichern", "Save")) }
            OutlinedButton(onClick = {
                tapLines = plainLines().map { LyricLine(-1.0, it) }
                tapIndex = 0
                tapMode = true
                model.player.seek(0.0)
                model.player.setPlaying(true)
            }, enabled = text.isNotBlank()) { Text(s.t("Selbst-Sync", "Self-sync")) }
            OutlinedButton(onClick = { text = LyricsParser.toLrc(LyricsParser.shift(LyricsParser.parse(text, ""), -0.2).lines, withWords = false) }) { Text("−0,2 s") }
            OutlinedButton(onClick = { text = LyricsParser.toLrc(LyricsParser.shift(LyricsParser.parse(text, ""), 0.2).lines, withWords = false) }) { Text("+0,2 s") }
            FilledTonalButton(
                onClick = {
                    aiJob?.cancel()
                    aiJob =
                        scope.launch {
                            val r = AISync.run(t, model.downloads.localPath(t.id), plainLines(), st.durationS) { ai = it }
                            if (r is AISync.Phase.Done) text = r.lrc
                        }
                },
                enabled = text.isNotBlank() && ai !is AISync.Phase.Working && ai !is AISync.Phase.Audio,
            ) { Text(s.t("KI-Sync", "AI sync")) }
            OutlinedButton(onClick = { scope.launch { candidates = model.lyricsService.candidates(t) } }) { Text(s.t("Andere Quellen", "Other sources")) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = {
                model.lyricsService.removeOwn(t.id)
                model.loadLyrics(t, refresh = true)
            }) { Text(s.t("Eigene Version löschen", "Delete own version")) }
        }
        when (val p = ai) {
            AISync.Phase.Idle -> Unit
            AISync.Phase.Audio -> Text(s.t("KI-Sync: Audio wird geladen …", "AI sync: loading audio …"))
            is AISync.Phase.Model -> {
                Text(s.t("KI-Sync: Modell wird geladen (einmalig)", "AI sync: downloading model (once)"))
                LinearProgressIndicator(progress = { p.fraction.toFloat() }, modifier = Modifier.fillMaxWidth())
            }
            is AISync.Phase.Working -> {
                Text("KI-Sync (${p.engine}) …")
                LinearProgressIndicator(progress = { p.fraction.toFloat() }, modifier = Modifier.fillMaxWidth())
            }
            is AISync.Phase.Done -> Text(s.t("KI-Sync fertig (${p.engine}, ${(p.matched * 100).toInt()} % der Wörter erkannt). Prüfen und speichern.", "AI sync done (${p.engine}, ${(p.matched * 100).toInt()} % of words matched). Check and save."))
            is AISync.Phase.Failed -> Text(s.t("KI-Sync fehlgeschlagen: ", "AI sync failed: ") + p.reason, color = MaterialTheme.colorScheme.error)
        }
        candidates?.let { list ->
            Text(s.t("Gefundene Songtexte (${list.size})", "Lyrics found (${list.size})"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (c in list) {
                    OutlinedButton(onClick = {
                        model.setLyrics(t, c, own = false)
                        text = if (c.synced) LyricsParser.toLrc(c.lines) else c.lines.joinToString("\n") { it.text }
                    }) { Text(c.provider + " · " + c.level.name.lowercase()) }
                }
            }
        }
    }
}

@Composable
fun DownloadsScreen(model: AppModel) {
    val s = model.strings
    val jobs by model.downloads.jobs.collectAsState()
    val st by model.player.state.collectAsState()
    val scope = rememberCoroutineScope()
    var tracks by remember { mutableStateOf(emptyList<dev.jackderganove.resona.desktop.data.Track>()) }
    var sticks by remember { mutableStateOf(model.stick.sticks()) }
    var chosen by remember { mutableStateOf(model.settings.string("stick.playlists")?.split(',')?.filter { it.isNotBlank() }?.toSet() ?: emptySet()) }
    var stickStatus by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(jobs.size) { tracks = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { model.db.downloadedTracks() } }
    LazyColumn(contentPadding = Pad, modifier = Modifier.fillMaxSize()) {
        item { SectionTitle(s.t("Downloads", "Downloads")) }
        item { Text(model.downloads.root.path, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp)) }
        items(jobs, key = { "job-" + it.track.id }) { j ->
            ListItem(headlineContent = { Text(j.track.title) }, supportingContent = { Text(j.error ?: s.t("Wird geladen …", "Downloading …")) })
        }
        if (tracks.isEmpty() && jobs.isEmpty()) item { EmptyHint(s.t("Noch keine Downloads. Rechtsklick auf einen Song → Herunterladen.", "No downloads yet. Right-click a song → Download.")) }
        items(tracks, key = { it.id }) { t ->
            TrackRow(model, t, st.queue.current?.id, onClick = { model.player.play(tracks, tracks.indexOf(t)) }, extraMenu = listOf(androidx.compose.foundation.ContextMenuItem(s.t("Download löschen", "Delete download")) { scope.launch { model.downloads.remove(t.id); tracks = model.db.downloadedTracks() } }))
        }
        item { SectionTitle(s.t("PS5-Stick", "PS5 stick"), Modifier.padding(top = 20.dp)) }
        item {
            Text(
                s.t("Gewählte Playlists kommen als Music/<Playlist>/<Nr> - <Künstler> - <Titel>.m4a auf den Stick (gleiches Format wie auf Android).", "Chosen playlists go to the stick as Music/<Playlist>/<No> - <Artist> - <Title>.m4a (same layout as Android)."),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        items(model.playlists, key = { "pl-" + it.id }) { p ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable {
                chosen = if (p.id in chosen) chosen - p.id else chosen + p.id
                model.settings.setString("stick.playlists", chosen.joinToString(","))
            }) {
                Checkbox(checked = p.id in chosen, onCheckedChange = null)
                Text(p.name + " (" + p.size + ")")
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                if (sticks.isEmpty()) Text(if (Platform.isMac) s.t("Kein Stick gefunden.", "No stick found.") else s.t("Kein Stick unter /run/media gefunden.", "No stick found under /run/media."))
                for (k in sticks) {
                    Button(onClick = {
                        scope.launch {
                            stickStatus = s.t("Wird übertragen …", "Copying …")
                            val r = runCatching { model.stick.sync(k, model.playlists.filter { it.id in chosen }) { stickStatus = s.t("Lade fehlende Songs $it", "Downloading missing songs $it") } }
                            stickStatus = r.fold({ "✓ +${it.added}  ↻${it.moved}  −${it.deleted}" + if (it.missing > 0) s.t("  (${it.missing} nicht ladbar)", "  (${it.missing} failed)") else "" }, { s.t("Fehler: ", "Error: ") + it.message })
                        }
                    }, enabled = chosen.isNotEmpty()) { Text(s.t("Auf „${k.name}“ übertragen", "Copy to \"${k.name}\"")) }
                }
                TextButton(onClick = { sticks = model.stick.sticks() }) { Text(s.t("Neu suchen", "Rescan")) }
            }
        }
        stickStatus?.let { item { Text(it, modifier = Modifier.padding(top = 6.dp)) } }
    }
}

@Composable
fun ImportScreen(model: AppModel) {
    val s = model.strings
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf(model.db.imports()) }
    var status by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    LazyColumn(contentPadding = Pad, modifier = Modifier.fillMaxSize()) {
        item { SectionTitle(s.t("Verlauf importieren", "Import history")) }
        item {
            Text(
                s.t(
                    "Last.fm (CSV/JSON), Spotify (Streaming_History*.json) oder YouTube/Google Takeout (watch-history.json/.html). Importierte Wiedergaben zählen für die Mixe, werden aber nicht mit anderen Geräten abgeglichen.",
                    "Last.fm (CSV/JSON), Spotify (Streaming_History*.json) or YouTube/Google Takeout (watch-history.json/.html). Imported plays count for the mixes but are not synced to other devices.",
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            Button(
                onClick = {
                    val fd = java.awt.FileDialog(null as java.awt.Frame?, s.t("Export-Datei wählen", "Choose export file"), java.awt.FileDialog.LOAD)
                    fd.isVisible = true
                    val f = fd.files?.firstOrNull() ?: return@Button
                    scope.launch {
                        status = s.t("Wird zugeordnet …", "Matching …")
                        progress = 0f
                        val r = runCatching { model.importer.import(f) { d, n -> progress = d.toFloat() / n.coerceAtLeast(1) } }
                        progress = null
                        status = r.fold({ s.t("${it.imported} Wiedergaben importiert, ${it.unmatched} nicht gefunden, ${it.duplicates} doppelt.", "${it.imported} plays imported, ${it.unmatched} not found, ${it.duplicates} duplicates.") }, { s.t("Fehler: ", "Error: ") + it.message })
                        rows = model.db.imports()
                        model.refreshHome()
                    }
                },
                enabled = progress == null,
                modifier = Modifier.padding(vertical = 8.dp),
            ) { Text(s.t("Datei wählen …", "Choose file …")) }
        }
        progress?.let { item { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) } }
        status?.let { item { Text(it) } }
        items(rows, key = { it.id }) { r ->
            ListItem(
                headlineContent = { Text(r.fileName) },
                supportingContent = { Text(r.source + " · " + DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withLocale(model.strings.locale).format(Instant.ofEpochMilli(r.createdAt).atZone(ZoneId.systemDefault())) + " · " + r.imported) },
                trailingContent = {
                    TextButton(onClick = {
                        model.db.undoImport(r.id)
                        rows = model.db.imports()
                        model.refreshHome()
                    }) { Text(s.t("Rückgängig", "Undo")) }
                },
            )
        }
    }
}

/** Dialog for "insert at position N" (queue extras). */
@Composable
fun InsertAtDialog(model: AppModel) {
    val t = model.insertTarget ?: return
    val st by model.player.state.collectAsState()
    var pos by remember(t) { mutableStateOf((st.queue.index + 2).toString()) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { model.insertTarget = null },
        title = { Text(model.strings.t("An Position einfügen", "Insert at position")) },
        text = {
            Column {
                Text(t.title)
                OutlinedTextField(pos, { pos = it.filter(Char::isDigit) }, singleLine = true, label = { Text("1 … ${st.queue.tracks.size + 1}") }, modifier = Modifier.trackTextFocus(model))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                model.player.insertAt(t, pos.toIntOrNull() ?: 1)
                model.insertTarget = null
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = { model.insertTarget = null }) { Text(model.strings.t("Abbrechen", "Cancel")) } },
    )
}
