package moe.rukamori.archivetune.history

import kotlin.math.abs

/**
 * Round 18 point 3: assigning imported plays to songs without guessing. Twin of
 * ImportMatching.swift.
 *
 * - YouTube/Takeout entries carry the video ID: taken directly.
 * - Last.fm/Spotify entries: a candidate (song in the library or a YouTube Music search
 *   result) is accepted only if the cleaned titles are equal, an artist overlaps and, when
 *   both lengths are known, they differ by at most 3 s. Otherwise the entry stays unmatched
 *   and is listed, never imported to a "close" song.
 * - Duplicates: the same song within 150 s of a play that is already in the history (own
 *   plays, earlier imports) or within 30 s inside the same import.
 */
object ImportMatching {
    const val DURATION_TOLERANCE_S = 3
    const val DUPLICATE_WINDOW_MS = 150_000L
    const val SAME_FILE_WINDOW_MS = 30_000L

    data class Candidate(
        val id: String,
        val title: String,
        val artists: List<String>,
        val durationSeconds: Int?,
    )

    /** Lower case, without brackets, "feat. …", " - Remastered 2011", " - Radio Edit" and punctuation. */
    fun normalizeTitle(title: String): String =
        title.lowercase()
            .replace(Regex("[(\\[][^)\\]]*[)\\]]"), " ")
            .replace(Regex("\\s-\\s.*\\b(remaster(ed)?|radio edit|single version|album version|mono|stereo)\\b.*$"), " ")
            .replace(Regex("\\s(feat|ft)\\.?\\s.*$"), " ")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()

    fun normalizeArtist(artist: String): String = artist.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "")

    /** "A, B & C feat. D" → [A, B, C, D]. */
    fun splitArtists(artist: String): List<String> =
        artist.split(Regex("\\s*(,|&|\\band\\b|\\bx\\b|\\bfeat\\.?|\\bft\\.?|;|/)\\s*", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    /** Key that groups equal plays (one search per distinct song). */
    fun key(title: String, artist: String): String = normalizeTitle(title) + "|" + normalizeArtist(artist)

    fun accepts(
        title: String,
        artist: String,
        durationMs: Long?,
        candidate: Candidate,
    ): Boolean {
        val t = normalizeTitle(title)
        if (t.isEmpty() || t != normalizeTitle(candidate.title)) return false
        val wanted = (splitArtists(artist) + artist).map(::normalizeArtist).filter { it.isNotEmpty() }
        val have = candidate.artists.flatMap { splitArtists(it) + it }.map(::normalizeArtist).filter { it.isNotEmpty() }
        val artistMatch = wanted.any { w -> have.any { h -> h == w || (minOf(h.length, w.length) >= 4 && (h.contains(w) || w.contains(h))) } }
        if (!artistMatch) return false
        val d = candidate.durationSeconds
        if (durationMs == null || durationMs <= 0 || d == null || d <= 0) return true
        return abs(durationMs / 1000 - d) <= DURATION_TOLERANCE_S
    }

    /** First acceptable candidate in the given order (library first, then search). */
    fun pick(
        title: String,
        artist: String,
        durationMs: Long?,
        candidates: List<Candidate>,
    ): Candidate? = candidates.firstOrNull { accepts(title, artist, durationMs, it) }

    /**
     * Drops duplicates. [existing] maps song ID → sorted times (ms) already in the history.
     * [planned] are (songId, timeMs) in import order. Returns the indexes to keep.
     */
    fun dedupe(
        existing: Map<String, List<Long>>,
        planned: List<Pair<String, Long>>,
    ): List<Int> {
        val keptBySong = HashMap<String, MutableList<Long>>()
        val keep = ArrayList<Int>()
        for ((i, p) in planned.withIndex()) {
            val (id, t) = p
            val old = existing[id]
            if (old != null && nearest(old, t) <= DUPLICATE_WINDOW_MS) continue
            val mine = keptBySong.getOrPut(id) { mutableListOf() }
            if (mine.any { abs(it - t) <= SAME_FILE_WINDOW_MS }) continue
            mine += t
            keep += i
        }
        return keep
    }

    private fun nearest(sorted: List<Long>, t: Long): Long {
        var lo = 0
        var hi = sorted.size - 1
        var best = Long.MAX_VALUE
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val v = sorted[mid]
            best = minOf(best, abs(v - t))
            if (v < t) lo = mid + 1 else if (v > t) hi = mid - 1 else return 0
        }
        return best
    }

    /** Preview numbers shown before importing. */
    data class Preview(
        val total: Int,
        val matched: Int,
        val duplicates: Int,
        val firstMs: Long?,
        val lastMs: Long?,
        /** Unmatched title/artist with how often they appear, most frequent first. */
        val unmatched: List<Triple<String, String, Int>>,
    ) {
        /** Share of entries assigned to a song, 0…100. */
        val matchPercent: Int get() = if (total == 0) 0 else Math.round(matched * 100.0 / total).toInt()
        val toImport: Int get() = matched - duplicates
    }
}
