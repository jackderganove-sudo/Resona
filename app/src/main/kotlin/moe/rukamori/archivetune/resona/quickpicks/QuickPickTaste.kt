/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.quickpicks

import moe.rukamori.archivetune.history.ListenRules
import kotlin.math.pow

/**
 * Which songs show best what the listener likes right now: liked, saved, downloaded or really
 * listened to for long. Quick picks loads its next songs from the best ones.
 *
 * All times are in ms on the same clock.
 */
object QuickPickTaste {
    /** Older likes, saves, downloads and plays do not count. */
    const val WINDOW_DAYS = 30L

    /** Needed for a long listen when the song length is unknown. */
    const val LONG_LISTEN_UNKNOWN_LENGTH_MS = 2 * 60 * 1000L

    private const val LIKED_WEIGHT = 3.0
    private const val SAVED_WEIGHT = 2.0
    private const val DOWNLOADED_WEIGHT = 2.0
    private const val LONG_LISTEN_WEIGHT = 1.0
    private const val MAX_COUNTED_LISTENS = 3
    private const val SHOWN_FACTOR = 2.0
    private const val HALF_LIFE_MS = 7 * 24 * 60 * 60 * 1000.0

    /** [playedMs] is the time the song was really playing, so seeking forward adds nothing. */
    data class Listen(
        val playedMs: Long,
        val durationMs: Long?,
        val atMs: Long,
    )

    data class Signals(
        val songId: String,
        val likedAtMs: Long? = null,
        val savedAtMs: Long? = null,
        val downloadedAtMs: Long? = null,
        val listens: List<Listen> = emptyList(),
    )

    fun isLongListen(listen: Listen): Boolean {
        val durationMs = listen.durationMs?.takeIf { it > 0 } ?: return listen.playedMs >= LONG_LISTEN_UNKNOWN_LENGTH_MS
        return !ListenRules.isSkipped(listen.playedMs, durationMs)
    }

    /** Started, but never heard for long and not kept in any other way. */
    fun isRejected(signals: Signals): Boolean =
        signals.listens.isNotEmpty() &&
            signals.likedAtMs == null &&
            signals.savedAtMs == null &&
            signals.downloadedAtMs == null &&
            signals.listens.none(::isLongListen)

    /** 0 when nothing speaks for the song. Songs from the quick picks cards count double. */
    fun score(
        signals: Signals,
        nowMs: Long,
        isShown: Boolean,
    ): Double {
        val longListens = signals.listens.filter(::isLongListen)
        // Liking a song also puts it in the library, so only the stronger of the two counts.
        val kept =
            when {
                signals.likedAtMs != null -> LIKED_WEIGHT
                signals.savedAtMs != null -> SAVED_WEIGHT
                else -> 0.0
            }
        val downloaded = if (signals.downloadedAtMs != null) DOWNLOADED_WEIGHT else 0.0
        val listened = longListens.size.coerceAtMost(MAX_COUNTED_LISTENS) * LONG_LISTEN_WEIGHT
        val latestMs =
            (listOfNotNull(signals.likedAtMs, signals.savedAtMs, signals.downloadedAtMs) + longListens.map(Listen::atMs))
                .maxOrNull() ?: return 0.0
        val ageMs = (nowMs - latestMs).coerceAtLeast(0L)
        return (kept + downloaded + listened) * 0.5.pow(ageMs / HALF_LIFE_MS) * if (isShown) SHOWN_FACTOR else 1.0
    }

    /** IDs of the songs with a positive score, best first. */
    fun rank(
        signals: Collection<Signals>,
        nowMs: Long,
        shownIds: Set<String>,
    ): List<String> =
        signals
            .map { it.songId to score(it, nowMs, it.songId in shownIds) }
            .filter { (_, score) -> score > 0.0 }
            .sortedByDescending { (_, score) -> score }
            .map { (songId, _) -> songId }
}
