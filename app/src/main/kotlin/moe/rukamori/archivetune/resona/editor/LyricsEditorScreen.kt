/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 *
 * Lyrics editor (round 15): fix text, split/merge/delete lines, set line and
 * word times by tapping in rhythm or ±10 ms, preview with the running song,
 * import/export LRC and TTML. All edits go through LyricsEditModel.
 */
package moe.rukamori.archivetune.resona.editor

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import moe.rukamori.archivetune.resona.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.resona.AlertDialog
import java.util.Locale

private fun formatMs(ms: Long?): String {
    if (ms == null) return "--:--.--"
    val centis = (ms.coerceAtLeast(0) + 5) / 10
    return String.format(Locale.ROOT, "%02d:%02d.%02d", centis / 6000, centis / 100 % 60, centis % 100)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ResonaLyricsEditor(
    initialLyrics: String,
    title: String,
    hasOwnVersion: Boolean,
    player: () -> Player?,
    onSave: (String) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var lines by remember { mutableStateOf(LyricsEditModel.fromLyrics(initialLyrics)) }
    val undo = remember { mutableStateListOf<List<EditLine>>() }
    var dirty by remember { mutableStateOf(false) }
    var selected by remember { mutableIntStateOf(0) }
    var selectedWord by remember { mutableIntStateOf(0) }
    var wordMode by remember { mutableStateOf(lines.any { it.words != null }) }
    /** Target of ±10 ms: the last tapped line/word, else the selection. */
    var lastStamped by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var splitDialog by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    fun edit(next: List<EditLine>) {
        if (next == lines) return
        undo.add(lines)
        if (undo.size > 100) undo.removeAt(0)
        lines = next
        dirty = true
        selected = selected.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
    }

    // Playback position for the preview (10–20 updates/s are enough here).
    LaunchedEffect(Unit) {
        while (true) {
            val p = player()
            positionMs = p?.let { heardPosition(it.currentPosition) } ?: 0L
            playing = p?.isPlaying == true
            delay(50)
        }
    }
    LaunchedEffect(selected) {
        if (selected in lines.indices) listState.animateScrollToItem((selected - 2).coerceAtLeast(0))
    }

    val exportLrc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val text = LyricsEditModel.toLrc(lines)
        scope.launch(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } }
    }
    val exportTtml = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/ttml+xml")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val text = LyricsEditModel.toTtml(lines, player()?.duration?.takeIf { it > 0 })
        scope.launch(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }.getOrNull()
            }
            val imported = text?.let { LyricsEditModel.fromLyrics(it) }.orEmpty()
            if (imported.isEmpty()) {
                Toast.makeText(context, R.string.lyrics_editor_import_failed, Toast.LENGTH_SHORT).show()
            } else {
                edit(imported)
                selected = 0
                selectedWord = 0
            }
        }
    }

    fun close() {
        if (dirty) confirmDiscard = true else onDismiss()
    }

    fun tap() {
        val p = player() ?: return
        val now = heardPosition(p.currentPosition)
        if (lines.isEmpty()) return
        if (!wordMode) {
            edit(LyricsEditModel.stampLine(lines, selected, now))
            lastStamped = selected to -1
            if (selected < lines.lastIndex) selected++
        } else {
            val words = LyricsEditModel.wordsOf(lines[selected])
            val w = selectedWord.coerceIn(0, (words.size - 1).coerceAtLeast(0))
            edit(LyricsEditModel.stampWord(lines, selected, w, now))
            lastStamped = selected to w
            if (w + 1 < words.size) {
                selectedWord = w + 1
            } else if (selected < lines.lastIndex) {
                selected++
                selectedWord = 0
            }
        }
    }

    fun nudge(delta: Long) {
        val target = lastStamped ?: (selected to if (wordMode) selectedWord else -1)
        edit(
            if (target.second < 0) {
                LyricsEditModel.nudgeLine(lines, target.first, delta)
            } else {
                LyricsEditModel.nudgeWord(lines, target.first, target.second, delta)
            },
        )
        lastStamped = target
    }

    BackHandler(onBack = ::close)

    Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                // Top bar
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = ::close) { Icon(painterResource(R.drawable.close), stringResource(R.string.lyrics_editor_close)) }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.lyrics_editor_title), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    // Icon instead of a text button: "Rückgängig" squeezed the title into "bearbeite/n" (Pixel, 08.12.).
                    IconButton(onClick = { lines = undo.removeAt(undo.lastIndex); dirty = true }, enabled = undo.isNotEmpty()) {
                        Icon(painterResource(R.drawable.resona_undo), stringResource(R.string.lyrics_editor_undo))
                    }
                    Button(
                        onClick = { onSave(LyricsEditModel.toLrc(lines)); dirty = false; onDismiss() },
                        enabled = lines.isNotEmpty(),
                    ) { Text(stringResource(R.string.save)) }
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(painterResource(R.drawable.more_vert), null) }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.lyrics_editor_import)) }, onClick = { menuOpen = false; import.launch(arrayOf("*/*")) })
                            DropdownMenuItem(text = { Text(stringResource(R.string.lyrics_editor_export_lrc)) }, onClick = { menuOpen = false; exportLrc.launch("$title.lrc") })
                            DropdownMenuItem(text = { Text(stringResource(R.string.lyrics_editor_export_ttml)) }, onClick = { menuOpen = false; exportTtml.launch("$title.ttml") })
                            if (hasOwnVersion) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.lyrics_editor_reset)) }, onClick = { menuOpen = false; confirmReset = true })
                            }
                        }
                    }
                }

                // Player + mode
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { player()?.let { it.seekTo((it.currentPosition - 5000).coerceAtLeast(0)) } }) {
                        Icon(painterResource(R.drawable.skip_previous), stringResource(R.string.lyrics_editor_back5))
                    }
                    IconButton(onClick = { player()?.let { if (it.isPlaying) it.pause() else it.play() } }) {
                        Icon(painterResource(if (playing) R.drawable.pause else R.drawable.play), null)
                    }
                    IconButton(onClick = { player()?.let { it.seekTo(it.currentPosition + 5000) } }) {
                        Icon(painterResource(R.drawable.skip_next), stringResource(R.string.lyrics_editor_fwd5))
                    }
                    Text(formatMs(positionMs), fontFamily = FontFamily.Monospace, modifier = Modifier.padding(start = 4.dp))
                    Spacer(Modifier.weight(1f))
                    SingleChoiceSegmentedButtonRow {
                        SegmentedButton(selected = !wordMode, onClick = { wordMode = false; lastStamped = null }, shape = SegmentedButtonDefaults.itemShape(0, 2)) {
                            Text(stringResource(R.string.lyrics_editor_lines))
                        }
                        SegmentedButton(selected = wordMode, onClick = { wordMode = true; selectedWord = 0; lastStamped = null }, shape = SegmentedButtonDefaults.itemShape(1, 2)) {
                            Text(stringResource(R.string.lyrics_editor_words))
                        }
                    }
                }
                Text(
                    stringResource(if (wordMode) R.string.lyrics_editor_hint_words else R.string.lyrics_editor_hint_lines),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
                HorizontalDivider()

                // Lines
                val active = LyricsEditModel.activeLine(lines, positionMs)
                val outOfOrder = remember(lines) { LyricsEditModel.outOfOrder(lines) }
                LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
                    itemsIndexed(lines) { index, line ->
                        val isSelected = index == selected
                        val bg =
                            when {
                                isSelected -> MaterialTheme.colorScheme.secondaryContainer
                                index == active -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                else -> Color.Transparent
                            }
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .background(bg)
                                .clickable { selected = index; selectedWord = 0; lastStamped = null }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    formatMs(line.startMs),
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (index in outOfOrder) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .clickable(enabled = line.startMs != null) {
                                            // Play from just before this line.
                                            player()?.let { p -> p.seekTo(((line.startMs ?: 0L) - 1500).coerceAtLeast(0)); p.play() }
                                        }
                                        .padding(end = 10.dp),
                                )
                                if (isSelected) {
                                    OutlinedTextField(
                                        value = line.text,
                                        onValueChange = { text -> lines = LyricsEditModel.setText(lines, index, text); dirty = true },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true,
                                    )
                                } else {
                                    Text(
                                        line.text.ifEmpty { "…" },
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = if (index == active) FontWeight.SemiBold else FontWeight.Normal,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                            if (wordMode && isSelected) {
                                val words = LyricsEditModel.wordsOf(line)
                                val activeWord = if (index == active) LyricsEditModel.activeWord(line, positionMs) else -1
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(top = 6.dp),
                                ) {
                                    words.forEachIndexed { k, w ->
                                        val chipBg =
                                            when {
                                                k == selectedWord -> MaterialTheme.colorScheme.primary
                                                k == activeWord -> MaterialTheme.colorScheme.tertiaryContainer
                                                else -> MaterialTheme.colorScheme.surfaceVariant
                                            }
                                        val chipFg = if (k == selectedWord) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                        Column(
                                            Modifier
                                                .background(chipBg, RoundedCornerShape(8.dp))
                                                .clickable { selectedWord = k; lastStamped = null }
                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            Text(w.text.trim(), color = chipFg, style = MaterialTheme.typography.bodyMedium)
                                            Text(formatMs(w.startMs), color = chipFg, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider()

                // Line tools
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    TextButton(onClick = {
                        if (wordMode && selectedWord > 0) edit(LyricsEditModel.split(lines, selected, selectedWord)) else splitDialog = true
                    }, enabled = lines.isNotEmpty()) { Text(stringResource(R.string.lyrics_editor_split)) }
                    TextButton(onClick = { edit(LyricsEditModel.merge(lines, selected)) }, enabled = selected < lines.lastIndex) {
                        Text(stringResource(R.string.lyrics_editor_merge))
                    }
                    TextButton(onClick = { edit(LyricsEditModel.insertAfter(lines, selected)); selected = (selected + 1).coerceAtMost(lines.lastIndex) }) {
                        Text(stringResource(R.string.lyrics_editor_insert))
                    }
                    TextButton(onClick = { edit(LyricsEditModel.delete(lines, selected)) }, enabled = lines.isNotEmpty()) {
                        Text(stringResource(R.string.delete))
                    }
                }

                // Timing: −10 ms · TAP · +10 ms
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FilledTonalButton(onClick = { nudge(-LyricsEditModel.NUDGE_MS) }, enabled = lines.isNotEmpty()) { Text("−10 ms") }
                    Button(
                        onClick = ::tap,
                        enabled = lines.isNotEmpty(),
                        modifier = Modifier.weight(1f).height(64.dp),
                    ) {
                        Text(
                            stringResource(if (wordMode) R.string.lyrics_editor_tap_word else R.string.lyrics_editor_tap_line),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    FilledTonalButton(onClick = { nudge(LyricsEditModel.NUDGE_MS) }, enabled = lines.isNotEmpty()) { Text("+10 ms") }
                }
            }
        }
    }

    if (splitDialog && selected in lines.indices) {
        val words = LyricsEditModel.wordsOf(lines[selected])
        AlertDialog(
            onDismissRequest = { splitDialog = false },
            title = { Text(stringResource(R.string.lyrics_editor_split_title)) },
            text = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    words.forEachIndexed { k, w ->
                        if (k > 0) {
                            FilledTonalButton(onClick = { edit(LyricsEditModel.split(lines, selected, k)); splitDialog = false }) {
                                Text("| " + w.text.trim())
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { splitDialog = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.lyrics_editor_discard_title)) },
            confirmButton = { TextButton(onClick = { confirmDiscard = false; onDismiss() }) { Text(stringResource(R.string.lyrics_editor_discard)) } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(stringResource(R.string.lyrics_editor_reset)) },
            text = { Text(stringResource(R.string.lyrics_editor_reset_text)) },
            confirmButton = { TextButton(onClick = { confirmReset = false; onReset(); onDismiss() }) { Text(stringResource(R.string.lyrics_editor_reset_confirm)) } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

/** What is heard right now: a device whose sound arrives late (Meine Geräte) is behind the player. */
private fun heardPosition(playerMs: Long): Long =
    (playerMs - moe.rukamori.archivetune.resona.devices.DeviceProfiles.lyricsDelayMs.value).coerceAtLeast(0L)
