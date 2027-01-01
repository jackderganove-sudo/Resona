package moe.rukamori.archivetune.resona.songtree

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SongTreeTest {
    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    private fun credit(
        name: String,
        id: String = name,
    ) = """"artist-credit":[{"name":"$name","joinphrase":"","artist":{"id":"$id","name":"$name"}}]"""

    private fun performance(
        vararg attributes: String,
        work: String = "w1",
    ) = """{"type":"performance","direction":"forward","attributes":[${attributes.joinToString { "\"$it\"" }}],"work":{"id":"$work","title":"Work"}}"""

    private fun recording(
        id: String,
        title: String,
        artist: String,
        relations: String = "",
        date: String = "",
    ) = json("""{"id":"$id","title":"$title","first-release-date":"$date",${credit(artist)},"relations":[$relations]}""")

    private fun producer(
        name: String,
        attribute: String = "",
    ) = """{"type":"producer","direction":"backward","attributes":[${if (attribute.isEmpty()) "" else "\"$attribute\""}],"artist":{"id":"$name","name":"$name"}}"""

    @Test
    fun `video titles lose their extras but keep the version`() {
        assertEquals("Stronger", SongTreeRules.cleanTitle("Kanye West - Stronger (Official Video)", "Kanye West"))
        assertEquals("Levitating", SongTreeRules.cleanTitle("Levitating (feat. DaBaby)", "Dua Lipa"))
        assertEquals("Wonderwall", SongTreeRules.cleanTitle("Wonderwall - Remastered 2014", "Oasis"))
        assertEquals("Roads (Live)", SongTreeRules.cleanTitle("Roads (Live)", "Portishead"))
        assertEquals("Stan", SongTreeRules.cleanTitle("Stan ft. Dido", "Eminem"))
        // Another dash belongs to the title, and a title is never emptied.
        assertEquals("Anti - Hero", SongTreeRules.cleanTitle("Anti - Hero", "Taylor Swift"))
        assertEquals("(Lyrics)", SongTreeRules.cleanTitle("(Lyrics)", "X"))
    }

    @Test
    fun `quotes in a title do not break the search`() {
        assertEquals(
            """recording:"Say \"Hi\"" AND artist:"A\\B"""",
            SongTreeRules.searchQuery(SongTreeQuery("Say \"Hi\"", "A\\B - Topic")),
        )
    }

    @Test
    fun `the studio version with the right length wins`() {
        fun entry(
            id: String,
            title: String,
            seconds: Int,
            note: String = "",
            artist: String = "Kanye West",
        ) = """{"id":"$id","title":"$title","length":${seconds * 1000},"disambiguation":"$note",${credit(artist)}}"""
        val answer =
            json(
                """{"recordings":[${entry("live", "Stronger", 312, "live, 2011-04-17: Coachella")},${entry("short", "Stronger", 250)},
                ${entry("album", "Stronger", 311)},${entry("remix", "Stronger (A-Trak remix)", 312)},
                ${entry("other", "Stronger", 312, artist = "Britney Spears")}]}""",
            ).objects("recordings")
        assertEquals(listOf("album", "short", "live"), SongTreeRules.candidates(SongTreeQuery("Stronger", "Kanye West", 312), answer))
        // What most people hear beats a few seconds of difference.
        assertEquals(
            "short",
            SongTreeRules.candidates(SongTreeQuery("Stronger", "Kanye West", 312), answer, mapOf("short" to 700_000L, "album" to 3L)).first(),
        )
        assertEquals(listOf("remix"), SongTreeRules.candidates(SongTreeQuery("Stronger (A-Trak Remix)", "Kanye West", 312), answer))
    }

    @Test
    fun `credits come from the recording and its work`() {
        val work =
            """{"type":"performance","attributes":[],"work":{"id":"w1","title":"Stronger","relations":[
            {"type":"writer","artist":{"id":"ye","name":"Ye"}},{"type":"composer","artist":{"id":"ye","name":"Ye"}},
            {"type":"lyricist","artist":{"id":"x","name":"[traditional]"}},{"type":"publishing","artist":{"id":"p","name":"Publisher"}},
            {"type":"based on","direction":"backward","work":{"id":"w0","title":"Harder"}},
            {"type":"based on","direction":"forward","work":{"id":"w9","title":"Later"}}]}}"""
        val sample = """{"type":"samples material","direction":"forward","recording":{"id":"s","title":"Harder",${credit("Daft Punk")}}}"""
        val sampledBy = """{"type":"samples material","direction":"backward","recording":{"id":"b","title":"Mashup",${credit("DJ")}}}"""
        val details =
            SongTreeRules.details(
                recording("r", "Stronger", "Ye", "$work,$sample,$sampledBy,${producer("Mike Dean")},${producer("Boss", "executive")}", "2007-07-31"),
            )!!
        assertEquals(listOf(TreePerson("ye", "Ye"), TreePerson(null, "[traditional]")), details.tree.writers)
        assertEquals(listOf("Mike Dean"), details.tree.producers.map { it.name })
        assertEquals(listOf("Daft Punk"), details.tree.samples.map { it.artist })
        assertEquals(listOf("Mashup"), details.tree.sampledBy.map { it.title })
        assertEquals(2007, details.tree.year)
        assertEquals(mapOf("w0" to "Harder"), details.basedOn)
        assertFalse(details.isCover)
    }

    @Test
    fun `covers are by others, and own versions only add credits`() {
        val details = SongTreeRules.details(recording("r", "Sonne", "Rammstein", performance()))!!
        val tree =
            SongTreeRules.withOtherRecordings(
                details,
                listOf(
                    recording("album", "Sonne", "Rammstein", performance() + "," + producer("Jacob Hellner")),
                    recording("remix", "Sonne (Clawfinger remix)", "Rammstein", performance() + "," + producer("Clawfinger")),
                    recording("c1", "Sonne", "ABÉLARD", performance("cover")),
                    recording("c2", "Sonne (live)", "Abelard", performance("cover", "live")),
                    recording("k", "Sonne", "Karaoke Band", performance("cover", "karaoke")),
                    recording("m", "Rammstein medley", "Band", performance("cover", "medley")),
                    recording("other", "Mein Herz brennt", "Band", performance("cover", work = "w2")),
                ),
            )
        assertEquals(listOf("Jacob Hellner"), tree.producers.map { it.name })
        assertEquals(listOf("c1", "c2"), tree.covers.map { it.recordingId })
        assertNull(tree.earliest)
        val ranked = SongTreeRules.ranked(tree, mapOf("c2" to 9L))
        assertEquals(listOf("c2"), ranked.covers.map { it.recordingId })
    }

    @Test
    fun `a cover names the earliest recording`() {
        val details = SongTreeRules.details(recording("r", "Killing Me Softly With His Song", "Fugees", performance("cover"), "2010"))!!
        assertTrue(details.isCover)
        val tree =
            SongTreeRules.withOtherRecordings(
                details,
                listOf(
                    recording("flack", "Killing Me Softly", "Roberta Flack", performance(), "1973-01"),
                    recording("first", "Killing Me Softly", "Lori Lieberman", performance(), "1972"),
                    recording("own", "Killing Me Softly (album)", "Fugees", performance("cover") + "," + producer("Lauryn Hill"), "1996-02-13"),
                    recording("live", "Killing Me Softly (live)", "Someone", performance("live"), "1971"),
                    recording("c", "Killing Me Softly", "Cover Band", performance("cover"), "1970"),
                ),
            )
        assertEquals(1996, tree.year)
        assertEquals(listOf("Lauryn Hill"), tree.producers.map { it.name })
        assertEquals("Lori Lieberman", tree.earliest?.artist)
        assertEquals(listOf("Cover Band"), tree.covers.map { it.artist })
    }

    @Test
    fun `a YouTube hit has to be the same song by the same artist`() {
        val song = TreeSong("x", "Pastime Paradise", "Stevie Wonder")
        assertTrue(SongTreeRules.isSong(song, "Pastime Paradise", listOf("Stevie Wonder")))
        assertTrue(SongTreeRules.isSong(song, "Stevie Wonder - Pastime Paradise (Official Audio)", listOf("Some Channel")))
        assertFalse(SongTreeRules.isSong(song, "Pastime Paradise", listOf("Patti Smith")))
        assertFalse(SongTreeRules.isSong(song, "Pastime Paradise (Live)", listOf("Stevie Wonder")))
        assertFalse(SongTreeRules.isSong(song, "Gangsta's Paradise", listOf("Stevie Wonder")))
        assertTrue(SongTreeRules.isSong(TreeSong("x", "Gangsta’s Paradise", "Coolio featuring L.V."), "Gangsta's Paradise (feat. L.V.)", listOf("Coolio")))
    }

    @Test
    fun `written works keep only those the person wrote`() {
        val answer =
            json(
                """{"works":[
                {"title":"Mine","relations":[{"type":"composer","artist":{"id":"p"}},{"type":"performance","recording":{"id":"r1"}},{"type":"performance","recording":{"id":"r2"}}]},
                {"title":"Translated","relations":[{"type":"translator","artist":{"id":"p"}},{"type":"performance","recording":{"id":"r3"}}]},
                {"title":"Never recorded","relations":[{"type":"writer","artist":{"id":"p"}}]}]}""",
            )
        assertEquals(listOf(WrittenWork("Mine", listOf("r1", "r2"))), SongTreeRules.written("p", answer))
    }

    @Test
    fun `written and produced songs become one list, most heard first`() {
        val songs =
            SongTreeRules.personSongs(
                produced = listOf(TreeSong("a", "One", "X", 2001, 5, produced = true), TreeSong("b", "Two", "X", 2000, 50, produced = true)),
                written = listOf(TreeSong("c", "One", "X", 1999, 90, wrote = true)),
            )
        assertEquals(listOf(TreeSong("c", "One", "X", 1999, 90, wrote = true, produced = true), TreeSong("b", "Two", "X", 2000, 50, produced = true)), songs)
    }
}
