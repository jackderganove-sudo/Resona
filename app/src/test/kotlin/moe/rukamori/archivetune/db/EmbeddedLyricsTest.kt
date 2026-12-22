/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.db

import moe.rukamori.archivetune.db.entities.LyricsEntity
import moe.rukamori.archivetune.db.entities.needsRemoteFetch
import moe.rukamori.archivetune.db.entities.withEmbeddedLyrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lyrics from the internet come first, those in the audio file only stand in. */
class EmbeddedLyricsTest {
    private val now = 1_000_000_000_000L
    private val day = LyricsEntity.NOT_FOUND_RETRY_INTERVAL_MS

    private fun row(
        source: LyricsEntity.Source,
        lyrics: String = "online",
        provider: String? = null,
    ) = LyricsEntity("a", lyrics, source.value, now, provider)

    @Test
    fun embeddedLyricsStillAskTheInternet() {
        val embedded = null.withEmbeddedLyrics("a", "file")!!
        assertEquals("file", embedded.lyrics)
        assertTrue(embedded.needsRemoteFetch())
        val checked = embedded.copy(provider = LyricsEntity.EMBEDDED_ONLINE_CHECKED, updatedAt = now)
        assertFalse(checked.needsRemoteFetch(now + 1))
        assertTrue(checked.needsRemoteFetch(now + day))
    }

    @Test
    fun rescanKeepsOnlineAndOwnLyrics() {
        listOf(
            LyricsEntity.Source.REMOTE,
            LyricsEntity.Source.USER_SELECTION,
            LyricsEntity.Source.USER_EDIT,
            LyricsEntity.Source.TRANSLATION,
            LyricsEntity.Source.AI_TRANSLATION,
        ).forEach { assertNull(it.name, row(it).withEmbeddedLyrics("a", "file")) }
        assertNull(row(LyricsEntity.Source.EMBEDDED, "file").withEmbeddedLyrics("a", "file"))
    }

    @Test
    fun embeddedLyricsReplaceNotFound() {
        val stored = row(LyricsEntity.Source.REMOTE, LyricsEntity.LYRICS_NOT_FOUND).withEmbeddedLyrics("a", "file")!!
        assertEquals("file", stored.lyrics)
        assertFalse(stored.needsRemoteFetch(now + 1))
    }
}
