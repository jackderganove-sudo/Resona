package dev.jackderganove.resona.desktop

import dev.jackderganove.resona.desktop.data.Track
import dev.jackderganove.resona.desktop.player.PlayQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayQueueTest {
    private fun t(id: String) = Track(id, "Titel $id", "Nebelwald")

    @Test
    fun nextAndPreviousStayInBounds() {
        var q = PlayQueue(listOf(t("a"), t("b")), 0)
        assertFalse(q.hasPrevious)
        q = q.next()
        assertEquals("b", q.current?.id)
        assertFalse(q.hasNext)
        assertEquals(q, q.next())
        assertEquals("a", q.previous().current?.id)
    }

    @Test
    fun enqueueSkipsDuplicatesOfUpcoming() {
        val q = PlayQueue(listOf(t("a"), t("b")), 0).enqueue(listOf(t("b"), t("c"), t("c")))
        assertEquals(listOf("a", "b", "c"), q.tracks.map { it.id })
    }

    @Test
    fun enqueueOnEmptyStartsAtZero() {
        val q = PlayQueue().enqueue(listOf(t("x")))
        assertEquals(0, q.index)
        assertNull(PlayQueue().current)
    }

    @Test
    fun playNextInsertsAfterCurrent() {
        val q = PlayQueue(listOf(t("a"), t("b")), 0).playNext(t("n"))
        assertEquals(listOf("a", "n", "b"), q.tracks.map { it.id })
        assertEquals(0, q.index)
    }

    @Test
    fun removeKeepsCurrent() {
        val q = PlayQueue(listOf(t("a"), t("b"), t("c")), 1)
        assertEquals("b", q.removeAt(0).current?.id)
        assertEquals(0, q.removeAt(0).index)
        assertEquals(q, q.removeAt(1))
    }

    @Test
    fun moveFollowsCurrent() {
        val q = PlayQueue(listOf(t("a"), t("b"), t("c")), 0).move(0, 2)
        assertEquals(listOf("b", "c", "a"), q.tracks.map { it.id })
        assertEquals("a", q.current?.id)
    }

    @Test
    fun shuffleKeepsPlayedPart() {
        val q = PlayQueue((1..20).map { t("$it") }, 4).shuffleUpcoming(kotlin.random.Random(7))
        assertEquals((1..5).map { "$it" }, q.tracks.take(5).map { it.id })
        assertTrue(q.tracks.map { it.id }.toSet() == (1..20).map { "$it" }.toSet())
    }
}
