package moe.rukamori.archivetune.history

import java.text.Normalizer
import kotlin.math.abs

/**
 * Which songs of the library already exist as an imported lossless file. Twin of
 * LosslessMatching.swift, same rules and tests.
 *
 * Builds on [ImportMatching] (equal cleaned title, overlapping artist) and is stricter about
 * versions: live, remix, acoustic … must be on both sides. Lengths may differ by
 * [DURATION_TOLERANCE_S]; music videos are compared without length (intro/outro).
 */
object LosslessMatching {
    const val DURATION_TOLERANCE_S = 5

    /** Files without artist tag need both lengths, almost equal. */
    const val UNTAGGED_TOLERANCE_S = 2

    /** MP4 files hold AAC or ALAC: AAC stays below this average bitrate. */
    const val MP4_LOSSLESS_BPS = 500_000L

    enum class State { LOSSLESS, LOSSY, MISSING }

    data class LocalFile(
        val id: String,
        val title: String,
        val artists: List<String>,
        val durationSeconds: Int,
        val lossless: Boolean,
    )

    data class Wanted(
        val title: String,
        val artists: List<String>,
        val durationSeconds: Int,
        val isVideo: Boolean = false,
    )

    data class Match(
        val state: State,
        val fileId: String? = null,
    )

    private val losslessFormats =
        setOf("flac", "x-flac", "wav", "x-wav", "wave", "vnd.wave", "aif", "aiff", "x-aiff", "aifc", "alac", "caf", "x-caf")
    private val mp4Formats = setOf("m4a", "mp4", "x-m4a", "m4b")
    private val versionWords =
        listOf("live", "remix", "acoustic", "akustik", "unplugged", "instrumental", "karaoke", "sped up", "slowed", "demo", "cover", "a cappella", "acapella")
    private val versionPart = Regex("""[(\[]([^)\]]*)[)\]]|\s-\s(.*)$""")
    private val marks = Regex("\\p{M}+")
    private val untagged = setOf("", "unknown", "unknownartist")

    /** [format]: file extension or MIME type. */
    fun isLossless(
        format: String,
        sizeBytes: Long,
        durationSeconds: Int,
    ): Boolean {
        val f = format.lowercase().substringBefore(';').trim().substringAfterLast('/')
        if (f in losslessFormats) return true
        return f in mp4Formats && durationSeconds > 0 && sizeBytes * 8 / durationSeconds >= MP4_LOSSLESS_BPS
    }

    class Index(files: List<LocalFile>) {
        // Lossless files first, so that a FLAC wins over an MP3 of the same song.
        private val byTitle = files.sortedByDescending { it.lossless }.groupBy { baseTitle(it.title, it.artists) }

        fun match(song: Wanted): Match {
            val base = baseTitle(song.title, song.artists)
            if (base.isEmpty()) return Match(State.MISSING)
            val file = byTitle[base]?.firstOrNull { sameSong(song, it) } ?: return Match(State.MISSING)
            return Match(if (file.lossless) State.LOSSLESS else State.LOSSY, file.id)
        }
    }

    private fun sameSong(
        song: Wanted,
        file: LocalFile,
    ): Boolean {
        if (version(song.title) != version(file.title)) return false
        val known = song.durationSeconds > 0 && file.durationSeconds > 0
        val difference = abs(song.durationSeconds - file.durationSeconds)
        if (artistKeys(file.artists).all { it in untagged }) return known && difference <= UNTAGGED_TOLERANCE_S
        if (!sameArtist(song.artists, file.artists)) return false
        return song.isVideo || !known || difference <= DURATION_TOLERANCE_S
    }

    private fun sameArtist(
        a: List<String>,
        b: List<String>,
    ): Boolean {
        val wanted = artistKeys(a).filter { it.isNotEmpty() }
        val have = artistKeys(b).filter { it.isNotEmpty() }
        return wanted.any { w -> have.any { h -> h == w || (minOf(h.length, w.length) >= 4 && (h.contains(w) || w.contains(h))) } }
    }

    private fun artistKeys(artists: List<String>): List<String> =
        artists.flatMap { ImportMatching.splitArtists(it) + it }.map { ImportMatching.normalizeArtist(fold(it)) }

    /** Cleaned title without version suffix and without a leading "Artist - " (videos). */
    private fun baseTitle(
        title: String,
        artists: List<String>,
    ): String {
        var t = fold(title)
        val dash = t.indexOf(" - ")
        if (dash > 0 && ImportMatching.normalizeArtist(t.substring(0, dash)).let { it.isNotEmpty() && it in artistKeys(artists) }) {
            t = t.substring(dash + 3)
        }
        val suffix = t.lastIndexOf(" - ")
        if (suffix > 0 && words(t.substring(suffix + 3)).isNotEmpty()) t = t.substring(0, suffix)
        // A title that is only brackets ("(Untitled)") keeps its text.
        return ImportMatching.normalizeTitle(t).ifEmpty { ImportMatching.normalizeArtist(t) }
    }

    /** Version words in brackets or after " - "; remixes also keep their full name. */
    private fun version(title: String): Set<String> =
        versionPart
            .findAll(fold(title))
            .map { it.groupValues[1] + it.groupValues[2] }
            .flatMap { part ->
                val found = words(part)
                if ("remix" in found) found + ImportMatching.normalizeArtist(part.replace(Regex("[(\\[)\\]]"), "")) else found
            }.toSet()

    private fun words(part: String): List<String> {
        val padded = " " + part.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim() + " "
        return versionWords.filter { " $it " in padded }
    }

    private fun fold(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKD).replace(marks, "")
}
