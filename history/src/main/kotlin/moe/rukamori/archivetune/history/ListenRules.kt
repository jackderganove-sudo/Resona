package moe.rukamori.archivetune.history

/**
 * Round 18 point 1: what one play means for the history. Twin of ListenRules.swift,
 * same constants and test cases.
 *
 * - A play below the history threshold (setting, default 30 s) is a skip and is kept in
 *   the table `listen_skip`, so it never counts as a play in statistics.
 * - A play above the threshold is an event. It is marked "skipped" when it ended before
 *   half of the song (at most 10 min for long mixes), e.g. after 40 s of a 4-min song.
 * - The source comes from the media ID (`soundcloud:…`, `mixcloud:…`, local files);
 *   everything else is YouTube Music.
 */
object ListenRules {
    /** Above this, half the song is enough (DJ mixes of 2 h are not "skipped" after 30 min). */
    const val SKIP_CAP_MS = 10 * 60 * 1000L

    /** Plays shorter than this are not worth keeping at all (seeking, mis-taps). */
    const val MIN_RECORDED_MS = 1_000L

    const val SOURCE_YOUTUBE = "youtube"
    const val SOURCE_SOUNDCLOUD = "soundcloud"
    const val SOURCE_MIXCLOUD = "mixcloud"
    const val SOURCE_LOCAL = "local"

    /** True when a play that reached the history threshold still ended early. */
    fun isSkipped(playedMs: Long, durationMs: Long?): Boolean {
        if (durationMs == null || durationMs <= 0) return false
        val needed = minOf(durationMs / 2, SKIP_CAP_MS)
        return playedMs < needed
    }

    fun sourceOf(mediaId: String, isLocal: Boolean = false): String =
        when {
            isLocal -> SOURCE_LOCAL
            mediaId.startsWith("soundcloud:") -> SOURCE_SOUNDCLOUD
            mediaId.startsWith("mixcloud:") -> SOURCE_MIXCLOUD
            mediaId.startsWith("local:") || mediaId.startsWith("local-") || mediaId.startsWith("content://") || mediaId.startsWith("file:") -> SOURCE_LOCAL
            else -> SOURCE_YOUTUBE
        }
}
