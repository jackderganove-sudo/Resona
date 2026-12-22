/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.lossless

import moe.rukamori.archivetune.history.LosslessMatching
import moe.rukamori.archivetune.resona.ResonaCodecLine

/** Short quality of the playing song: "Lossless", otherwise codec and bitrate ("Opus · 149 kbps"). Twin of the iPad's PlayingQuality. */
object PlayingQuality {
    const val LOSSLESS = "Lossless"

    private val lossyMp4Codecs = listOf("mp4a", "ec-3", "ac-3", "opus")

    /** The stored bitrate or, for imported files without one, the average of the file. */
    fun bitrate(
        stored: Int,
        sizeBytes: Long,
        durationSeconds: Int,
    ): Int =
        when {
            stored > 0 -> stored
            durationSeconds > 0 -> (sizeBytes * 8 / durationSeconds).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
            else -> stored
        }

    /** Null when nothing is known about the stream yet. [bitrate] in bit/s, 0 = unknown (imported files). */
    fun label(
        mime: String,
        codecs: String?,
        bitrate: Int,
        sizeBytes: Long,
        durationSeconds: Int,
    ): String? {
        val codec = codecs.orEmpty().trim().lowercase()
        if (codec.startsWith("flac") || codec.startsWith("alac")) return LOSSLESS
        if (lossyMp4Codecs.none { codec.startsWith(it) } && LosslessMatching.isLossless(mime, sizeBytes, durationSeconds)) return LOSSLESS
        val name =
            ResonaCodecLine.codecName(codecs, mime)
                ?: when (val container = ResonaCodecLine.container(mime)) {
                    "MPEG", "MP3" -> "MP3"
                    "MP4", "M4A", "X-M4A", "AAC", "MP4A-LATM", "AAC-ADTS" -> "AAC"
                    else -> container
                }
        val kbps = bitrate(bitrate, sizeBytes, durationSeconds) / 1000
        return listOfNotNull(name.takeIf { it.isNotBlank() }, "$kbps kbps".takeIf { kbps > 0 })
            .joinToString(" · ")
            .takeIf { it.isNotEmpty() }
    }
}
