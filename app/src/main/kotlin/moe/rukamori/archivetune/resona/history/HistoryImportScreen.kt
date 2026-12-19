package moe.rukamori.archivetune.resona.history

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import moe.rukamori.archivetune.resona.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import moe.rukamori.archivetune.resona.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalDatabase
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.entities.HistoryImportEntity
import moe.rukamori.archivetune.history.HistoryImport
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

object HistoryImportRoutes {
    const val IMPORT = "settings/history_import"
}

/** Texts shared by screen and notification; same wording as the iPad (HistoryImportView.swift). */
object HistoryImportTexts {
    fun phase(
        context: Context,
        state: HistoryImporter.State.Running,
    ): String =
        when (state.phase) {
            HistoryImporter.Phase.READING -> context.getString(R.string.resona_history_import_reading)
            HistoryImporter.Phase.LASTFM_PAGES -> context.getString(R.string.resona_history_import_lastfm_pages, state.done, state.total)
            HistoryImporter.Phase.MATCHING -> context.getString(R.string.resona_history_import_matching, state.done, state.total)
        }

    fun failure(
        context: Context,
        reason: HistoryImporter.Failure,
    ): String =
        context.getString(
            when (reason) {
                HistoryImporter.Failure.NO_ENTRIES -> R.string.resona_history_import_error_empty
                HistoryImporter.Failure.UNKNOWN_FORMAT -> R.string.resona_history_import_error_format
                HistoryImporter.Failure.LASTFM_USER -> R.string.resona_history_import_error_user
                HistoryImporter.Failure.LASTFM_KEY -> R.string.resona_history_import_error_key
                HistoryImporter.Failure.NETWORK -> R.string.resona_history_import_error_network
                HistoryImporter.Failure.OTHER -> R.string.resona_history_import_error_other
            },
        )

    fun sourceName(
        context: Context,
        key: String,
    ): String =
        when (HistoryImport.Source.of(key)) {
            HistoryImport.Source.LASTFM -> "Last.fm"
            HistoryImport.Source.SPOTIFY -> "Spotify"
            HistoryImport.Source.YOUTUBE -> context.getString(R.string.resona_history_import_source_youtube)
            null -> key
        }
}

/** Round 18 point 3: Settings › Listen history › Import history. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryImportScreen(navController: NavController) {
    val context = LocalContext.current
    val database = LocalDatabase.current
    val scope = rememberCoroutineScope()
    val state by HistoryImporter.state.collectAsState()
    val imports by database.historyImports().collectAsState(initial = emptyList())
    var user by rememberSaveable { mutableStateOf("") }
    var undoTarget by remember { mutableStateOf<HistoryImportEntity?>(null) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) HistoryImportService.analyzeFiles(context, uris)
        }
    val dateFormat = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    val busy = state is HistoryImporter.State.Running || state is HistoryImporter.State.Importing

    undoTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { undoTarget = null },
            title = { Text(stringResource(R.string.resona_history_import_undo_title)) },
            text = { Text(stringResource(R.string.resona_history_import_undo_text, target.eventCount + target.skipCount)) },
            confirmButton = {
                TextButton(onClick = {
                    undoTarget = null
                    scope.launch { HistoryImporter.undo(database, target.id) }
                }) { Text(stringResource(R.string.resona_history_import_undo)) }
            },
            dismissButton = { TextButton(onClick = { undoTarget = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.resona_history_import_title)) },
                navigationIcon = {
                    IconButton(onClick = navController::navigateUp) {
                        Icon(painterResource(R.drawable.arrow_back), contentDescription = null)
                    }
                },
            )
        },
    ) { inner ->
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = inner.calculateTopPadding() + 8.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "intro") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.resona_history_import_intro), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.resona_history_import_hint_lastfm), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.resona_history_import_hint_spotify), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.resona_history_import_hint_youtube), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item(key = "actions") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { picker.launch(arrayOf("application/json", "text/csv", "text/comma-separated-values", "text/html", "text/plain", "application/octet-stream")) },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.resona_history_import_pick_files)) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = user,
                            onValueChange = { user = it },
                            label = { Text(stringResource(R.string.resona_history_import_lastfm_user)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { if (user.isNotBlank() && !busy) HistoryImportService.analyzeLastFm(context, user) }),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = { HistoryImportService.analyzeLastFm(context, user) },
                            enabled = user.isNotBlank() && !busy,
                        ) { Text(stringResource(R.string.resona_history_import_load)) }
                    }
                }
            }
            item(key = "state") {
                when (val s = state) {
                    is HistoryImporter.State.Running ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(HistoryImportTexts.phase(context, s), style = MaterialTheme.typography.bodyMedium)
                                if (s.total > 0 && s.phase != HistoryImporter.Phase.READING) {
                                    LinearProgressIndicator(progress = { s.done.toFloat() / s.total }, modifier = Modifier.fillMaxWidth())
                                } else {
                                    LinearProgressIndicator(Modifier.fillMaxWidth())
                                }
                                Text(stringResource(R.string.resona_history_import_background), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                TextButton(onClick = { HistoryImportService.cancel(context) }) { Text(stringResource(R.string.cancel)) }
                            }
                        }
                    HistoryImporter.State.Importing ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(stringResource(R.string.resona_history_import_writing))
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                        }
                    is HistoryImporter.State.Preview -> PreviewCard(s.plan, dateFormat)
                    is HistoryImporter.State.Done ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp)) {
                                Text(stringResource(R.string.resona_history_import_done, s.events + s.skips))
                                TextButton(onClick = { HistoryImporter.reset() }) { Text(stringResource(android.R.string.ok)) }
                            }
                        }
                    is HistoryImporter.State.Failed ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp)) {
                                Text(HistoryImportTexts.failure(context, s.reason), color = MaterialTheme.colorScheme.error)
                                TextButton(onClick = { HistoryImporter.reset() }) { Text(stringResource(android.R.string.ok)) }
                            }
                        }
                    HistoryImporter.State.Idle -> Unit
                }
            }
            (state as? HistoryImporter.State.Preview)?.plan?.preview?.unmatched?.takeIf { it.isNotEmpty() }?.let { unmatched ->
                item(key = "unmatched_title") {
                    Text(
                        stringResource(R.string.resona_history_import_unmatched, unmatched.sumOf { it.third }),
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
                items(unmatched.take(300), key = { "u:" + it.first + "|" + it.second }) { (title, artist, count) ->
                    Text(
                        "$title – $artist" + if (count > 1) " (×$count)" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (imports.isNotEmpty()) {
                item(key = "imports_title") {
                    Text(stringResource(R.string.resona_history_import_past), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                }
                items(imports, key = { "i:" + it.id }) { imp ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text(HistoryImportTexts.sourceName(context, imp.source) + " · " + imp.label, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                stringResource(R.string.resona_history_import_entry_line, imp.eventCount + imp.skipCount, imp.createdAt.format(dateFormat)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { undoTarget = imp }, enabled = !busy) { Text(stringResource(R.string.resona_history_import_undo)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewCard(
    plan: HistoryImporter.Plan,
    dateFormat: DateTimeFormatter,
) {
    val context = LocalContext.current
    val p = plan.preview
    fun date(ms: Long?) = ms?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFormat) } ?: "–"
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.resona_history_import_preview), style = MaterialTheme.typography.titleMedium)
            Text(HistoryImportTexts.sourceName(context, plan.source.key) + " · " + plan.label, style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.resona_history_import_count, p.total))
            Text(stringResource(R.string.resona_history_import_range, date(p.firstMs), date(p.lastMs)))
            Text(stringResource(R.string.resona_history_import_rate, p.matchPercent, p.matched, p.total))
            Text(stringResource(R.string.resona_history_import_duplicates, p.duplicates))
            Text(stringResource(R.string.resona_history_import_to_import, p.toImport), style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { HistoryImportService.commit(context) }, enabled = p.toImport > 0) {
                    Text(stringResource(R.string.resona_history_import_confirm))
                }
                OutlinedButton(onClick = { HistoryImporter.reset() }) { Text(stringResource(R.string.resona_history_import_discard)) }
            }
        }
    }
}
