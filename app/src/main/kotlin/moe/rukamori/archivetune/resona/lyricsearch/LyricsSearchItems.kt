/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.lyricsearch

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.CONTENT_TYPE_LIST
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.playback.PlayerConnection
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.ui.component.SongListItem
import moe.rukamori.archivetune.utils.makeTimeString

/** Songs found by their lyrics, each with the line; tapping the line starts there. */
@OptIn(ExperimentalFoundationApi::class)
fun LazyListScope.lyricsSearchItems(
    found: List<LyricsSearchItem>,
    activeId: String?,
    isPlaying: Boolean,
    onPlay: (LyricsSearchItem, positionMs: Long) -> Unit,
    onMenu: (Song) -> Unit,
) {
    items(found, key = { "lyrics:${it.song.id}" }, contentType = { CONTENT_TYPE_LIST }) { item ->
        Column(Modifier.animateItem()) {
            SongListItem(
                song = item.song,
                showInLibraryIcon = true,
                isActive = item.song.id == activeId,
                isPlaying = isPlaying,
                trailingContent = {
                    IconButton(onClick = { onMenu(item.song) }) {
                        Icon(painterResource(R.drawable.more_vert), contentDescription = null)
                    }
                },
                modifier = Modifier.combinedClickable(onClick = { onPlay(item, 0L) }, onLongClick = { onMenu(item.song) }),
            )
            FoundLine(item.hit, onPlay = { onPlay(item, it) })
        }
    }
}

@Composable
private fun FoundLine(hit: LyricsHit, onPlay: (Long) -> Unit) {
    val time = hit.timeMs
    val label = stringResource(R.string.resona_lyrics_search_play_line)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier =
            Modifier
                .padding(start = 72.dp, end = 16.dp, bottom = 4.dp)
                .clip(RoundedCornerShape(8.dp))
                .then(if (time != null) Modifier.clickable(onClickLabel = label) { onPlay(time) } else Modifier)
                .heightIn(min = if (time != null) 40.dp else 0.dp)
                .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        if (time != null) {
            Icon(
                painterResource(R.drawable.play),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = hit.snippet,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (time != null) {
            Text(
                text = makeTimeString(time),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** How many songs cannot be found by their lyrics yet, and the button that loads them. */
@Composable
fun MissingLyricsCard(viewModel: LyricsSearchViewModel) {
    val missing by viewModel.missing.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val progress = loading
    val running = progress?.state == LyricsLoading.State.RUNNING
    if (missing == 0 && !running) return
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text =
                        when {
                            running ->
                                stringResource(R.string.resona_lyrics_search_loading, progress.done, progress.total, progress.found)
                            progress?.state == LyricsLoading.State.FAILED ->
                                stringResource(R.string.resona_lyrics_search_failed, missing)
                            else -> pluralStringResource(R.plurals.resona_lyrics_search_missing, missing, missing)
                        },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = if (running) viewModel::stopLoading else viewModel::loadMissing) {
                    Text(stringResource(if (running) R.string.resona_lyrics_search_stop else R.string.resona_lyrics_search_load))
                }
            }
            if (running && progress.total > 0) {
                LinearProgressIndicator(
                    progress = { progress.done.toFloat() / progress.total },
                    modifier = Modifier.fillMaxWidth().padding(end = 8.dp, top = 4.dp, bottom = 4.dp),
                )
            }
        }
    }
}

fun PlayerConnection.playFoundLyrics(
    title: String,
    found: List<LyricsSearchItem>,
    start: LyricsSearchItem,
    positionMs: Long,
) {
    playQueue(
        ListQueue(
            title = title,
            items = found.map { it.song.toMediaItem() },
            startIndex = found.indexOfFirst { it.song.id == start.song.id }.coerceAtLeast(0),
            position = positionMs,
        ),
    )
}

/** Opens all songs found by their lyrics. */
@Composable
fun LyricsSearchHeader(onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
            contentColor = MaterialTheme.colorScheme.primary,
            shape = RoundedCornerShape(10.dp),
        ) {
            Icon(painterResource(R.drawable.lyrics), contentDescription = null, modifier = Modifier.padding(9.dp).size(18.dp))
        }
        Text(
            text = stringResource(R.string.resona_lyrics_search_header),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Icon(
            painterResource(R.drawable.navigate_next),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun LyricsReadingLine() {
    Text(
        text = stringResource(R.string.resona_lyrics_search_reading),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    )
}
