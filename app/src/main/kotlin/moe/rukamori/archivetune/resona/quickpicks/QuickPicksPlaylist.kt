/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.quickpicks

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.PlaylistSongMap
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.playback.DownloadUtil
import moe.rukamori.archivetune.ui.component.MenuSection
import moe.rukamori.archivetune.ui.component.MenuSheetLayout
import moe.rukamori.archivetune.ui.utils.HeaderDownloadItem
import moe.rukamori.archivetune.ui.utils.sendAddMissingDownloads
import moe.rukamori.archivetune.utils.dataStore
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject

/**
 * Songs downloaded with "Speichern und offline laden". They were picked by Resona, so these
 * downloads must not count as taste, else the quick picks would feed themselves.
 */
val QuickPickSavedIdsKey = stringSetPreferencesKey("resona_quick_pick_saved_ids")

/** Saves the next quick picks as a playlist on this device. */
class QuickPicksPlaylistRepository
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val database: MusicDatabase,
        private val downloadUtil: DownloadUtil,
    ) {
        suspend fun save(
            songs: List<MediaMetadata>,
            download: Boolean,
        ) = withContext(Dispatchers.IO) {
            val now = LocalDateTime.now()
            val time = now.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT))
            val playlist =
                PlaylistEntity(
                    name = "${context.getString(R.string.quick_picks)} $time",
                    bookmarkedAt = now,
                    isEditable = true,
                )
            database.withTransaction {
                insert(playlist)
                songs.forEachIndexed { index, song ->
                    insert(song)
                    insert(PlaylistSongMap(playlistId = playlist.id, songId = song.id, position = index))
                }
            }
            if (download) {
                val downloads = downloadUtil.downloads.value
                val newIds = songs.map { it.id }.filter { it !in downloads }
                context.dataStore.edit { it[QuickPickSavedIdsKey] = it[QuickPickSavedIdsKey].orEmpty() + newIds }
                sendAddMissingDownloads(
                    context = context,
                    songs = songs.map { HeaderDownloadItem(id = it.id, title = it.title) },
                    downloads = downloads,
                )
            }
        }

        companion object {
            const val SONG_COUNT = 50
        }
    }

@Composable
fun QuickPicksSaveMenu(
    onSave: (download: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    MenuSheetLayout(hero = {}) {
        MenuSection(title = stringResource(R.string.resona_quick_picks_save_title, QuickPicksPlaylistRepository.SONG_COUNT)) {
            action(
                title = stringResource(R.string.resona_quick_picks_save),
                icon = R.drawable.playlist_add,
                onClick = {
                    onDismiss()
                    onSave(false)
                },
            )
            action(
                title = stringResource(R.string.resona_quick_picks_save_offline),
                icon = R.drawable.download,
                onClick = {
                    onDismiss()
                    onSave(true)
                },
            )
        }
    }
}
