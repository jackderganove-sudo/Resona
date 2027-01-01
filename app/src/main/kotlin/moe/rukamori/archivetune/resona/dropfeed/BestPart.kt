/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.dropfeed

import moe.rukamori.archivetune.resona.livelyrics.LiveLine

/**
 * Where a card of the drop feed starts: the most replayed point, else the chorus found in the
 * synced lyrics, else a good third into the song. Many less known songs have no replay data.
 */
object BestPart {
    /** So much of the song is always left after the start. */
    const val MIN_REMAINING_MS = 40_000L
    private const val GUESS = 0.3
    private const val CHORUS_LEAD_IN_MS = 1_500L
    private const val MIN_CHORUS_LETTERS = 12

    /** [durationMs] is 0 or less when unknown. */
    fun startMs(
        dropSeconds: Double?,
        lyrics: List<LiveLine>,
        durationMs: Long,
    ): Long {
        val start =
            dropSeconds?.let { (it * 1000).toLong() }
                ?: chorusStartMs(lyrics)?.let { it - CHORUS_LEAD_IN_MS }
                ?: if (durationMs > 0) (durationMs * GUESS).toLong() else 0L
        val latest = if (durationMs > 0) durationMs - MIN_REMAINING_MS else Long.MAX_VALUE
        return start.coerceAtMost(latest).coerceAtLeast(0L)
    }

    /** First start of the two lines in a row that come back most often; null when none do. */
    fun chorusStartMs(lyrics: List<LiveLine>): Long? {
        val lines = lyrics.map { line -> line.text.lowercase().filter(Char::isLetterOrDigit) }
        val pairs =
            (0 until lines.size - 1)
                .filter { lines[it].length + lines[it + 1].length >= MIN_CHORUS_LETTERS }
                .groupBy { lines[it] to lines[it + 1] }
                .values
                .map(::withoutOverlaps)
                .filter { it.size >= 2 }
        // The earliest of the most frequent ones, not a line that is only sung more often at the end.
        var starts = pairs.maxWithOrNull(compareBy<List<Int>> { it.size }.thenByDescending { it.first() }) ?: return null
        // The chorus may begin earlier than the pair: go back while the lines before are the same too.
        while (starts.first() > 0) {
            val before = starts.map { lines[it - 1] }.distinct().singleOrNull()
            if (before.isNullOrEmpty()) break
            starts = starts.map { it - 1 }
        }
        return lyrics[starts.first()].startMs
    }

    /** One line sung four times in a row is one place, not three. */
    private fun withoutOverlaps(starts: List<Int>): List<Int> =
        starts.fold(emptyList()) { kept, start -> if (kept.isEmpty() || start >= kept.last() + 2) kept + start else kept }
}
