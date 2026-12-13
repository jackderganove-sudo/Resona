package moe.rukamori.archivetune.history

import moe.rukamori.archivetune.history.HistoryMixes.DayPart
import moe.rukamori.archivetune.history.HistoryMixes.Kind
import moe.rukamori.archivetune.history.HistoryMixes.Play
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/** Same cases as HistoryMixesTests.swift. Now = Sunday 13 Dec 2026, 21:30. */
class HistoryMixesTest {
    private val now = LocalDateTime.parse("2026-12-13T21:30:00")

    private fun p(
        id: String,
        time: String,
        played: Long = 200_000,
        duration: Long? = 200_000,
        skipped: Boolean = false,
    ) = Play(id, LocalDateTime.parse(time), played, duration, skipped)

    private fun ids(prefix: String, n: Int) = (1..n).map { "$prefix$it" }

    @Test
    fun dayParts() {
        assertEquals(DayPart.NIGHT, HistoryMixes.dayPart(4))
        assertEquals(DayPart.MORNING, HistoryMixes.dayPart(5))
        assertEquals(DayPart.MIDDAY, HistoryMixes.dayPart(11))
        assertEquals(DayPart.AFTERNOON, HistoryMixes.dayPart(17))
        assertEquals(DayPart.EVENING, HistoryMixes.dayPart(21))
        assertEquals(DayPart.NIGHT, HistoryMixes.dayPart(22))
    }

    @Test
    fun hiddenWithLittleHistory() {
        val few = (1..48).map { p("f$it", "2026-12-01T10:00:00") } + p("x", "2026-11-01T10:00:00")
        assertTrue(HistoryMixes.compute(few, now).isEmpty())
        // 50 plays but all on two days less than a week apart.
        val shortSpan = (1..50).map { p("f$it", if (it % 2 == 0) "2026-12-10T10:00:00" else "2026-12-12T10:00:00") }
        assertTrue(HistoryMixes.compute(shortSpan, now).isEmpty())
    }

    @Test
    fun oneYearAgo() {
        val plays =
            ids("y", 8).mapIndexed { i, id -> p(id, "2025-12-1${(i % 5) + 1}T18:00:00") } +
                // played twice → first
                p("y8", "2025-12-16T18:00:00") +
                // skipped more than heard → never
                listOf(p("bad", "2025-12-13T18:00:00"), p("bad", "2025-12-13T18:05:00", skipped = true), p("bad", "2025-12-13T18:06:00", skipped = true)) +
                // outside ±3 days
                p("late", "2025-12-17T18:00:00")
        val mix = HistoryMixes.oneYearAgo(plays, now)!!
        assertEquals(Kind.ONE_YEAR_AGO, mix.kind)
        assertEquals(LocalDate.parse("2025-12-13"), mix.date)
        assertEquals(8, mix.songIds.size)
        assertEquals("y8", mix.songIds.first())
        assertTrue("bad" !in mix.songIds && "late" !in mix.songIds)
        // Seven songs are not enough.
        assertNull(HistoryMixes.oneYearAgo(plays.filter { it.songId != "y1" }, now))
    }

    @Test
    fun thisTimeWeightsSameWeekday() {
        val plays =
            ids("e", 8).map { p(it, "2026-12-09T20:00:00") } + // Wednesday evening: 1 each
                p("top", "2026-12-06T19:00:00") + // Sunday evenings: 2 + 2
                p("top", "2026-11-29T19:00:00") +
                p("e1", "2026-12-02T21:00:00") + // e1 now 2
                p("morning", "2026-12-06T08:00:00") + // other part of the day
                p("old", "2026-09-01T20:00:00") // more than 90 days ago
        val mix = HistoryMixes.thisTime(plays, now)!!
        assertEquals(DayOfWeek.SUNDAY, mix.weekday)
        assertEquals(DayPart.EVENING, mix.dayPart)
        assertEquals(9, mix.songIds.size)
        // top (4) before e1 (2)
        assertEquals(listOf("top", "e1"), mix.songIds.take(2))
        assertTrue("morning" !in mix.songIds && "old" !in mix.songIds)
    }

    @Test
    fun underratedHeardCompletelyButRarely() {
        val plays =
            ids("u", 8).mapIndexed { i, id -> p(id, "2026-11-0${i + 1}T12:00:00", played = 196_000) } +
                p("u8", "2026-11-20T12:00:00", played = 200_000) + // second full play, newest
                (1..4).map { p("often", "2026-11-1${it}T12:00:00") } + // played 4 times
                p("half", "2026-11-25T12:00:00", played = 100_000) + // 50 %
                listOf(p("skip", "2026-11-26T12:00:00"), p("skip", "2026-11-27T12:00:00", played = 40_000, skipped = true)) +
                p("nolen", "2026-11-28T12:00:00", duration = null)
        val mix = HistoryMixes.underrated(plays, now)!!
        assertEquals(ids("u", 8).sortedByDescending { if (it == "u8") 99 else it.drop(1).toInt() }, mix.songIds)
    }

    @Test
    fun longTimeNoHear() {
        val old = "2026-09-01T12:00:00"
        val plays =
            ids("l", 8).flatMap { id -> (1..5).map { p(id, old) } } +
                (1..6).map { p("l1", "2026-08-0${it}T12:00:00") } + // l1 score 11 → first
                (1..5).map { p("recent", old) } + p("recent", "2026-12-01T12:00:00") +
                (1..4).map { p("four", old) }
        val mix = HistoryMixes.longTime(plays, now)!!
        assertEquals(8, mix.songIds.size)
        assertEquals("l1", mix.songIds.first())
        assertTrue("recent" !in mix.songIds && "four" !in mix.songIds)
    }

    @Test
    fun onRepeatSkipsCountNegative() {
        val plays =
            ids("r", 8).flatMap { id -> (1..2).map { p(id, "2026-12-0${it}T12:00:00") } } +
                (1..3).map { p("r3", "2026-12-1${it}T08:00:00") } + // r3 score 5 → first
                (1..3).map { p("skippy", "2026-12-0${it}T12:00:00") } +
                (1..2).map { p("skippy", "2026-12-0${it}T13:00:00", played = 31_000, skipped = true) } +
                (1..3).map { p("old", "2026-11-0${it}T12:00:00") }
        val mix = HistoryMixes.onRepeat(plays, now)!!
        assertEquals(8, mix.songIds.size)
        assertEquals("r3", mix.songIds.first())
        assertTrue("skippy" !in mix.songIds && "old" !in mix.songIds)
    }

    @Test
    fun discoveredLastMonthOrBefore() {
        val nov = ids("n", 8).map { p(it, "2026-11-15T12:00:00") } + p("known", "2026-10-02T12:00:00") + p("known", "2026-11-03T12:00:00")
        val mix = HistoryMixes.discovered(nov, now)!!
        assertEquals(YearMonth.of(2026, 11), mix.month)
        assertTrue("known" !in mix.songIds)
        // November with three new songs only: October is used.
        val oct = ids("o", 8).map { p(it, "2026-10-10T12:00:00") } + ids("n", 3).map { p(it, "2026-11-15T12:00:00") }
        assertEquals(YearMonth.of(2026, 10), HistoryMixes.discovered(oct, now)!!.month)
        // A first play that was skipped is not a discovery.
        val skipped = ids("s", 8).map { p(it, "2026-11-10T12:00:00", played = 31_000, skipped = true) }
        assertNull(HistoryMixes.discovered(skipped, now))
    }

    @Test
    fun computeKeepsOrderAndIgnoresFuture() {
        val plays =
            ids("y", 8).map { p(it, "2025-12-12T18:00:00") } +
                ids("r", 8).flatMap { id -> (1..2).map { p(id, "2026-12-0${it}T12:00:00") } } +
                ids("n", 30).map { p(it, "2026-11-20T09:00:00") } +
                p("future", "2026-12-14T09:00:00")
        val kinds = HistoryMixes.compute(plays, now).map { it.kind }
        assertEquals(listOf(Kind.ONE_YEAR_AGO, Kind.UNDERRATED, Kind.ON_REPEAT, Kind.DISCOVERED), kinds)
        assertTrue(HistoryMixes.compute(plays, now).none { "future" in it.songIds })
    }
}
