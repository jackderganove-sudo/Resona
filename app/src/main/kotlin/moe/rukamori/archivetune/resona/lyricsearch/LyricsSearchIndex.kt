/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.lyricsearch

import moe.rukamori.archivetune.lyrics.LyricsUtils
import moe.rukamori.archivetune.resona.ResonaLyricsText
import java.text.Normalizer
import java.util.Locale

/** A line of a song; [timeMs] is null when the lyrics have no times. */
data class SearchableLine(val text: String, val timeMs: Long?)

/** Where a scrap of lyrics was found. [score] 1 = word for word. */
data class LyricsHit(
    val songId: String,
    val score: Float,
    val snippet: String,
    val timeMs: Long?,
)

object LyricsWords {
    private val marks = Regex("\\p{M}+")
    private val apostrophes = Regex("['’‘`´ʼ]")

    /**
     * The words of a text the way they are compared: lower case, without accents, apostrophes and
     * punctuation. Scripts written without spaces are split into single characters.
     */
    fun of(text: String): List<String> {
        val plain =
            Normalizer
                .normalize(apostrophes.replace(text, "").lowercase(Locale.ROOT).replace("ß", "ss"), Normalizer.Form.NFKD)
                .replace(marks, "")
                .let { Normalizer.normalize(it, Normalizer.Form.NFC) }
        val words = ArrayList<String>()
        val word = StringBuilder()
        fun flush() {
            if (word.isNotEmpty()) {
                words += word.toString()
                word.clear()
            }
        }
        plain.codePoints().forEach { c ->
            when {
                !Character.isLetterOrDigit(c) -> flush()
                isWrittenWithoutSpaces(c) -> {
                    flush()
                    words += String(Character.toChars(c))
                }
                else -> word.appendCodePoint(c)
            }
        }
        flush()
        return words
    }

    private fun isWrittenWithoutSpaces(codePoint: Int): Boolean =
        when (Character.UnicodeScript.of(codePoint)) {
            Character.UnicodeScript.HAN,
            Character.UnicodeScript.HIRAGANA,
            Character.UnicodeScript.KATAKANA,
            Character.UnicodeScript.THAI,
            -> true
            else -> false
        }

    /** One slip in words from five letters, two from nine: misheard or mistyped. */
    fun similar(a: String, b: String): Boolean {
        val allowed = when {
            a.length >= 9 -> 2
            a.length >= 5 -> 1
            else -> return false
        }
        if (kotlin.math.abs(a.length - b.length) > allowed) return false
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val row = IntArray(b.length + 1)
            row[0] = i
            var best = i
            for (j in 1..b.length) {
                row[j] = minOf(previous[j] + 1, row[j - 1] + 1, previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                best = minOf(best, row[j])
            }
            if (best > allowed) return false
            previous = row
        }
        return previous[b.length] <= allowed
    }
}

/**
 * Finds songs by a scrap of their lyrics. Words may be wrong, missing or misspelled and the scrap may
 * run over line ends, but the order has to fit. Songs are kept as word numbers, so a search only
 * compares the typed words with every different word once. Not thread-safe on its own.
 */
class LyricsSearchIndex {
    private class Entry(
        val words: IntArray,
        val lineOfWord: IntArray,
        val lines: List<SearchableLine>,
    )

    private val vocabulary = HashMap<String, Int>()
    private val wordTexts = ArrayList<String>()
    private val entries = LinkedHashMap<String, Entry>()

    val size: Int get() = entries.size

    fun put(songId: String, lines: List<SearchableLine>) {
        val words = ArrayList<Int>()
        val lineOfWord = ArrayList<Int>()
        lines.forEachIndexed { index, line ->
            LyricsWords.of(line.text).forEach { word ->
                words += vocabulary.getOrPut(word) { wordTexts.add(word); wordTexts.size - 1 }
                lineOfWord += index
            }
        }
        entries[songId] = Entry(words.toIntArray(), lineOfWord.toIntArray(), lines)
    }

    fun remove(songId: String) {
        entries.remove(songId)
    }

    fun search(query: String, limit: Int = 50): List<LyricsHit> {
        val typed = LyricsWords.of(query).take(MAX_QUERY_WORDS)
        if (typed.sumOf { it.length } < MIN_LETTERS) return emptyList()
        val matches = matchesPerWord(typed)
        val needed = neededScore(typed.size)
        return entries
            .mapNotNull { (songId, entry) -> find(songId, entry, typed.size, matches, needed) }
            .sortedByDescending { it.score }
            .take(limit)
    }

    /** For every word number the typed words it stands for, with how well it fits. */
    private fun matchesPerWord(typed: List<String>): Array<FloatArray?> {
        val result = arrayOfNulls<FloatArray>(wordTexts.size)
        wordTexts.forEachIndexed { number, word ->
            typed.forEachIndexed { position, wanted ->
                val fit =
                    when {
                        word == wanted -> 1f
                        // Still being typed.
                        position == typed.lastIndex && wanted.length >= 2 && word.startsWith(wanted) -> PREFIX_FIT
                        LyricsWords.similar(wanted, word) -> SIMILAR_FIT
                        else -> 0f
                    }
                if (fit > 0f) (result[number] ?: FloatArray(typed.size).also { result[number] = it })[position] = fit
            }
        }
        return result
    }

    private fun neededScore(count: Int): Float = if (count <= 3) 0.85f else 0.72f

    private fun find(songId: String, entry: Entry, count: Int, matches: Array<FloatArray?>, needed: Float): LyricsHit? {
        val best = FloatArray(count)
        for (word in entry.words) {
            val fits = matches[word] ?: continue
            for (i in 0 until count) if (fits[i] > best[i]) best[i] = fits[i]
        }
        // Most songs end here.
        if (best.sum() / count < needed) return null

        val reach = count + maxOf(1, count / 3)
        var bestScore = 0f
        var bestStart = 0
        var bestEnd = 0
        // chain[i]: best total of a run of matches in order that ends with the typed word i.
        val chain = FloatArray(count)
        for (start in entry.words.indices) {
            if (matches[entry.words[start]] == null) continue
            chain.fill(0f)
            val end = minOf(entry.words.size, start + reach)
            for (at in start until end) {
                val fits = matches[entry.words[at]] ?: continue
                for (i in count - 1 downTo 0) {
                    if (fits[i] == 0f) continue
                    var before = 0f
                    for (j in 0 until i) before = maxOf(before, chain[j])
                    chain[i] = maxOf(chain[i], before + fits[i])
                }
                val span = at - start + 1
                val score = chain.max() / count - maxOf(0, span - count) * GAP_COST
                if (score > bestScore) {
                    bestScore = score
                    bestStart = start
                    bestEnd = at
                }
            }
            if (bestScore >= 1f) break
        }
        if (bestScore < needed) return null
        val lines = entry.lineOfWord[bestStart]..entry.lineOfWord[bestEnd]
        return LyricsHit(
            songId = songId,
            score = bestScore,
            snippet = lines.joinToString(" / ") { entry.lines[it].text },
            timeMs = entry.lines[lines.first].timeMs,
        )
    }

    companion object {
        const val MIN_LETTERS = 3
        private const val MAX_QUERY_WORDS = 16
        private const val PREFIX_FIT = 0.9f
        private const val SIMILAR_FIT = 0.8f
        private const val GAP_COST = 0.03f

        /** A single word is in too many songs to show it next to titles and artists. */
        fun isScrap(query: String): Boolean {
            val words = LyricsWords.of(query)
            return words.size >= 2 && words.sumOf { it.length } >= MIN_LETTERS
        }

        /** Every format lyrics are stored in, as lines with their times. */
        fun lines(lyrics: String): List<SearchableLine> {
            val timed =
                runCatching {
                    when {
                        LyricsUtils.isTtml(lyrics) -> LyricsUtils.parseTtml(lyrics)
                        LyricsUtils.isLineSyncedLrc(lyrics) -> LyricsUtils.parseLyrics(lyrics)
                        else -> emptyList()
                    }
                }.getOrDefault(emptyList())
                    .filter { it.text.isNotBlank() }
            if (timed.isNotEmpty()) {
                val hasTimes = timed.any { it.time > 0 }
                return timed.map { SearchableLine(it.text.trim(), it.time.takeIf { hasTimes }) }
            }
            return ResonaLyricsText.lines(lyrics).map { SearchableLine(it, null) }
        }
    }
}
