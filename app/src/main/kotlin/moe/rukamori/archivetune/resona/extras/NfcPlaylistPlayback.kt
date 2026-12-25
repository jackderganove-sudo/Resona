/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.extras

import android.content.Intent
import android.nfc.NfcAdapter
import kotlinx.coroutines.flow.first
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.playback.queues.Queue
import moe.rukamori.archivetune.playback.queues.YouTubeQueue
import moe.rukamori.archivetune.resona.playingfrom.PlayingFromRoutes

/** Starts the playlist of a scanned sticker. */
object NfcPlaylistPlayback {
    /**
     * The sticker's link when this intent comes from holding the phone to it. The intent is used
     * up by this: when Android opens the app again with it (turning the phone, recent apps),
     * the playlist must not start once more.
     */
    fun take(intent: Intent): NfcPlaylistLink? {
        if (intent.action != NfcAdapter.ACTION_NDEF_DISCOVERED) return null
        val link = NfcPlaylistLink.parse(intent.dataString) ?: return null
        val again = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        intent.action = Intent.ACTION_MAIN
        intent.data = null
        return link.takeUnless { again }
    }

    /** Title and queue; null when the playlist no longer exists or is empty. */
    suspend fun load(database: MusicDatabase, link: NfcPlaylistLink): Pair<String, Queue>? {
        val playlist =
            link.localId?.let { database.playlist(it).first() }
                ?: link.browseId?.let { database.playlistByBrowseId(it).first() }
        if (playlist != null) {
            val songs = database.getPlaylistSongs(playlist.id).map { it.song.toMediaItem() }
            if (songs.isNotEmpty()) {
                return playlist.playlist.name to
                    ListQueue(
                        title = playlist.playlist.name,
                        items = if (link.shuffle) songs.shuffled() else songs,
                        sourceRoute = PlayingFromRoutes.localPlaylist(playlist.id),
                    )
            }
        }
        // Not saved on this phone (any more), or its songs were never loaded.
        val browseId = link.browseId ?: playlist?.playlist?.browseId ?: return null
        val online = YouTube.playlist(browseId).getOrThrow().playlist
        val shuffled = online.shuffleEndpoint?.takeIf { link.shuffle }
        val queue =
            if (shuffled != null) {
                YouTubeQueue.shuffledPlaylist(browseId, shuffled)
            } else {
                YouTubeQueue.playlist(online.playEndpoint ?: online.shuffleEndpoint ?: return null)
            }
        return online.title to queue
    }
}
