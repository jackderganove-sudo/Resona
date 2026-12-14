package dev.jackderganove.resona.desktop.player

import dev.jackderganove.resona.desktop.data.Track

import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint

/** YouTube Music access through the shared :core module (no account, no history reporting). */
object YouTubeTracks {
    fun SongItem.toTrack(): Track =
        Track(
            id = id,
            title = title,
            artists = artists.joinToString(", ") { it.name },
            album = album?.name,
            durationMs = duration?.let { it * 1000L },
            thumbnail = thumbnail.let(::sizedThumbnail),
        )

    /** lh3 thumbnails can be resized via the "=w…-h…" suffix; 226 px is enough for lists and the player bar. */
    fun sizedThumbnail(url: String, size: Int = 226): String =
        if (url.contains("googleusercontent.com") && url.contains("=w")) url.substringBefore("=w") + "=w$size-h$size-l90-rj" else url

    suspend fun searchSongs(query: String): Result<List<Track>> =
        YouTube.search(query, YouTube.SearchFilter.FILTER_SONG, useAccountContext = false).map { r ->
            r.items.filterIsInstance<SongItem>().filter { !it.isPodcast }.map { it.toTrack() }
        }

    suspend fun suggestions(query: String): List<String> =
        YouTube.searchSuggestions(query).getOrNull()?.queries.orEmpty()

    /** "Radio" for a song: YouTube Music's automix playlist RDAMVM<id>, without the seed itself. */
    suspend fun radio(seed: Track): Result<List<Track>> =
        YouTube.next(WatchEndpoint(videoId = seed.id, playlistId = "RDAMVM" + seed.id)).map { r ->
            r.items.map { it.toTrack() }.filter { it.id != seed.id }
        }
}
