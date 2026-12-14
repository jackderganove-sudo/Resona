package dev.jackderganove.resona.desktop.lyrics

import moe.rukamori.archivetune.betterlyrics.QRCParser
import moe.rukamori.archivetune.betterlyrics.TTMLParser
import moe.rukamori.archivetune.resona.WordTimingEstimator
import java.util.Locale

/**
 * Parses what the lyrics providers deliver: TTML (word timings, background vocals, agents),
 * QRC, enhanced LRC (`<mm:ss.xx>` word tags), plain LRC and plain text. Line-synced lyrics get
 * estimated word timings (WordTimingEstimator, shared with Android) so word animations work.
 */
object LyricsParser {
    private val lineTag = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val wordTag = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>""")
    private val metaTag = Regex("""^\[(ar|ti|al|by|offset|length|re|ve|au|#):.*]$""", RegexOption.IGNORE_CASE)

    fun isTtml(s: String): Boolean {
        val t = s.trimStart()
        return t.startsWith("<") && (t.contains("<tt", true) || t.contains("<p ", true) && t.contains("begin=", true))
    }

    fun parse(raw: String, provider: String, estimateWords: Boolean = true): Lyrics {
        val text = raw.replace("\r\n", "\n").replace('\r', '\n').replace(Regex("[​‌‍⁠­]"), "")
        if (isTtml(text)) parseTtml(text, provider)?.let { return it }
        if (runCatching { QRCParser.isQrc(text) }.getOrDefault(false)) parseQrc(text, provider)?.let { return it }
        val offset = Regex("""\[offset:\s*([+-]?\d+)]""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.toDoubleOrNull()?.div(1000.0) ?: 0.0
        val lines = ArrayList<LyricLine>()
        var hasWords = false
        for (l in text.lines()) {
            val line = l.trim()
            if (line.isEmpty() || metaTag.matches(line)) continue
            val times = ArrayList<Double>()
            var rest = line
            while (true) {
                val m = lineTag.find(rest) ?: break
                if (m.range.first != 0) break
                times += seconds(m) + offset
                rest = rest.substring(m.range.last + 1)
            }
            if (times.isEmpty()) continue
            val words = parseWords(rest, offset)
            val plain = if (words.isNotEmpty()) words.joinToString("") { it.text }.trim() else rest.trim()
            if (words.isNotEmpty()) hasWords = true
            for (t in times) {
                lines += LyricLine(t, plain, words.map { it.copy(text = it.text.trim()) }.filter { it.text.isNotEmpty() })
            }
        }
        if (lines.isEmpty()) {
            val plain = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !metaTag.matches(it) }
            return Lyrics(plain.map { LyricLine(-1.0, it) }, SyncLevel.NONE, provider, raw = raw)
        }
        lines.sortBy { it.start }
        if (hasWords) return Lyrics(fillEnds(lines), SyncLevel.WORD, provider, raw = raw)
        if (!estimateWords) return Lyrics(lines, SyncLevel.LINE, provider, raw = raw)
        val estimated =
            lines.mapIndexed { i, ln ->
                val next = lines.getOrNull(i + 1)?.start
                val ws = WordTimingEstimator.estimate(ln.text, ln.start, null, next).map { LyricWord(it.text, it.start, it.end) }
                ln.copy(words = ws, end = next)
            }
        return Lyrics(estimated, SyncLevel.LINE, provider, wordsEstimated = true, raw = raw)
    }

    private fun fillEnds(lines: List<LyricLine>): List<LyricLine> =
        lines.mapIndexed { i, l -> l.copy(end = l.words.maxOfOrNull { it.end } ?: lines.getOrNull(i + 1)?.start) }

    /** `<00:01.20>Hel<00:01.50>lo` → words with ends at the next tag (last word: +0.6 s). */
    private fun parseWords(content: String, offset: Double): List<LyricWord> {
        val tags = wordTag.findAll(content).toList()
        if (tags.isEmpty()) return emptyList()
        val out = ArrayList<LyricWord>()
        for ((i, m) in tags.withIndex()) {
            val start = seconds(m) + offset
            val textEnd = tags.getOrNull(i + 1)?.range?.first ?: content.length
            val word = content.substring(m.range.last + 1, textEnd)
            if (word.isBlank()) continue
            val end = tags.getOrNull(i + 1)?.let { seconds(it) + offset } ?: (start + 0.6)
            out += LyricWord(word, start, maxOf(end, start + 0.05))
        }
        return out
    }

    private fun seconds(m: MatchResult): Double {
        val min = m.groupValues[1].toDouble()
        val sec = m.groupValues[2].toDouble()
        val frac = m.groupValues[3]
        val f = if (frac.isEmpty()) 0.0 else frac.toDouble() / Math.pow(10.0, frac.length.toDouble())
        return min * 60 + sec + f
    }

    private fun parseTtml(text: String, provider: String): Lyrics? {
        val parsed = runCatching { TTMLParser.parseTTML(text) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val lines =
            parsed.map { l ->
                LyricLine(
                    start = l.startTime,
                    text = l.text,
                    words = l.words.filter { it.text.isNotBlank() }.map { LyricWord(it.text.trim(), it.startTime, it.endTime, it.isBackground) },
                    translation = l.providerTranslationText,
                    agent = l.agent,
                )
            }.sortedBy { it.start }
        val word = lines.any { it.words.isNotEmpty() }
        return Lyrics(fillEnds(lines), if (word) SyncLevel.WORD else SyncLevel.LINE, provider, raw = text)
    }

    private fun parseQrc(text: String, provider: String): Lyrics? {
        val parsed = runCatching { QRCParser.parseQrc(text) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val lines = parsed.map { l -> LyricLine(l.startTime, l.text, l.words.map { LyricWord(it.text.trim(), it.startTime, it.endTime) }, l.endTime) }
        return Lyrics(lines, SyncLevel.WORD, provider, raw = text)
    }

    // ---- writing (editor, self-sync, AI sync) ----

    fun stamp(t: Double): String {
        val c = Math.round(t.coerceAtLeast(0.0) * 100)
        return String.format(Locale.ROOT, "%02d:%02d.%02d", c / 6000, (c / 100) % 60, c % 100)
    }

    /** Line-synced LRC of [lines] (start < 0 = unsynced line, written without a tag). */
    fun toLrc(lines: List<LyricLine>, withWords: Boolean = false): String =
        lines.joinToString("\n") { l ->
            val head = if (l.start >= 0) "[${stamp(l.start)}]" else ""
            if (withWords && l.words.isNotEmpty()) head + l.words.joinToString(" ") { "<${stamp(it.start)}>${it.text}" } else head + l.text
        }

    /** Shifts every timestamp of [lyrics] by [delta] seconds (editor "earlier/later"). */
    fun shift(lyrics: Lyrics, delta: Double): Lyrics =
        lyrics.copy(
            lines =
                lyrics.lines.map { l ->
                    if (l.start < 0) l else l.copy(start = (l.start + delta).coerceAtLeast(0.0), end = l.end?.plus(delta), words = l.words.map { it.copy(start = it.start + delta, end = it.end + delta) })
                },
        )
}
