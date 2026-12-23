package dev.jackderganove.resona.desktop.data

import dev.jackderganove.resona.desktop.system.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.resona.files.FileStep
import moe.rukamori.archivetune.resona.files.ResonaFilePlan
import moe.rukamori.archivetune.resona.files.ResonaManifest
import moe.rukamori.archivetune.resona.files.SongInfo
import moe.rukamori.archivetune.resona.files.WantedPlaylist
import java.io.File
import java.nio.file.Files

/**
 * "PS5 stick" like on Android (round 12): chosen playlists are mirrored to a USB stick as
 * Music/<Playlist>/<Nr> - <Artist> - <Title>.m4a with the same manifest (Music/.resona-sync.json),
 * so a stick filled by the phone can be continued on the desktop and the other way round.
 * Sticks are found under /run/media/$USER (udisks) and /media/$USER, on macOS under /Volumes.
 */
class Ps5Stick(private val db: Database, private val downloads: Downloads) {
    data class Stick(val name: String, val root: File)

    fun sticks(): List<Stick> {
        if (Platform.isMac) {
            // The system volume is a link to "/", Time Machine and disk images are not writable.
            return File("/Volumes").listFiles().orEmpty()
                .filter { it.isDirectory && !Files.isSymbolicLink(it.toPath()) && !it.name.startsWith(".") && it.canWrite() }
                .map { Stick(it.name, it) }
        }
        val user = System.getProperty("user.name")
        return listOf(File("/run/media/$user"), File("/media/$user"))
            .flatMap { it.listFiles()?.toList().orEmpty() }
            .filter { it.isDirectory && it.canWrite() }
            .map { Stick(it.name, it) }
    }

    data class Result(val added: Int, val moved: Int, val deleted: Int, val missing: Int)

    /** Brings the stick in line with [playlists] (downloads missing songs first). */
    suspend fun sync(stick: Stick, playlists: List<Playlist>, onProgress: (String) -> Unit = {}): Result =
        withContext(Dispatchers.IO) {
            val music = File(stick.root, "Music").apply { mkdirs() }
            val manifestFile = File(music, ".resona-sync.json")
            val old = ResonaManifest.decode(manifestFile.takeIf { it.isFile }?.readText())
            val wanted = playlists.map { p -> WantedPlaylist(p.id, p.name, db.playlistTracks(p.id).map { it.id }) }
            val songs = wanted.flatMap { it.songIds }.distinct()
            val info = db.songs(songs).associateBy { it.id }
            var missing = 0
            for ((i, id) in songs.withIndex()) {
                val t = info[id] ?: continue
                if (downloads.localPath(id) == null) {
                    onProgress("${i + 1}/${songs.size}")
                    if (!downloads.download(t)) missing++
                }
            }
            val (steps, manifest) = ResonaFilePlan.plan(old, wanted, emptyList(), { id -> info[id]?.let { SongInfo(it.id, it.title, it.artists) } }, copiesPerPlaylist = true)
            var added = 0
            var moved = 0
            var deleted = 0
            val failed = HashSet<String>()
            for (s in steps) {
                when (s) {
                    is FileStep.RenameFolder -> File(music, s.from).renameTo(File(music, s.to))
                    is FileStep.Delete -> if (File(music, s.path).delete()) deleted++
                    is FileStep.Move -> {
                        val to = File(music, s.to)
                        to.parentFile.mkdirs()
                        if (File(music, s.from).renameTo(to)) moved++
                    }
                    is FileStep.DeleteFolder -> File(music, s.folder).let { dir -> dir.listFiles()?.forEach { it.delete() }; dir.delete() }
                    is FileStep.Add -> {
                        val src = downloads.localPath(s.songId)?.let(::File)
                        if (src == null) {
                            failed += s.path
                        } else {
                            val to = File(music, s.path)
                            to.parentFile.mkdirs()
                            src.copyTo(to, overwrite = true)
                            added++
                        }
                    }
                }
            }
            val written = manifest.copy(songs = manifest.songs.filterValues { it.path !in failed })
            manifestFile.writeText(written.encode())
            // exFAT/FAT32: make sure everything is on the stick before the user pulls it.
            runCatching { ProcessBuilder("sync").start().waitFor() }
            Result(added, moved, deleted, missing)
        }
}
