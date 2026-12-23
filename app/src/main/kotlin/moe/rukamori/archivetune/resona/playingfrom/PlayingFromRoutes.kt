/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.playingfrom

import java.net.URLEncoder

/** Navigation routes of the place a queue was started from (shown as "Now playing" in the player). */
object PlayingFromRoutes {
    private const val LOCAL_PLAYLIST = "local_playlist/"
    private val placeholder = Regex("\\{([^}]+)\\}")

    fun localPlaylist(id: String) = LOCAL_PLAYLIST + encode(id)

    fun album(id: String) = "album/${encode(id)}"

    fun artist(id: String) = "artist/${encode(id)}"

    /** Null for ids without a playlist page: song radios and the hidden playlist behind an album. */
    fun onlinePlaylist(id: String?): String? {
        val plain = id?.removePrefix("VL")?.takeIf { it.isNotBlank() } ?: return null
        if (plain.startsWith("OLAK5uy_")) return null
        if (plain.startsWith("RD") && !plain.startsWith("RDCLAK")) return null
        return "online_playlist/${encode(plain)}"
    }

    /** The encoded id when [route] is a playlist of the library, else null. */
    fun localPlaylistId(route: String): String? =
        route.takeIf { it.startsWith(LOCAL_PLAYLIST) }?.removePrefix(LOCAL_PLAYLIST)

    /**
     * Fills a destination pattern such as "auto_playlist/{playlist}?tab={tab}" with its arguments.
     * Missing query arguments are left out; a missing path argument means there is no route.
     */
    fun fill(
        pattern: String,
        argument: (String) -> String?,
    ): String? {
        val pathPattern = pattern.substringBefore('?')
        if (placeholder.findAll(pathPattern).any { argument(it.groupValues[1]) == null }) return null
        val path = placeholder.replace(pathPattern) { match -> encode(argument(match.groupValues[1]).orEmpty()) }
        val query =
            pattern
                .substringAfter('?', "")
                .split('&')
                .filter { it.isNotEmpty() }
                .mapNotNull { part ->
                    val name = placeholder.find(part)?.groupValues?.get(1) ?: return@mapNotNull part
                    argument(name)?.let { value -> part.replace("{$name}", encode(value)) }
                }
        return if (query.isEmpty()) path else path + query.joinToString("&", prefix = "?")
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
