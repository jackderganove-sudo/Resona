/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.extras

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.LocalDatabase
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.utils.rememberPreference
import timber.log.Timber

/** How many of the songs that are about to be added each playlist already holds. */
data class AlreadyIn(
    val songCount: Int = 0,
    val songsPerPlaylist: Map<String, Int> = emptyMap(),
) {
    fun count(playlistId: String): Int = songsPerPlaylist[playlistId] ?: 0

    /** Names for the line at the top; only for a single song, a list of songs is marked per playlist. */
    fun names(playlists: List<Playlist>): List<String> =
        if (songCount != 1) emptyList() else playlists.filter { count(it.id) > 0 }.map { it.playlist.name }

    companion object {
        /** Old Android versions allow 999 values in one query. */
        private const val MAX_IDS = 900

        suspend fun load(database: MusicDatabase, songIds: List<String>): AlreadyIn {
            val ids = songIds.distinct()
            val perPlaylist = HashMap<String, Int>()
            ids.chunked(MAX_IDS).forEach { chunk ->
                database.playlistsContaining(chunk).forEach { row -> perPlaylist.merge(row.playlistId, row.songCount, Int::plus) }
            }
            return AlreadyIn(ids.size, perPlaylist)
        }
    }
}

/** Looks again when [playlists] change, for example after a song was added. Empty while switched off. */
@Composable
fun rememberAlreadyIn(
    visible: Boolean,
    playlists: List<Playlist>,
    songIds: suspend () -> List<String>,
): AlreadyIn {
    val database = LocalDatabase.current
    val enabled by rememberPreference(AlreadyInKey, true)
    var result by remember { mutableStateOf(AlreadyIn()) }
    LaunchedEffect(visible, enabled, playlists) {
        if (!visible || !enabled) {
            result = AlreadyIn()
            return@LaunchedEffect
        }
        try {
            result = withContext(Dispatchers.IO) { AlreadyIn.load(database, songIds()) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Could not look up the playlists of a song")
        }
    }
    return result
}

/** "Already in: Party, Summer and 2 more". */
@Composable
fun AlreadyInLine(names: List<String>) {
    if (names.isEmpty()) return
    val shown = names.take(SHOWN_NAMES).joinToString()
    val more = names.size - SHOWN_NAMES
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.library_add_check),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text =
                if (more > 0) {
                    pluralStringResource(R.plurals.resona_already_in_more, more, shown, more)
                } else {
                    stringResource(R.string.resona_already_in, shown)
                },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Mark on one playlist: "already in" for one song, "3 of 12 already in" for several; null when none is. */
@Composable
fun alreadyInMark(alreadyIn: AlreadyIn, playlistId: String): String? {
    val count = alreadyIn.count(playlistId)
    return when {
        count == 0 -> null
        alreadyIn.songCount == 1 -> stringResource(R.string.resona_already_in_mark)
        else -> stringResource(R.string.resona_already_in_mark_of, count, alreadyIn.songCount)
    }
}

private const val SHOWN_NAMES = 3
