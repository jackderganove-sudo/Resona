/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.flyingcover

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlyingCoversTest {
    @Test
    fun `the cover in the tapped row wins over covers that only share the list`() {
        assertEquals("row", smallestUnambiguous(listOf("other" to 900f, "row" to 60f, "third" to 900f), maxArea = 500f))
    }

    @Test
    fun `no cover flies when the tap belongs to several covers`() {
        assertNull(smallestUnambiguous(listOf("a" to 300f, "b" to 300f), maxArea = 500f))
    }

    @Test
    fun `no cover flies when only the whole page connects it to the tap`() {
        assertNull(smallestUnambiguous(listOf("a" to 900f), maxArea = 500f))
        assertNull(smallestUnambiguous(emptyList<Pair<String, Float>>(), maxArea = 500f))
    }

    @Test
    fun `only pages with a large header picture receive a cover`() {
        assertTrue(routeHasCoverHeader("album/{albumId}", null))
        assertTrue(routeHasCoverHeader("artist/{artistId}", "UC123"))
        assertFalse(routeHasCoverHeader("artist/{artistId}", "mixcloud:dj"))
        assertFalse(routeHasCoverHeader("artist/{artistId}", "soundcloud:42"))
        assertFalse(routeHasCoverHeader("artist/{artistId}/songs", "UC123"))
        assertFalse(routeHasCoverHeader("home", null))
    }
}
