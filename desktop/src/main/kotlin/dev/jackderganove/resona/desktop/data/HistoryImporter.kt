package dev.jackderganove.resona.desktop.data

import dev.jackderganove.resona.desktop.player.YouTubeTracks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.history.HistoryImport
import moe.rukamori.archivetune.history.ImportMatching
import moe.rukamori.archivetune.history.ListenRules
import java.io.File

/**
 * History import like Android/iPad (Round 18): Last.fm CSV/JSON, Spotify, YouTube/Google Takeout.
 * Same parser and matching (:history). Songs are matched against the library first, then by
 * YouTube Music search; imported plays are marked and never synced.
 */
class HistoryImporter(private val db: Database) {
    data class Report(val id: Long?, val total: Int, val imported: Int, val unmatched: Int, val duplicates: Int, val ignored: Int)

    suspend fun import(file: File, onProgress: (Int, Int) -> Unit = { _, _ -> }): Report =
        withContext(Dispatchers.IO) {
            val text = file.readText()
            val format = HistoryImport.detect(file.name, text.take(4000)) ?: error("unknown format")
            val parsed = HistoryImport.parse(format, text)
            val source = HistoryImport.sourceOf(format).key
            val library = db.allSongs()
            val byKey = library.groupBy { ImportMatching.key(it.title, it.artists) }
            val resolved = HashMap<String, Track?>()
            var done = 0
            val unique = parsed.entries.distinctBy { it.videoId ?: ImportMatching.key(it.title, it.artist) }
            for (e in unique) {
                val k = e.videoId ?: ImportMatching.key(e.title, e.artist)
                if (k in resolved) continue
                val fromId = e.videoId?.let { id -> library.firstOrNull { it.id == id } ?: Track(id, e.title, e.artist, e.album, e.durationMs) }
                resolved[k] =
                    fromId ?: run {
                        val lib = byKey[ImportMatching.key(e.title, e.artist)].orEmpty().map { it.toCandidate() }
                        val pickLib = ImportMatching.pick(e.title, e.artist, e.durationMs, lib)
                        if (pickLib != null) {
                            library.first { it.id == pickLib.id }
                        } else {
                            val found = YouTubeTracks.searchSongs("${e.title} ${e.artist}").getOrDefault(emptyList()).take(5)
                            val pick = ImportMatching.pick(e.title, e.artist, e.durationMs, found.map { it.toCandidate() })
                            pick?.let { p -> found.first { it.id == p.id } }
                        }
                    }
                done++
                onProgress(done, unique.size)
            }
            val matched = parsed.entries.mapNotNull { e -> resolved[e.videoId ?: ImportMatching.key(e.title, e.artist)]?.let { e to it } }
            val unmatched = parsed.entries.size - matched.size
            val keep = ImportMatching.dedupe(db.playTimesBySong(), matched.map { it.second.id to it.first.timeMs })
            val plays =
                keep.map { i ->
                    val (e, t) = matched[i]
                    val played = e.playedMs ?: t.durationMs ?: 180_000L
                    val skipped = e.skipped || (e.playedMs != null && played < HistoryImport.IMPORT_SKIP_MS)
                    Triple(t, e.timeMs, played to skipped)
                }.filter { it.third.first >= ListenRules.MIN_RECORDED_MS }
            val id = if (plays.isEmpty()) null else db.addImport(source, file.name, plays, unmatched)
            Report(id, parsed.entries.size, plays.size, unmatched, matched.size - plays.size, parsed.ignored)
        }

    private fun Track.toCandidate() = ImportMatching.Candidate(id, title, artists.split(", "), durationMs?.let { (it / 1000).toInt() })
}
