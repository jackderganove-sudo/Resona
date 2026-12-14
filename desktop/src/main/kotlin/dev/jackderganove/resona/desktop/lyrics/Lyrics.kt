package dev.jackderganove.resona.desktop.lyrics

/** One word with its sung time span (seconds). [estimated]: spread over a line-synced line. */
data class LyricWord(val text: String, val start: Double, val end: Double, val background: Boolean = false)

data class LyricLine(
    val start: Double,
    val text: String,
    val words: List<LyricWord> = emptyList(),
    val end: Double? = null,
    val translation: String? = null,
    val agent: String? = null,
)

enum class SyncLevel { NONE, LINE, WORD }

data class Lyrics(
    val lines: List<LyricLine>,
    val level: SyncLevel,
    val provider: String,
    /** Word timings were estimated from line timings (not from the source). */
    val wordsEstimated: Boolean = false,
    /** Raw text as the provider/editor delivered it (LRC/TTML), for the editor and the cache. */
    val raw: String = "",
) {
    val synced get() = level != SyncLevel.NONE

    /** Index of the line sung at [t] seconds, -1 before the first one. */
    fun indexAt(t: Double): Int {
        if (!synced) return -1
        var lo = 0
        var hi = lines.lastIndex
        var r = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].start <= t) {
                r = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return r
    }
}
