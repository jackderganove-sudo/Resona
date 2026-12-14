package dev.jackderganove.resona.desktop.data

/** A playable song. [id] is the YouTube video id (SoundCloud/Mixcloud later with their prefixes). */
data class Track(
    val id: String,
    val title: String,
    val artists: String,
    val album: String? = null,
    val durationMs: Long? = null,
    val thumbnail: String? = null,
    val source: String = "youtube",
) {
    /** What mpv loads; yt-dlp resolves it. */
    val playUrl: String
        get() =
            when (source) {
                "youtube" -> "https://music.youtube.com/watch?v=$id"
                else -> id
            }
}

data class HistoryEntry(
    val track: Track,
    val timestampMs: Long,
    val playedMs: Long,
    val skipped: Boolean,
)

data class Playlist(
    val id: String,
    val name: String,
    val createdAt: Long,
    val size: Int,
)
