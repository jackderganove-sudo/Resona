/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona

import android.content.Context
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.utils.completed
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.resona.ResonaPlaylistTools.ToolSong
import timber.log.Timber

/**
 * Adds a whole playlist to other playlists; songs that are already in the
 * target are skipped (same rule as "remove duplicates"). Same behaviour as
 * PlaylistMerge in Resona for iPad.
 */
object PlaylistMerge {
    data class Outcome(
        val added: Int,
        val skipped: Int,
        val failed: Int,
    )

    /** Outlives the menu it was started from, so closing the menu never leaves a half-filled playlist. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** One merge at a time: a second one has to see the songs the first one added. */
    private val mutex = Mutex()

    private const val BATCH_SIZE = 50
    private const val QUERY_CHUNK = 500
    private val youTubeVideoId = Regex("[A-Za-z0-9_-]{11}")

    /** Runs in the background and reports the result for every target as a toast. */
    fun start(
        context: Context,
        database: MusicDatabase,
        isLoggedIn: Boolean,
        targets: List<Playlist>,
        loadSongIds: suspend () -> List<String>,
    ) {
        val appContext = context.applicationContext
        scope.launch {
            mutex.withLock {
                if (isLoggedIn && targets.any { it.playlist.browseId != null }) {
                    toast(appContext, appContext.getString(R.string.resona_merge_running))
                }
                val source =
                    attempt { songs(database, loadSongIds()) }.orEmpty()
                if (source.isEmpty()) {
                    toast(appContext, appContext.getString(R.string.resona_merge_no_songs))
                    return@withLock
                }
                targets.forEach { target ->
                    val outcome =
                        attempt { merge(database, isLoggedIn, target, source) }
                    toast(appContext, message(appContext, target.playlist.name, outcome))
                }
            }
        }
    }

    private suspend fun merge(
        database: MusicDatabase,
        isLoggedIn: Boolean,
        target: Playlist,
        source: List<Song>,
    ): Outcome {
        val browseId = target.playlist.browseId?.takeIf { isLoggedIn }
        // The local copy of a YouTube playlist can be empty or out of date: compare with YouTube itself.
        val remote = browseId?.let { YouTube.playlist(it).completed().getOrThrow().songs }.orEmpty()
        val local = database.playlistSongs(target.id).first()

        val missing =
            ResonaPlaylistTools.missingSongs(
                existing = ResonaPlaylistTools.from(local) + remote.map(::toolSong),
                source = source.mapIndexed(::toolSong),
            )
        val skipped = source.size - missing.size
        if (missing.isEmpty()) return Outcome(added = 0, skipped = skipped, failed = 0)

        val ids = missing.map(ToolSong::songId)
        val entries: List<Pair<String, String?>> =
            if (browseId == null) ids.map { it to null } else addToYouTube(browseId, ids, remote)

        if (entries.isNotEmpty()) {
            database.withTransaction {
                // Never opened on this device: store the songs it already has too, not only the new ones.
                val known =
                    if (local.isEmpty()) {
                        remote.forEach { insert(it.toMediaMetadata()) }
                        remote.map { it.id to it.setVideoId }
                    } else {
                        emptyList()
                    }
                val nextPosition = local.maxOfOrNull { it.map.position + 1 } ?: 0
                addSongEntriesToPlaylist(target.copy(songCount = nextPosition), known + entries)
            }
        }
        return Outcome(added = entries.size, skipped = skipped, failed = ids.size - entries.size)
    }

    /** Returns the songs YouTube accepted, with their entry ids. */
    private suspend fun addToYouTube(
        browseId: String,
        ids: List<String>,
        before: List<SongItem>,
    ): List<Pair<String, String?>> {
        val accepted = ArrayList<Pair<String, String?>>()
        // Local files and Mixcloud/SoundCloud entries do not exist on YouTube.
        for (batch in ids.filter(youTubeVideoId::matches).chunked(BATCH_SIZE)) {
            val entryIds = YouTube.addSongsToPlaylist(browseId, batch).getOrNull()
            if (entryIds != null) {
                accepted += batch.zip(entryIds)
                continue
            }
            // One unavailable song fails the whole batch, possibly after some were added:
            // look at what arrived and add only the rest one by one.
            val beforeIds = before.mapTo(HashSet(), SongItem::id)
            val now =
                YouTube.playlist(browseId).completed().getOrNull()?.songs
                    ?: break
            val arrived = now.filter { it.id !in beforeIds }.associate { it.id to it.setVideoId }
            for (id in batch) {
                if (id in arrived) {
                    accepted += id to arrived[id]
                } else {
                    YouTube.addToPlaylist(browseId, id).onSuccess { accepted += id to it }
                }
            }
        }
        return accepted
    }

    /** The songs in the order of [ids]. */
    private suspend fun songs(
        database: MusicDatabase,
        ids: List<String>,
    ): List<Song> {
        val byId = ids.distinct().chunked(QUERY_CHUNK).flatMap { database.getSongsByIds(it) }.associateBy { it.id }
        return ids.mapNotNull(byId::get)
    }

    private fun toolSong(
        index: Int,
        song: Song,
    ) = ToolSong(
        songId = song.id,
        title = song.song.title,
        artist = song.artists.firstOrNull()?.name.orEmpty(),
        album = null,
        durationSeconds = song.song.duration,
        position = index,
    )

    private fun toolSong(song: SongItem) =
        ToolSong(
            songId = song.id,
            title = song.title,
            artist = song.artists.firstOrNull()?.name.orEmpty(),
            album = null,
            durationSeconds = song.duration ?: 0,
            position = 0,
        )

    private suspend fun <T> attempt(block: suspend () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "Adding a playlist to a playlist failed")
            null
        }

    private fun message(
        context: Context,
        name: String,
        outcome: Outcome?,
    ): String {
        val resources = context.resources
        return when {
            outcome == null || (outcome.added == 0 && outcome.failed > 0) ->
                context.getString(R.string.resona_merge_failed, name)
            outcome.added == 0 -> context.getString(R.string.resona_merge_nothing_new, name)
            else ->
                buildList {
                    add(resources.getQuantityString(R.plurals.resona_merge_added, outcome.added, outcome.added, name))
                    if (outcome.skipped > 0) {
                        add(resources.getQuantityString(R.plurals.resona_merge_skipped, outcome.skipped, outcome.skipped))
                    }
                    if (outcome.failed > 0) {
                        add(resources.getQuantityString(R.plurals.resona_merge_not_added, outcome.failed, outcome.failed))
                    }
                }.joinToString(", ")
        }
    }

    private suspend fun toast(
        context: Context,
        text: String,
    ) = withContext(Dispatchers.Main) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }
}
