/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.livelyrics

import moe.rukamori.archivetune.lyrics.LyricsEntry
import moe.rukamori.archivetune.resona.WordTimingEstimator
import kotlin.math.roundToLong

/**
 * Round 16: lyrics outside the app (lock screen, floating lyrics, notification line).
 * Pure part, unit-tested: synced lyrics → lines with word times (from the source, or the
 * round-15 estimate for line-synced lyrics), the line/word at a position, and when the
 * next change happens — the engine sleeps until then instead of ticking every frame.
 */
/** [text] keeps its spacing: the words joined give the line back (CJK has none). */
data class LiveWord(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

data class LiveLine(
    val startMs: Long,
    val text: String,
    val words: List<LiveWord>,
)

/** What the views show; [wordIndex] −1 = line not started singing yet. */
data class LiveLyricsState(
    val songId: String,
    val lineIndex: Int,
    val line: LiveLine?,
    val next: LiveLine?,
    val wordIndex: Int,
    val playing: Boolean,
) {
    val lineText: String get() = line?.text.orEmpty()
    val nextText: String get() = next?.text.orEmpty()
}

object LiveLyricsTimeline {
    /** Synced lines only; blank and instrumental lines are skipped. Empty = nothing to show. */
    fun build(entries: List<LyricsEntry>): List<LiveLine> {
        val lines = entries.filter { !it.isInstrumental && it.text.isNotBlank() }.sortedBy { it.time }
        if (lines.isEmpty() || lines.all { it.time <= 0L }) return emptyList()
        return lines.mapIndexed { index, entry ->
            val nextStart = lines.getOrNull(index + 1)?.time
            val words =
                entry.words
                    ?.filter { !it.isBackground && it.text.isNotBlank() }
                    ?.map { LiveWord(it.text, (it.startTime * 1000).roundToLong(), (it.endTime * 1000).roundToLong()) }
                    ?.takeIf { it.isNotEmpty() }
                    ?: estimate(entry, nextStart)
            LiveLine(entry.time, entry.text.trim(), words)
        }
    }

    private fun estimate(
        entry: LyricsEntry,
        nextStartMs: Long?,
    ): List<LiveWord> {
        val tokens = WordTimingEstimator.tokenize(entry.text)
        val end = entry.durationMs.takeIf { it > 0 }?.let { (entry.time + it) / 1000.0 }
        return WordTimingEstimator
            .estimate(tokens, entry.time / 1000.0, end = end, nextStart = nextStartMs?.let { it / 1000.0 })
            .map { LiveWord(it.text, (it.start * 1000).roundToLong(), (it.end * 1000).roundToLong()) }
    }

    /** Last line that started at or before [positionMs]; −1 before the first. */
    fun lineAt(
        lines: List<LiveLine>,
        positionMs: Long,
    ): Int {
        var low = 0
        var high = lines.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].startMs <= positionMs) low = mid + 1 else high = mid - 1
        }
        return high
    }

    /** Last word that started at or before [positionMs]; −1 before the first. */
    fun wordAt(
        line: LiveLine,
        positionMs: Long,
    ): Int = line.words.indexOfLast { it.startMs <= positionMs }

    /** Next line or word start after [positionMs]; null = nothing changes any more. */
    fun nextChangeMs(
        lines: List<LiveLine>,
        positionMs: Long,
    ): Long? {
        val index = lineAt(lines, positionMs)
        val nextLine = lines.getOrNull(index + 1)?.startMs
        val nextWord = lines.getOrNull(index)?.words?.firstOrNull { it.startMs > positionMs }?.startMs
        return listOfNotNull(nextLine, nextWord).minOrNull()
    }

    fun state(
        songId: String,
        lines: List<LiveLine>,
        positionMs: Long,
        playing: Boolean,
    ): LiveLyricsState {
        val index = lineAt(lines, positionMs)
        val line = lines.getOrNull(index)
        return LiveLyricsState(
            songId = songId,
            lineIndex = index,
            line = line,
            next = lines.getOrNull(index + 1),
            wordIndex = line?.let { wordAt(it, positionMs) } ?: -1,
            playing = playing,
        )
    }

    /** How long to sleep until [nextMs] at playback [speed]; bounded so seeks are caught. */
    fun sleepMs(
        positionMs: Long,
        nextMs: Long?,
        speed: Float,
    ): Long {
        if (nextMs == null) return MAX_SLEEP_MS
        val wait = ((nextMs - positionMs) / speed.coerceAtLeast(0.1f)).toLong()
        return wait.coerceIn(MIN_SLEEP_MS, MAX_SLEEP_MS)
    }

    const val MIN_SLEEP_MS = 16L
    const val MAX_SLEEP_MS = 5_000L
}
