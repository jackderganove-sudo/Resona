package dev.jackderganove.resona.desktop

import dev.jackderganove.resona.desktop.player.UriTracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.file.Files

class UriTracksTest {
    @Test
    fun youtubeLinks() {
        assertEquals("AAAAAAAAAA1", UriTracks.youtubeId("https://music.youtube.com/watch?v=AAAAAAAAAA1&list=RDAMVM"))
        assertEquals("AAAAAAAA-_1", UriTracks.youtubeId("https://www.youtube.com/watch?feature=x&v=AAAAAAAA-_1"))
        assertEquals("AAAAAAAAAA1", UriTracks.youtubeId("https://youtu.be/AAAAAAAAAA1"))
        assertNull(UriTracks.youtubeId("https://example.com/watch?v=AAAAAAAAAA1"))
        assertNull(UriTracks.youtubeId("https://youtube.com/watch?v=short"))
    }

    @Test
    fun localFiles() {
        val f = Files.createTempFile("Nebelwald - Lichtung", ".ogg").toFile()
        val t = UriTracks.fromArgument(f.absolutePath)!!
        assertEquals("local", t.source)
        assertEquals(f.absolutePath, t.playUrl)
        assertEquals(f.absolutePath, UriTracks.fromArgument(f.toURI().toString())!!.id)
        assertNull(UriTracks.fromArgument("/does/not/exist.mp3"))
    }
}
