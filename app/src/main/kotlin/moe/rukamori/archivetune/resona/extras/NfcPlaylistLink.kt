/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.extras

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * What is written on an NFC sticker: `resona://nfc/p?l=<local id>&b=<YouTube id>&s=1`.
 *
 * Short names, because the smallest usual stickers (NTAG213) only hold about 130 characters.
 * The YouTube id finds the playlist again after a new installation, where the local id is another one.
 */
data class NfcPlaylistLink(
    val localId: String?,
    val browseId: String?,
    val shuffle: Boolean = false,
) {
    fun toUri(): String {
        val parts =
            listOfNotNull(
                localId?.let { "l=" + URLEncoder.encode(it, "UTF-8") },
                browseId?.let { "b=" + URLEncoder.encode(it, "UTF-8") },
                if (shuffle) "s=1" else null,
            )
        return PREFIX + "?" + parts.joinToString("&")
    }

    companion object {
        const val SCHEME = "resona"
        const val HOST = "nfc"
        private const val PREFIX = "$SCHEME://$HOST/p"

        /** Null for anything that is not one of Resona's stickers. */
        fun parse(uri: String?): NfcPlaylistLink? {
            if (uri == null || !uri.startsWith("$PREFIX?")) return null
            val values =
                uri
                    .substringAfter('?')
                    .split('&')
                    .mapNotNull { part ->
                        val value = runCatching { URLDecoder.decode(part.substringAfter('=', ""), "UTF-8") }.getOrNull()
                        if (value.isNullOrBlank()) null else part.substringBefore('=') to value
                    }.toMap()
            val link = NfcPlaylistLink(localId = values["l"], browseId = values["b"], shuffle = values["s"] == "1")
            return link.takeIf { it.localId != null || it.browseId != null }
        }
    }
}
