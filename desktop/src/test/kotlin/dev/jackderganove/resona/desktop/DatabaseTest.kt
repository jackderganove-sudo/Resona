package dev.jackderganove.resona.desktop

import dev.jackderganove.resona.desktop.data.Database
import dev.jackderganove.resona.desktop.data.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.ZoneOffset

class DatabaseTest {
    private fun tmp(): File = Files.createTempDirectory("resona-db").toFile().let { File(it, "t.db") }

    private val a = Track("AAAAAAAAAA1", "Lichtung", "Nebelwald", "Moos", 200_000, null)
    private val b = Track("AAAAAAAAAA2", "Kaltes Glas", "Velvet Static", null, 180_000, null)

    @Test
    fun historyRoundTripIncludesSkips() {
        Database(tmp()).use { db ->
            db.insertEvent(a, 1_000_000, 200_000, 200_000, false, "desktop:test")
            db.insertEvent(a, 2_000_000, 60_000, 200_000, true)
            db.insertSkip(b, 3_000_000, 8_000, 180_000)
            assertEquals(2 to 1, db.counts())
            val plays = db.historyPlays(ZoneOffset.UTC)
            assertEquals(3, plays.size)
            assertEquals(2, plays.count { it.skipped })
            val recent = db.recentHistory()
            assertEquals(listOf(2_000_000L, 1_000_000L), recent.map { it.timestampMs })
            assertEquals("Lichtung", recent.first().track.title)
        }
    }

    @Test
    fun reopenKeepsDataAndSchema() {
        val f = tmp()
        Database(f).use { it.insertEvent(a, 1, 40_000, null, false) }
        Database(f).use { assertEquals(1 to 0, it.counts()) }
    }

    @Test
    fun likesAndPlaylists() {
        Database(tmp()).use { db ->
            assertFalse(db.isLiked(a.id))
            db.setLiked(a, true)
            assertTrue(db.isLiked(a.id))
            assertEquals(listOf(a.id), db.likedSongs().map { it.id })
            db.setLiked(a, false)
            assertFalse(db.isLiked(a.id))

            val id = db.createPlaylist("Vor einem Jahr · 14.12.2026", listOf(b, a))
            assertEquals(listOf(b.id, a.id), db.playlistTracks(id).map { it.id })
            assertEquals(2, db.playlists().single().size)
            db.deletePlaylist(id)
            assertTrue(db.playlists().isEmpty())
        }
    }

    @Test
    fun songsKeepsRequestedOrder() {
        Database(tmp()).use { db ->
            db.upsertSong(a)
            db.upsertSong(b)
            assertEquals(listOf(b.id, a.id), db.songs(listOf(b.id, "missing", a.id)).map { it.id })
        }
    }
}
