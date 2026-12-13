package moe.rukamori.archivetune.sources

/**
 * Round 17 point 5: search tab "Alle" mixes YouTube Music, SoundCloud and Mixcloud.
 * The same song found on several sources is shown once, YouTube Music preferred
 * (it has downloads, lyrics, radio). Same title + overlapping artist + duration within
 * a few seconds counts as the same song.
 */
object SourceMerge {
    /** A YouTube Music result as far as merging needs it. */
    data class Known(val title: String, val artists: List<String>, val durationSeconds: Int?)

    private const val DURATION_TOLERANCE = 3

    /** Lower case, without "(Official Video)", "[Remastered]", "feat. …" and punctuation. */
    fun normalizeTitle(title: String): String =
        title.lowercase()
            .replace(Regex("[(\\[][^)\\]]*[)\\]]"), " ")
            .replace(Regex("\\s(feat|ft)\\.?\\s.*$"), " ")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()

    private fun normalizeArtist(artist: String): String = artist.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "")

    fun isSame(item: SourceItem, known: Known): Boolean {
        val itemTitle = normalizeTitle(item.title)
        val knownTitle = normalizeTitle(known.title)
        // SoundCloud titles often carry "Artist - Title".
        val titleMatch = itemTitle == knownTitle ||
            (knownTitle.isNotEmpty() && itemTitle.endsWith(" $knownTitle") &&
                known.artists.any { itemTitle.startsWith(normalizeTitle(it)) })
        if (!titleMatch) return false
        val artist = normalizeArtist(item.subtitle.orEmpty())
        val artistMatch = artist.isEmpty() || known.artists.any {
            val a = normalizeArtist(it)
            a.isNotEmpty() && (artist.contains(a) || a.contains(artist))
        } || itemTitle != knownTitle
        if (!artistMatch) return false
        val d1 = item.durationSeconds
        val d2 = known.durationSeconds
        return d1 == null || d2 == null || d1 <= 0 || d2 <= 0 || kotlin.math.abs(d1 - d2) <= DURATION_TOLERANCE
    }

    /**
     * Other-source results for "Alle": SoundCloud and Mixcloud interleaved, everything
     * that YouTube Music already has (or that came twice) left out.
     */
    fun mergeOthers(youtube: List<Known>, vararg others: List<SourceItem>): List<SourceItem> {
        val out = mutableListOf<SourceItem>()
        val max = others.maxOfOrNull { it.size } ?: 0
        for (i in 0 until max) {
            for (list in others) {
                val item = list.getOrNull(i) ?: continue
                if (youtube.any { isSame(item, it) }) continue
                if (out.any { o -> isSame(item, Known(o.title, listOfNotNull(o.subtitle), o.durationSeconds)) }) continue
                out += item
            }
        }
        return out
    }
}
