/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.lyricsvideo

import androidx.compose.runtime.Immutable
import moe.rukamori.archivetune.lyrics.LyricsEntry

/** A word's place in its line ([from] until [to]) and when it is sung. */
data class LyricsVideoWord(val from: Int, val to: Int, val startMs: Long, val endMs: Long)

/** One line with its times in the song; [words] is empty when only the line is timed. */
data class LyricsVideoLine(val text: String, val startMs: Long, val endMs: Long, val words: List<LyricsVideoWord>) {
    /** How many characters are sung at [songMs], with the current word partly. */
    fun sungCharacters(songMs: Long): Float {
        if (words.isEmpty()) return text.length.toFloat()
        var sung = 0f
        for (word in words) {
            if (songMs <= word.startMs) break
            val part = (songMs - word.startMs).toFloat() / (word.endMs - word.startMs).coerceAtLeast(1)
            sung = word.from + (word.to - word.from) * part.coerceAtMost(1f)
        }
        return sung
    }
}

/** The shared passage: [lines] and the stretch of the song from [startMs] to [endMs]. */
@Immutable
data class LyricsVideoClip(val songId: String, val lines: List<LyricsVideoLine>, val startMs: Long, val endMs: Long, val shortened: Boolean) {
    val durationMs: Long get() = endMs - startMs

    /**
     * Which line is in the middle at [songMs]; between two lines a fraction while it glides on.
     * A new line starts to move a little before it is sung.
     */
    fun linePosition(songMs: Long): Float {
        val now = songMs + GLIDE_LEAD_MS
        val index = lines.indexOfLast { it.startMs <= now }
        if (index <= 0) return 0f
        val line = lines[index]
        val glide = (line.startMs - lines[index - 1].startMs).coerceIn(1, GLIDE_MS)
        val part = ((now - line.startMs).toFloat() / glide).coerceIn(0f, 1f)
        return index - 1 + part * part * (3 - 2 * part)
    }

    /** 0 = waiting or over, 1 = being sung. The last line stays lit. */
    fun brightness(index: Int, songMs: Long): Float {
        val line = lines[index]
        val rise = ((songMs + LIGHT_LEAD_MS - line.startMs).toFloat() / LIGHT_MS).coerceIn(0f, 1f)
        val next = lines.getOrNull(index + 1) ?: return rise
        // Two voices at the same time: each line stays lit until its own end.
        val over = maxOf(next.startMs, line.endMs)
        return rise * (1f - ((songMs + LIGHT_LEAD_MS - over).toFloat() / FADE_MS).coerceIn(0f, 1f))
    }

    companion object {
        const val MAX_MS = 30_000L
        private const val LEAD_IN_MS = 600L
        private const val LEAD_OUT_MS = 700L
        private const val LONGEST_LINE_MS = 8_000L
        private const val GUESSED_LINE_MS = 5_000L
        private const val GLIDE_MS = 450L
        private const val GLIDE_LEAD_MS = 200L
        private const val LIGHT_MS = 200L
        private const val LIGHT_LEAD_MS = 100L
        private const val FADE_MS = 300L

        /**
         * The passage from the first to the last selected line (given by their [selectedTimes]), with
         * everything sung between them. [offsetMs] = the user's lyrics offset. Null without a time.
         */
        fun of(songId: String, entries: List<LyricsEntry>, selectedTimes: Collection<Long>, offsetMs: Int): LyricsVideoClip? {
            val sung = entries.filter { it.text.isNotBlank() && !it.isInstrumental && it.time >= 0 }.sortedBy { it.time }
            val first = sung.indexOfFirst { it.time in selectedTimes }
            val last = sung.indexOfLast { it.time in selectedTimes }
            if (first < 0) return null
            val lines =
                (first..last).map { index ->
                    val entry = sung[index]
                    val text = entry.text.trim()
                    val words = wordsOf(entry, text, offsetMs)
                    val start = entry.time - offsetMs
                    val end =
                        when {
                            words.isNotEmpty() -> words.maxOf { it.endMs }
                            entry.durationMs > 0 -> start + entry.durationMs
                            else -> sung.getOrNull(index + 1)?.let { it.time - offsetMs } ?: (start + GUESSED_LINE_MS)
                        }
                    val longest = if (words.isEmpty()) start + LONGEST_LINE_MS else Long.MAX_VALUE
                    LyricsVideoLine(text, start, end.coerceIn(start, longest), words)
                }
            val startMs = (lines.first().startMs - LEAD_IN_MS).coerceAtLeast(0)
            val wantedEnd = lines.maxOf { it.endMs } + LEAD_OUT_MS
            val endMs = minOf(wantedEnd, startMs + MAX_MS)
            if (endMs <= startMs) return null
            return LyricsVideoClip(songId, lines.filter { it.startMs < endMs }, startMs, endMs, wantedEnd > endMs)
        }

        /** Empty if a word is not found in the line: then the whole line lights up at once. */
        private fun wordsOf(entry: LyricsEntry, text: String, offsetMs: Int): List<LyricsVideoWord> {
            var cursor = 0
            return entry.words.orEmpty().filter { !it.isBackground && it.text.isNotBlank() }.map { word ->
                val content = word.text.trim()
                val from = text.indexOf(content, cursor)
                if (from < 0) return emptyList()
                cursor = from + content.length
                LyricsVideoWord(from, cursor, (word.startTime * 1000).toLong() - offsetMs, (word.endTime * 1000).toLong() - offsetMs)
            }
        }
    }
}
