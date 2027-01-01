/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.queue

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.playback.PlayerConnection
import moe.rukamori.archivetune.resona.DropdownMenu
import moe.rukamori.archivetune.resona.shuffle.GuestDjChip
import moe.rukamori.archivetune.resona.shuffle.rememberGuestDjOffered
import moe.rukamori.archivetune.ui.component.DefaultDialog
import moe.rukamori.archivetune.ui.component.YouTubeListItem
import moe.rukamori.archivetune.utils.rememberPreference

/**
 * "Nichts geht verloren" in the queue sheet: bring back the queue before a wrong tap, and
 * find a replacement for songs that no longer exist. Shows nothing when there is neither.
 */
@Composable
fun QueueRescueChips(
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val connection = LocalPlayerConnection.current ?: return
    val restoreOn by rememberPreference(RestoreQueueKey, true)
    val skipOn by rememberPreference(SkipGoneSongsKey, true)
    val previousQueues by connection.service.previousQueues.queues.collectAsStateWithLifecycle()
    val gone by connection.service.goneSongs.open.collectAsStateWithLifecycle()
    val current by connection.queue.collectAsStateWithLifecycle()
    val offered =
        remember(previousQueues, current.windows, restoreOn, enabled) {
            if (!restoreOn || !enabled) {
                emptyList()
            } else {
                // The same songs are playing already (a cleared queue that was undone, for example).
                val playing = current.windows.mapTo(HashSet()) { it.mediaItem.mediaId }
                previousQueues.filterNot { it.songIds.toSet() == playing }
            }
        }
    val goneOffered = if (skipOn && enabled) gone else emptyList()
    // Songs shaken away: the bar at the top is hidden behind the queue sheet.
    val repick by connection.service.nextSongsRepick.collectAsStateWithLifecycle()
    val undoRepick = repick?.undo?.takeIf { enabled }
    val guestDj = rememberGuestDjOffered(connection, enabled)
    if (offered.isEmpty() && goneOffered.isEmpty() && undoRepick == null && !guestDj) return

    var menuOpen by remember { mutableStateOf(false) }
    var replacing by remember { mutableStateOf<GoneSong?>(null) }

    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // First: it is rare and would be off the screen behind the other two.
        goneOffered.firstOrNull()?.let { first ->
            AssistChip(
                onClick = { replacing = first },
                label = {
                    Text(pluralStringResource(R.plurals.resona_gone_chip, goneOffered.size, goneOffered.size))
                },
                leadingIcon = {
                    Icon(painterResource(R.drawable.error), null, Modifier.size(AssistChipDefaults.IconSize))
                },
            )
        }
        undoRepick?.let { undo ->
            AssistChip(
                onClick = undo,
                label = { Text(stringResource(R.string.resona_shake_undo)) },
                leadingIcon = {
                    Icon(painterResource(R.drawable.resona_undo), null, Modifier.size(AssistChipDefaults.IconSize))
                },
            )
        }
        if (guestDj) GuestDjChip()
        offered.firstOrNull()?.let { previous ->
            AssistChip(
                onClick = { connection.service.restorePreviousQueue(previous) },
                label = {
                    Text(
                        stringResource(R.string.resona_queue_back_to, previous.label),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 220.dp),
                    )
                },
                leadingIcon = {
                    Icon(painterResource(R.drawable.resona_undo), null, Modifier.size(AssistChipDefaults.IconSize))
                },
            )
        }
        if (offered.size > 1) {
            Box {
                AssistChip(
                    onClick = { menuOpen = true },
                    label = { Text(stringResource(R.string.resona_queue_earlier)) },
                    leadingIcon = {
                        Icon(painterResource(R.drawable.history), null, Modifier.size(AssistChipDefaults.IconSize))
                    },
                )
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    offered.forEach { previous ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(previous.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val count = previous.queue.items.size
                                    Text(
                                        pluralStringResource(R.plurals.n_song, count, count),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            },
                            onClick = {
                                menuOpen = false
                                connection.service.restorePreviousQueue(previous)
                            },
                        )
                    }
                }
            }
        }
    }

    replacing?.let { song ->
        ReplaceGoneSongDialog(
            gone = song,
            onReplace = { replacement ->
                connection.service.replaceGoneSong(song, replacement)
                replacing = goneOffered.firstOrNull { it.song.id != song.song.id }
            },
            onNoReplacement = {
                connection.service.goneSongs.close(song.song.id)
                replacing = goneOffered.firstOrNull { it.song.id != song.song.id }
            },
            onDismiss = { replacing = null },
        )
    }
}

@Composable
private fun ReplaceGoneSongDialog(
    gone: GoneSong,
    onReplace: (MediaMetadata) -> Unit,
    onNoReplacement: () -> Unit,
    onDismiss: () -> Unit,
) {
    var attempt by remember(gone.song.id) { mutableIntStateOf(0) }
    val result by produceState<Result<List<SongItem>>?>(null, gone.song.id, attempt) {
        value = null
        value = SongReplacements.find(gone.song)
    }
    val songs = result?.getOrNull().orEmpty()
    DefaultDialog(
        onDismiss = onDismiss,
        title = { Text(stringResource(R.string.resona_gone_title, gone.song.title)) },
        contentScrollable = true,
        constrainContentHeight = true,
        buttons = {
            TextButton(onClick = onNoReplacement) { Text(stringResource(R.string.resona_gone_no_replacement)) }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    ) {
        when {
            result == null ->
                CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(24.dp))

            songs.isEmpty() -> {
                Text(
                    stringResource(
                        if (result?.isFailure == true) R.string.resona_gone_search_failed else R.string.resona_gone_nothing_found,
                    ),
                )
                if (result?.isFailure == true) {
                    TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.retry)) }
                }
            }

            else -> {
                Text(
                    stringResource(R.string.resona_gone_choose),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                songs.forEach { song ->
                    YouTubeListItem(
                        item = song,
                        isSwipeable = false,
                        modifier = Modifier.clickable { onReplace(song.toMediaMetadata()) },
                    )
                }
            }
        }
    }
}

/** After the player was swiped away: a few seconds to get the queue back. */
@Composable
fun DismissedQueueOffer(
    connection: PlayerConnection,
    modifier: Modifier = Modifier,
) {
    val dismissedAt by connection.service.dismissedQueue.collectAsStateWithLifecycle()
    val previousQueues by connection.service.previousQueues.queues.collectAsStateWithLifecycle()
    val previous = previousQueues.firstOrNull { it.savedAt == dismissedAt }
    // Keeps its text while it fades out.
    var shown by remember { mutableStateOf<PreviousQueue?>(null) }
    LaunchedEffect(previous) {
        if (previous != null) {
            shown = previous
            delay(OFFER_MS)
            connection.service.dismissedQueue.compareAndSet(previous.savedAt, null)
        }
    }
    AnimatedVisibility(
        visible = previous != null,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        shown?.let { queue ->
            Snackbar(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
                action = {
                    TextButton(
                        onClick = {
                            connection.service.dismissedQueue.value = null
                            connection.service.restorePreviousQueue(queue)
                        },
                    ) {
                        Text(stringResource(R.string.resona_queue_bring_back), color = MaterialTheme.colorScheme.primary)
                    }
                },
            ) {
                Text(
                    stringResource(R.string.resona_queue_ended, queue.label),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private const val OFFER_MS = 8_000L
