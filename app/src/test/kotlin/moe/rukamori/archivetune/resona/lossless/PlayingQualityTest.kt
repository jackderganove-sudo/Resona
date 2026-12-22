/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.lossless

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Same cases as the iPad's PlayingQualityTests. */
class PlayingQualityTest {
    private fun label(mime: String, codecs: String? = "", bitrate: Int = 0, size: Long = 0, seconds: Int = 200) =
        PlayingQuality.label(mime, codecs, bitrate, size, seconds)

    @Test
    fun lossless() {
        assertEquals("Lossless", label("audio/flac", size = 25_000_000))
        assertEquals("Lossless", label("audio/x-wav"))
        assertEquals("Lossless", label("audio/mp4", codecs = "flac"))
        // ALAC in M4A: only the average bitrate tells it apart from AAC.
        assertEquals("Lossless", label("audio/mp4", size = 25_000_000))
    }

    @Test
    fun compressed() {
        assertEquals("Opus · 149 kbps", label("audio/webm; codecs=\"opus\"", "opus", 149_000))
        assertEquals("AAC · 256 kbps", label("audio/mp4", "mp4a.40.2", 256_000))
        assertEquals("MP3 · 320 kbps", label("audio/mpeg", size = 8_000_000))
        assertEquals("AAC · 256 kbps", label("audio/mp4", size = 6_400_000))
        assertEquals("AAC · 800 kbps", label("audio/mp4", "mp4a.40.2", 800_000, size = 20_000_000))
    }

    @Test
    fun unknown() {
        assertNull(label(""))
        assertEquals("MP3", label("audio/mpeg", seconds = 0))
    }
}
