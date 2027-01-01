package moe.rukamori.archivetune.resona.resume

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ResumeRulesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val minute = 60_000L
    private val before = mapOf("mix" to ResumePoint(42 * minute, 1L))

    private fun after(positionMs: Long, durationMs: Long = 120 * minute, id: String = "mix", podcast: Boolean = false) =
        ResumeRules.after(before, id, positionMs, durationMs, podcast, now = 2L)

    @Test
    fun `remembers the place in a long mix`() {
        assertEquals(mapOf("mix" to ResumePoint(50 * minute, 2L)), after(50 * minute))
    }

    @Test
    fun `a short listen keeps the old place`() {
        assertSame(before, after(30_000L))
    }

    @Test
    fun `heard to the end is done`() {
        assertEquals(emptyMap<String, ResumePoint>(), after(120 * minute - 30_000L))
    }

    @Test
    fun `songs are not remembered, short podcasts are`() {
        assertSame(before, after(3 * minute, durationMs = 8 * minute, id = "song"))
        assertEquals(setOf("mix", "show"), after(3 * minute, durationMs = 8 * minute, id = "show", podcast = true).keys)
        assertSame(before, after(3 * minute, durationMs = 0L, id = "live"))
    }

    @Test
    fun `starts a little before the place`() {
        assertEquals(42 * minute - 5_000L, ResumeRules.startAt(before.getValue("mix")))
    }

    @Test
    fun `the oldest places go first`() {
        val full = (1..ResumeRules.LIMIT).associate { "m$it" to ResumePoint(2 * minute, it.toLong()) }
        val next = ResumeRules.after(full, "new", 5 * minute, 60 * minute, false, now = 1_000L)
        assertEquals(ResumeRules.LIMIT, next.size)
        assertEquals(false, "m1" in next)
        assertEquals(true, "new" in next)
    }

    @Test
    fun `survives a restart, and a broken file counts as empty`() {
        ResumePointFile(folder.root).write(before)
        assertEquals(before, ResumePointFile(folder.root).read())
        folder.root.resolve("resona_resume_points.json").writeText("{broken")
        assertEquals(emptyMap<String, ResumePoint>(), ResumePointFile(folder.root).read())
    }
}
