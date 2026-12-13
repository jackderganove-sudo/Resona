package moe.rukamori.archivetune.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceMergeTest {
    private fun sc(title: String, artist: String?, seconds: Int?) =
        SourceItem(SourceId.SOUNDCLOUD, ItemKind.TRACK, title.hashCode().toString(), title, artist, durationSeconds = seconds)

    private fun mc(title: String, artist: String, seconds: Int) =
        SourceItem(SourceId.MIXCLOUD, ItemKind.MIX, "/$artist/${title.hashCode()}/", title, artist, durationSeconds = seconds)

    @Test
    fun sameSongAcrossSources() {
        val yt = SourceMerge.Known("Flickermood", listOf("Forss"), 214)
        assertTrue(SourceMerge.isSame(sc("Flickermood", "Forss", 213), yt))
        assertTrue(SourceMerge.isSame(sc("Flickermood (Official Audio)", "forss", 215), yt))
        assertTrue(SourceMerge.isSame(sc("Forss - Flickermood", "Some Uploader", 214), yt))
        // Different length (extended mix) or different artist: kept.
        assertFalse(SourceMerge.isSame(sc("Flickermood", "Forss", 420), yt))
        assertFalse(SourceMerge.isSame(sc("Flickermood", "Someone Else", 214), yt))
    }

    @Test
    fun mergeInterleavesAndPrefersYouTube() {
        val yt = listOf(SourceMerge.Known("Flickermood", listOf("Forss"), 214))
        val soundcloud = listOf(sc("Flickermood", "Forss", 213), sc("Soulhack", "Forss", 300), sc("Soulhack", "Forss", 301))
        val mixcloud = listOf(mc("Forss live set", "forss", 3600))
        val merged = SourceMerge.mergeOthers(yt, soundcloud, mixcloud)
        assertEquals(listOf("Forss live set", "Soulhack"), merged.map { it.title })
    }
}
