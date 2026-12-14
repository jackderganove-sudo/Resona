package dev.jackderganove.resona.desktop.player

import dev.jackderganove.resona.desktop.data.Track
import java.io.File
import java.net.URI

/** Turns command line arguments / MPRIS OpenUri values into tracks (YouTube links, local files). */
object UriTracks {
    private val ytId = Regex("^[A-Za-z0-9_-]{11}$")

    fun youtubeId(text: String): String? {
        val uri = runCatching { URI(text.trim()) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
        val id =
            when (host) {
                "youtu.be" -> uri.path?.trim('/')
                "youtube.com", "music.youtube.com" ->
                    uri.rawQuery?.split('&')?.firstOrNull { it.startsWith("v=") }?.substringAfter("v=")
                        ?: uri.path?.takeIf { it.startsWith("/shorts/") }?.removePrefix("/shorts/")
                else -> null
            }
        return id?.takeIf { ytId.matches(it) }
    }

    fun fromArgument(arg: String): Track? {
        youtubeId(arg)?.let { return Track(id = it, title = it, artists = "", source = "youtube") }
        val file =
            when {
                arg.startsWith("file:") -> runCatching { File(URI(arg)) }.getOrNull()
                else -> File(arg)
            } ?: return null
        if (!file.isFile) return null
        return Track(id = file.absolutePath, title = file.nameWithoutExtension, artists = "", source = "local")
    }
}
