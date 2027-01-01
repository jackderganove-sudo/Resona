package moe.rukamori.archivetune.resona.artistmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class ArtistMapTest {
    private fun artist(id: String) = MapArtist(id, "Artist $id", null)

    private fun artists(vararg ids: String) = ids.map(::artist)

    private fun ArtistMap.distance(
        a: String,
        b: String,
    ) = hypot(nodes.getValue(a).x - nodes.getValue(b).x, nodes.getValue(a).y - nodes.getValue(b).y)

    private fun ArtistMap.assertNothingOverlaps() {
        val all = nodes.values.toList()
        for (i in all.indices) {
            for (j in i + 1 until all.size) {
                val distance = hypot(all[i].x - all[j].x, all[i].y - all[j].y)
                assertTrue("${all[i].id} and ${all[j].id} are $distance apart", distance >= ArtistMap.MIN_DISTANCE - 1f)
            }
        }
    }

    @Test
    fun aTapPutsSimilarArtistsAroundTheOneThatStaysInPlace() {
        val map = ArtistMap.start(artists("a")).open("a", artists("b", "c", "a", "b", "d"), maxNew = 2)
        assertEquals(listOf("a", "b", "c"), map.nodes.keys.toList())
        assertEquals(listOf("d"), map.hidden("a").map { it.id })
        assertEquals(0f, map.nodes.getValue("a").x)
        assertEquals(0f, map.nodes.getValue("a").y)
        assertEquals(setOf(MapLink("a", "b"), MapLink("a", "c")), map.links.toSet())
        map.assertNothingOverlaps()
    }

    @Test
    fun anotherTapBringsTheRest() {
        val list = artists("b", "c", "d")
        val map = ArtistMap.start(artists("a")).open("a", list, maxNew = 1).open("a", list)
        assertEquals(setOf("a", "b", "c", "d"), map.nodes.keys)
        assertTrue(map.hidden("a").isEmpty())
    }

    @Test
    fun knownArtistsAreLinkedInsteadOfShownTwice() {
        val map =
            ArtistMap
                .start(artists("a", "b"))
                .open("a", artists("x", "b"))
                .open("b", artists("a", "x", "y"))
        assertEquals(setOf("a", "b", "x", "y"), map.nodes.keys)
        assertEquals(setOf(MapLink("a", "b"), MapLink("a", "x"), MapLink("b", "x"), MapLink("b", "y")), map.links.toSet())
    }

    @Test
    fun anArtistNotTakenAtFirstIsLinkedOnceSomebodyElseBringsThem() {
        val map =
            ArtistMap
                .start(artists("a"))
                .open("a", artists("b", "z"), maxNew = 1)
                .open("b", artists("z"))
        assertTrue(MapLink("a", "z") in map.links)
    }

    @Test
    fun newArtistsGrowAwayFromWhereTheUserCameFrom() {
        val map = ArtistMap.start(artists("a")).open("a", artists("b")).open("b", artists("c"))
        assertTrue(map.distance("a", "c") > map.distance("a", "b"))
    }

    @Test
    fun aLongWalkStaysReadableAndLimited() {
        var map = ArtistMap.start(artists("1", "2", "3", "4", "5"))
        var next = "1"
        repeat(40) { step ->
            map = map.open(next, (0 until 10).map { artist("$step-$it") } + artist("${step / 2}-3"))
            map.assertNothingOverlaps()
            assertTrue(next in map.nodes)
            next = "$step-${step % 8}"
        }
        assertTrue("${map.nodes.size} artists", map.nodes.size <= ArtistMap.MAX_NODES)
        // The start and the way walked are still there.
        assertTrue(map.nodes.keys.containsAll(listOf("1", "2", "3", "4", "5", "0-0", "1-1", "20-4")))
    }

    @Test
    fun theOwnPageFillsInWhatWasMissing() {
        val map = ArtistMap.start(listOf(MapArtist("a", "", "small"))).withDetails(MapArtist("a", "Name", "large"))
        assertEquals(MapArtist("a", "Name", "small"), map.nodes.getValue("a").artist)
    }

    @Test
    fun anArtistNoLongerOnTheMapChangesNothing() {
        val map = ArtistMap.start(artists("a"))
        assertSame(map, map.open("gone", artists("b")))
        assertSame(map, map.withDetails(artist("gone")))
        assertFalse("b" in map.nodes)
    }
}
