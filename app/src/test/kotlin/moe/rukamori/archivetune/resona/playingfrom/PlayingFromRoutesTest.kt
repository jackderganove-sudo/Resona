package moe.rukamori.archivetune.resona.playingfrom

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayingFromRoutesTest {
    private fun fill(
        pattern: String,
        vararg arguments: Pair<String, String>,
    ) = PlayingFromRoutes.fill(pattern, arguments.toMap()::get)

    @Test
    fun `fills path and query arguments`() {
        assertEquals("library", fill("library"))
        assertEquals("local_playlist/LP1", fill("local_playlist/{playlistId}", "playlistId" to "LP1"))
        assertEquals(
            "auto_playlist/liked?tab=a%20b%2Fc",
            fill("auto_playlist/{playlist}?tab={tab}", "playlist" to "liked", "tab" to "a b/c"),
        )
    }

    @Test
    fun `leaves out missing query arguments but needs the path`() {
        assertEquals("auto_playlist/liked", fill("auto_playlist/{playlist}?tab={tab}", "playlist" to "liked"))
        assertNull(fill("album/{albumId}"))
    }

    @Test
    fun `only real playlists have a page`() {
        assertEquals("online_playlist/PL1", PlayingFromRoutes.onlinePlaylist("VLPL1"))
        assertEquals("online_playlist/RDCLAK5uy_x", PlayingFromRoutes.onlinePlaylist("RDCLAK5uy_x"))
        assertNull(PlayingFromRoutes.onlinePlaylist("RDAMVMabc"))
        assertNull(PlayingFromRoutes.onlinePlaylist("OLAK5uy_abc"))
        assertNull(PlayingFromRoutes.onlinePlaylist(null))
    }

    @Test
    fun `recognises library playlists`() {
        assertEquals("LP1", PlayingFromRoutes.localPlaylistId(PlayingFromRoutes.localPlaylist("LP1")))
        assertNull(PlayingFromRoutes.localPlaylistId(PlayingFromRoutes.album("MPRE1")))
    }
}
