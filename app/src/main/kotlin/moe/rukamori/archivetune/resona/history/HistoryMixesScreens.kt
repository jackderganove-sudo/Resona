package moe.rukamori.archivetune.resona.history

import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.ThumbnailCornerRadius
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.history.HistoryMixes
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.ui.component.SongListItem

object HistoryMixRoutes {
    const val MIX = "history_mix/{kind}"

    fun mix(kind: HistoryMixes.Kind) = "history_mix/${kind.name}"
}

/**
 * Round 18 point 2: home section "Für dich aus deinem Verlauf" with one card per mix.
 * Hidden completely while the history is too short or no mix has enough songs.
 */
@Composable
fun HistoryMixesShelf(
    navController: NavController,
    header: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HistoryMixesViewModel = hiltViewModel(),
) {
    val mixes = viewModel.mixes.collectAsState().value
    if (mixes.isNullOrEmpty()) return
    val context = LocalContext.current
    Column(modifier) {
        header()
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(mixes, key = { it.mix.kind.name }) { mix ->
                Column(
                    modifier =
                        Modifier
                            .width(150.dp)
                            .clip(RoundedCornerShape(ThumbnailCornerRadius))
                            .clickable { navController.navigate(HistoryMixRoutes.mix(mix.mix.kind)) },
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    MixCollage(mix, Modifier.size(150.dp))
                    Text(HistoryMixTexts.title(context, mix.mix), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        HistoryMixTexts.subtitle(context, mix.mix),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Four covers in a 2×2 grid (fewer covers: the first one large). */
@Composable
private fun MixCollage(
    mix: HistoryMixUi,
    modifier: Modifier = Modifier,
) {
    val covers = mix.songs.mapNotNull { it.song.thumbnailUrl }.distinct().take(4)
    Box(modifier.clip(RoundedCornerShape(ThumbnailCornerRadius)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (covers.size < 4) {
            AsyncImage(model = covers.firstOrNull(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Column {
                covers.chunked(2).forEach { row ->
                    Row(Modifier.weight(1f)) {
                        row.forEach { url ->
                            AsyncImage(
                                model = url,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.weight(1f).fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** One history mix: play, shuffle, save as playlist, song list. */
@Composable
fun HistoryMixScreen(
    kindName: String,
    navController: NavController,
    viewModel: HistoryMixesViewModel = hiltViewModel(),
) {
    val mixes = viewModel.mixes.collectAsState().value
    val mix = mixes?.firstOrNull { it.mix.kind.name == kindName }
    val context = LocalContext.current
    val playerConnection = LocalPlayerConnection.current
    val scope = rememberCoroutineScope()
    if (mixes == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    if (mix == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            TextButton(onClick = { navController.navigateUp() }) { Text(stringResource(R.string.resona_history_mix_gone)) }
        }
        return
    }
    val title = HistoryMixTexts.title(context, mix.mix)
    fun play(start: Int, shuffle: Boolean) {
        val songs = if (shuffle) mix.songs.shuffled() else mix.songs
        playerConnection?.playQueue(ListQueue(title = title, items = songs.map { it.toMediaItem() }, startIndex = if (shuffle) 0 else start))
    }
    LazyColumn(contentPadding = PaddingValues(top = 56.dp, bottom = 112.dp), modifier = Modifier.fillMaxSize()) {
        item(key = "header") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MixCollage(mix, Modifier.size(112.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(title, style = MaterialTheme.typography.headlineSmall)
                        Text(HistoryMixTexts.subtitle(context, mix.mix), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            context.resources.getQuantityString(R.plurals.resona_history_mix_songs, mix.songs.size, mix.songs.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { play(0, false) }) { Text(stringResource(R.string.play)) }
                    OutlinedButton(onClick = { play(0, true) }) { Text(stringResource(R.string.shuffle)) }
                    TextButton(onClick = {
                        scope.launch {
                            val name = viewModel.saveAsPlaylist(context, mix)
                            Toast.makeText(context, context.getString(R.string.resona_history_mix_saved, name), Toast.LENGTH_SHORT).show()
                        }
                    }) { Text(stringResource(R.string.resona_history_mix_save)) }
                }
            }
        }
        itemsIndexed(mix.songs, key = { _, song -> song.id }) { index, song ->
            SongListItem(song = song, modifier = Modifier.clickable { play(index, false) })
        }
    }
}
