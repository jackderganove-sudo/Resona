package moe.rukamori.archivetune.resona.lyricsearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsSearchIndexTest {
    private fun index(vararg songs: Pair<String, String>) =
        LyricsSearchIndex().apply { songs.forEach { (id, lyrics) -> put(id, LyricsSearchIndex.lines(lyrics)) } }

    private val river =
        """
        [00:10.00]Paper boats are drifting down the river
        [00:14.50]I don't remember where they came from
        [00:19.00]Über den Dächern tanzt der Morgen
        """.trimIndent()
    private val lamp = "The kitchen lamp is humming low\nAnd nobody is coming home"

    private fun LyricsSearchIndex.ids(query: String) = search(query).map { it.songId }

    @Test
    fun `finds the line with its time`() {
        val hit = index("river" to river, "lamp" to lamp).search("drifting down the river").single()
        assertEquals("river", hit.songId)
        assertEquals(10_000L, hit.timeMs)
        assertEquals("Paper boats are drifting down the river", hit.snippet)
        assertEquals(1f, hit.score, 0.001f)
    }

    @Test
    fun `ignores case, accents, apostrophes and punctuation`() {
        val index = index("river" to river)
        assertEquals(listOf("river"), index.ids("I DONT remember, where"))
        assertEquals(listOf("river"), index.ids("uber den dachern"))
    }

    @Test
    fun `runs over the end of a line`() {
        val hit = index("lamp" to lamp).search("humming low and nobody").single()
        assertEquals("The kitchen lamp is humming low / And nobody is coming home", hit.snippet)
        assertNull(hit.timeMs)
    }

    @Test
    fun `forgives a wrong, a missing and a misspelled word`() {
        val index = index("river" to river, "lamp" to lamp)
        assertEquals(listOf("river"), index.ids("paper ships are drifting down"))
        assertEquals(listOf("river"), index.ids("boats drifting down the river"))
        assertEquals(listOf("lamp"), index.ids("the kitchn lamp is huming"))
    }

    @Test
    fun `the last word may still be typed`() {
        assertEquals(listOf("lamp"), index("lamp" to lamp).ids("nobody is com"))
    }

    @Test
    fun `order and closeness matter`() {
        val index = index("lamp" to lamp)
        assertEquals(emptyList<String>(), index.ids("home coming nobody low"))
        assertEquals(emptyList<String>(), index.ids("kitchen nobody"))
    }

    @Test
    fun `the exact line comes first`() {
        val index = index("close" to "paper boots are drifting down", "exact" to "paper boats are drifting down")
        assertEquals(listOf("exact", "close"), index.ids("paper boats are drifting down"))
    }

    @Test
    fun `reads word timed lyrics and TTML`() {
        val enhanced = "[00:05.00]<00:05.00>Silver <00:05.50>trains <00:06.00>at <00:06.30>midnight"
        val ttml =
            """<tt xmlns="http://www.w3.org/ns/ttml"><body><div><p begin="00:07.000" end="00:09.000">""" +
                """<span begin="00:07.000" end="00:08.000">Glass </span><span begin="00:08.000" end="00:09.000">mountains</span></p></div></body></tt>"""
        val index = index("lrc" to enhanced, "ttml" to ttml)
        assertEquals(5_000L, index.search("silver trains at midnight").single().timeMs)
        assertEquals(listOf("ttml"), index.ids("glass mountains"))
    }

    @Test
    fun `finds scripts without spaces`() {
        assertEquals(listOf("ja"), index("ja" to "夜の川を渡る", "lamp" to lamp).ids("川を渡る"))
    }

    @Test
    fun `replaced and removed songs are no longer found`() {
        val index = index("a" to lamp)
        index.put("a", LyricsSearchIndex.lines(river))
        assertEquals(emptyList<String>(), index.ids("kitchen lamp"))
        index.remove("a")
        assertEquals(emptyList<String>(), index.ids("paper boats"))
    }

    @Test
    fun `too little text finds nothing`() {
        assertEquals(emptyList<String>(), index("lamp" to lamp).ids("is"))
        assertEquals(emptyList<String>(), index("lamp" to lamp).ids("  "))
        assertFalse(LyricsSearchIndex.isScrap("nobody"))
        assertTrue(LyricsSearchIndex.isScrap("nobody is"))
    }

    @Test
    fun `a big library is searched quickly`() {
        val random = java.util.Random(1)
        val words = List(20_000) { "w" + Integer.toString(random.nextInt(1_000_000), 36) } + List(300) { "the" }
        val index = LyricsSearchIndex()
        repeat(3_000) { song ->
            index.put("$song", List(50) { line -> SearchableLine(List(7) { if (it % 3 == 0) "the" else words[random.nextInt(words.size)] }.joinToString(" "), line * 1_000L) })
        }
        index.put("wanted", LyricsSearchIndex.lines(river))
        val start = System.nanoTime()
        assertEquals("wanted", index.search("down the river i dont remember").first().songId)
        val ms = (System.nanoTime() - start) / 1_000_000
        println("search over ${index.size} songs: $ms ms")
        assertTrue("took $ms ms", ms < 3_000)
    }
}
