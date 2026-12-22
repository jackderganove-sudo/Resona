package moe.rukamori.archivetune.resona.lossless

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.history.LosslessMatching
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.resona.DropdownMenu
import moe.rukamori.archivetune.resona.Scaffold
import moe.rukamori.archivetune.resona.TopAppBar
import moe.rukamori.archivetune.ui.component.ChipsRow
import moe.rukamori.archivetune.ui.component.SongListItem

object LosslessRoutes {
    const val PLAYLIST = "playlistId"
    const val STATUS = "lossless_status?$PLAYLIST={$PLAYLIST}"

    fun status(playlistId: String? = null) =
        if (playlistId == null) "lossless_status" else "lossless_status?$PLAYLIST=${Uri.encode(playlistId)}"
}

private enum class LosslessFilter { ALL, MISSING, IMPORTED }

/** Which songs of the library or of a playlist are imported as lossless files, and which are missing. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LosslessStatusScreen(
    navController: NavController,
    viewModel: LosslessStatusViewModel = hiltViewModel(),
) {
    val playerConnection = LocalPlayerConnection.current
    val status by viewModel.status.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val playlistId by viewModel.playlistId.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(LosslessFilter.ALL) }
    val title = stringResource(R.string.resona_lossless_title)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = navController::navigateUp) {
                        Icon(painterResource(R.drawable.arrow_back), contentDescription = stringResource(R.string.back_button_desc))
                    }
                },
            )
        },
    ) { inner ->
        val current = status
        if (current == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        val shown =
            when (filter) {
                LosslessFilter.ALL -> current.songs
                LosslessFilter.MISSING -> current.missing
                LosslessFilter.IMPORTED -> current.imported
            }
        LazyColumn(
            contentPadding = PaddingValues(top = inner.calculateTopPadding() + 8.dp, bottom = 120.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "header") {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                ) {
                    SourcePicker(
                        selected =
                            playlistId?.let { id -> playlists.firstOrNull { it.id == id }?.title.orEmpty() }
                                ?: stringResource(R.string.resona_lossless_library),
                        playlists = playlists.map { it.id to it.title },
                        onSelect = viewModel::select,
                    )
                    if (current.songs.isNotEmpty()) {
                        Text(
                            stringResource(R.string.resona_lossless_summary, current.imported.size, current.songs.size),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        LinearProgressIndicator(
                            progress = { current.imported.size.toFloat() / current.songs.size },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (!current.hasLocalFiles) {
                        Text(
                            stringResource(R.string.resona_lossless_no_files),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { navController.navigate("local_songs") { launchSingleTop = true } }) {
                            Text(stringResource(R.string.resona_lossless_open_local))
                        }
                    }
                }
            }
            if (current.songs.isNotEmpty()) {
                item(key = "filter") {
                    ChipsRow(
                        chips =
                            listOf(
                                LosslessFilter.ALL to stringResource(R.string.resona_lossless_filter_all, current.songs.size),
                                LosslessFilter.MISSING to stringResource(R.string.resona_lossless_filter_missing, current.missing.size),
                                LosslessFilter.IMPORTED to stringResource(R.string.resona_lossless_filter_imported, current.imported.size),
                            ),
                        currentValue = filter,
                        onValueUpdate = { filter = it },
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            }
            if (shown.isEmpty()) {
                item(key = "empty") {
                    Text(
                        stringResource(
                            when {
                                current.songs.isEmpty() -> R.string.resona_lossless_empty_source
                                filter == LosslessFilter.MISSING -> R.string.resona_lossless_all_imported
                                else -> R.string.resona_lossless_none_imported
                            },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            itemsIndexed(shown, key = { _, item -> item.song.id }) { index, item ->
                SongListItem(
                    song = item.song,
                    isSwipeable = false,
                    trailingContent = { StateIcon(item.state) },
                    modifier =
                        Modifier.clickable {
                            // Imported songs play from the file, the others as usual.
                            playerConnection?.playQueue(
                                ListQueue(title = title, items = shown.map { (it.file ?: it.song).toMediaItem() }, startIndex = index),
                            )
                        },
                )
            }
        }
    }
}

@Composable
private fun SourcePicker(
    selected: String,
    playlists: List<Pair<String, String>>,
    onSelect: (String?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) {
            Text(selected, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Icon(painterResource(R.drawable.expand_more), contentDescription = null, modifier = Modifier.padding(start = 8.dp).size(18.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.resona_lossless_library)) },
                onClick = {
                    open = false
                    onSelect(null)
                },
            )
            playlists.forEach { (id, name) ->
                DropdownMenuItem(
                    text = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        open = false
                        onSelect(id)
                    },
                )
            }
        }
    }
}

@Composable
private fun StateIcon(state: LosslessMatching.State) {
    val (icon, label, color) =
        when (state) {
            LosslessMatching.State.LOSSLESS ->
                Triple(R.drawable.check, R.string.resona_lossless_state_imported, MaterialTheme.colorScheme.primary)
            LosslessMatching.State.LOSSY ->
                Triple(R.drawable.radio_button_unchecked, R.string.resona_lossless_state_lossy, MaterialTheme.colorScheme.tertiary)
            LosslessMatching.State.MISSING ->
                Triple(R.drawable.radio_button_unchecked, R.string.resona_lossless_state_missing, MaterialTheme.colorScheme.onSurfaceVariant)
        }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(horizontal = 12.dp),
    ) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = color)
        Icon(painterResource(icon), contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
    }
}
