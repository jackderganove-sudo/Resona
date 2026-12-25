package dev.jackderganove.resona.desktop.data

import dev.jackderganove.resona.desktop.system.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.resona.files.ResonaFileNames
import moe.rukamori.archivetune.resona.sources.ResonaSources
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Downloads as files (like Android's "downloads as files"): `<XDG music>/Resona/Songs/Artist - Title.m4a`,
 * fetched by yt-dlp (YouTube, SoundCloud) with tags and cover; played from disk afterwards.
 * Mixcloud has no downloads (same rule as the apps).
 */
class Downloads(private val db: Database, val root: File = File(Paths.musicDir, "Resona")) {
    data class Job(val track: Track, val progress: Double = 0.0, val error: String? = null)

    private val _jobs = MutableStateFlow<List<Job>>(emptyList())
    val jobs: StateFlow<List<Job>> = _jobs
    private val mutex = Mutex()

    @Volatile private var paths: Map<String, String> = db.downloads()

    fun localPath(id: String): String? = paths[id]?.takeIf { File(it).isFile }

    fun canDownload(t: Track) = t.source == "youtube" || t.source == "soundcloud"

    suspend fun download(t: Track): Boolean {
        if (!canDownload(t) || localPath(t.id) != null) return localPath(t.id) != null
        _jobs.update { it + Job(t) }
        return mutex.withLock {
            withContext(Dispatchers.IO) {
                val r = runCatching { fetch(t) }
                _jobs.update { list -> list.map { if (it.track.id == t.id) it.copy(progress = 1.0, error = r.exceptionOrNull()?.message?.take(120)) else it } }
                r.getOrNull()?.let { f ->
                    db.upsertSong(t)
                    db.setDownload(t.id, f.path, f.length())
                    paths = db.downloads()
                    _jobs.update { list -> list.filter { it.track.id != t.id } }
                    true
                } ?: false
            }
        }
    }

    private suspend fun fetch(t: Track): File {
        val dir = File(root, "Songs").apply { mkdirs() }
        val name = ResonaFileNames.song(null, t.artists.ifBlank { "Unknown" }, t.title, "m4a")
        val target = File(dir, name)
        val url =
            when (t.source) {
                "soundcloud" -> ResonaSources.soundcloud.details(ResonaSources.keyOf(t.id)).webUrl ?: error("no SoundCloud URL")
                else -> "https://music.youtube.com/watch?v=${t.id}"
            }
        val cmd =
            listOf(
                "yt-dlp", "--no-playlist", "-f", "bestaudio[ext=m4a]/bestaudio", "-x", "--audio-format", "m4a",
                "--embed-metadata", "--embed-thumbnail", "--newline", "--no-progress",
                "--parse-metadata", "${t.title.replace(":", "\\:")}:%(title)s",
                "-o", File(dir, target.nameWithoutExtension + ".%(ext)s").path, url,
            )
        val p = Platform.process(cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(15, TimeUnit.MINUTES)) {
            p.destroy()
            error("timeout")
        }
        if (p.exitValue() != 0 || !target.isFile) error(out.lines().lastOrNull { it.contains("ERROR") } ?: "yt-dlp failed")
        return target
    }

    suspend fun remove(id: String) =
        withContext(Dispatchers.IO) {
            localPath(id)?.let { File(it).delete() }
            db.removeDownload(id)
            paths = db.downloads()
        }
}
