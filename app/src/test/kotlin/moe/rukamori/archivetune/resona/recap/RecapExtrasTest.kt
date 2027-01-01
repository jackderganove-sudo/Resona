/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.recap

import moe.rukamori.archivetune.recap.RecapDayHourRow
import moe.rukamori.archivetune.recap.RecapEntry
import moe.rukamori.archivetune.recap.RecapEntryKind
import moe.rukamori.archivetune.recap.RecapMonthlyArtistRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class RecapExtrasTest {
    private val now = LocalDateTime.of(2027, 3, 10, 15, 30)
    private val hour = 3_600_000L

    private fun entry(id: String, ms: Long = hour, plays: Long = 1, kind: RecapEntryKind = RecapEntryKind.ARTIST) =
        RecapEntry(id, id, "", null, ms, plays, kind)

    private fun facts(
        vararg hours: RecapDayHourRow,
        plays: Long = 10,
        tracks: Long = 5,
        ranking: List<String> = emptyList(),
        imported: Long = 0,
    ) = RecapPeriodFacts(hours.sumOf { it.milliseconds }, plays, tracks, ranking.size.toLong(), imported, hours.toList(), ranking)

    private fun at(day: String, hourOfDay: Int, ms: Long = hour) = RecapDayHourRow(day, hourOfDay, ms)

    @Test
    fun aRunningYearIsComparedUpToTheSameDay() {
        val periods = RecapPeriods.of(2027, null, now)
        assertTrue(periods.ongoing)
        assertEquals(now, periods.end)
        assertEquals(LocalDateTime.of(2026, 1, 1, 0, 0), periods.previousStart)
        assertEquals(LocalDateTime.of(2026, 3, 10, 15, 30), periods.previousEnd)
    }

    @Test
    fun finishedPeriodsAreComparedInFull() {
        val year = RecapPeriods.of(2026, null, now)
        assertFalse(year.ongoing)
        assertEquals(LocalDateTime.of(2027, 1, 1, 0, 0), year.end)
        assertEquals(LocalDateTime.of(2026, 1, 1, 0, 0), year.previousEnd)
        // February of a leap year against the shorter one before.
        val february = RecapPeriods.of(2024, 2, now)
        assertEquals(LocalDateTime.of(2024, 3, 1, 0, 0), february.end)
        assertEquals(LocalDateTime.of(2023, 3, 1, 0, 0), february.previousEnd)
    }

    @Test
    fun deltasSwitchFromPercentToTimes() {
        assertEquals(RecapDelta.None, RecapDelta.of(5, 0))
        assertEquals(RecapDelta.Same, RecapDelta.of(1_000, 1_001))
        assertEquals(RecapDelta.Percent(50, true), RecapDelta.of(150, 100))
        assertEquals(RecapDelta.Percent(100, false), RecapDelta.of(0, 100))
        assertEquals(RecapDelta.Percent(150, true), RecapDelta.of(250, 100))
        assertEquals(RecapDelta.Times(4), RecapDelta.of(400, 100))
    }

    @Test
    fun comparisonShowsMovesMonthsAndNotes() {
        val comparison =
            RecapComparison.of(
                periods = RecapPeriods.of(2027, null, now),
                month = null,
                now = facts(at("2027-01-02", 10), at("2027-03-01", 10, 2 * hour), ranking = listOf("a", "b", "c")),
                before = facts(at("2026-02-20", 10), ranking = listOf("x", "b", "a"), imported = 2),
                topArtists = listOf(entry("a"), entry("b"), entry("c")),
                firstPlay = LocalDateTime.of(2026, 2, 14, 8, 0),
            )
        assertTrue(comparison.hasPrevious)
        assertEquals(2026, comparison.previousYear)
        assertEquals(listOf(1, 2, 3), comparison.months.map { it.month })
        assertEquals(RecapMonthPair(2, 0L, hour), comparison.months[1])
        assertEquals(listOf(2, 0, null), comparison.artists.map { it.places })
        assertEquals(LocalDate.of(2027, 3, 10), comparison.through)
        assertEquals(LocalDate.of(2026, 2, 14), comparison.historyBegins)
        assertTrue(comparison.estimated)
    }

    @Test
    fun comparisonWithoutAnEarlierYearSaysSo() {
        val comparison =
            RecapComparison.of(
                RecapPeriods.of(2026, null, now),
                null,
                facts(at("2026-05-01", 9)),
                facts(plays = 0, tracks = 0),
                emptyList(),
                LocalDateTime.of(2026, 5, 1, 9, 0),
            )
        assertFalse(comparison.hasPrevious)
        assertNull(comparison.historyBegins)
        assertEquals(12, comparison.months.size)
    }

    @Test
    fun aYearThatJustBeganHasNoMonthBars() {
        val january = LocalDateTime.of(2027, 1, 1, 14, 0)
        val comparison =
            RecapComparison.of(RecapPeriods.of(2027, null, january), null, facts(at("2027-01-01", 9)), facts(at("2026-01-01", 9)), emptyList(), null)
        assertTrue(comparison.months.isEmpty())
    }

    @Test
    fun cardsReachTheirTiers() {
        val song = RecapCardKind.SONG
        assertNull(RecapCard(song, 4).tier)
        assertEquals(1L, RecapCard(song, 4).missing)
        assertEquals(RecapCardTier.BRONZE, RecapCard(song, 5).tier)
        assertEquals(RecapCardTier.GOLD, RecapCard(song, 149).tier)
        assertEquals(RecapCardTier.HOLO, RecapCard(song, 150).tier)
        assertNull(RecapCard(song, 150).nextTier)
        assertNull(RecapCard(RecapCardKind.DISCOVERY, 500, countable = false).tier)
        assertTrue(RecapCardKind.entries.all { it.goals.size == 4 && it.goals == it.goals.sorted() })
    }

    @Test
    fun cardsReadTheListeningOfTheYear() {
        val facts =
            facts(
                at("2026-04-30", 23, hour),
                at("2026-05-01", 2, hour),
                at("2026-05-01", 6, 3 * hour),
                at("2026-05-02", 12, hour),
                at("2026-05-04", 0, hour),
                tracks = 60,
            )
        val cards = RecapCards.of(facts, null, null, null, null, null, newArtists = null).associateBy { it.kind }
        assertEquals(RecapCardKind.entries.size, cards.size)
        assertEquals(3L, cards.getValue(RecapCardKind.STREAK).value)
        assertEquals(4 * hour, cards.getValue(RecapCardKind.MARATHON).value)
        assertEquals(LocalDate.of(2026, 5, 1), cards.getValue(RecapCardKind.MARATHON).day)
        assertEquals(2 * hour, cards.getValue(RecapCardKind.NIGHT).value)
        assertEquals(3 * hour, cards.getValue(RecapCardKind.MORNING).value)
        assertEquals(RecapCardTier.BRONZE, cards.getValue(RecapCardKind.VARIETY).tier)
        assertNull(cards.getValue(RecapCardKind.ARTIST).tier)
        assertFalse(cards.getValue(RecapCardKind.DISCOVERY).countable)
    }

    @Test
    fun theLoyalArtistIsHeardInTheMostMonths() {
        fun row(month: Int, id: String, ms: Long) = RecapMonthlyArtistRow(month, id, id, null, ms, 1)
        val rows = listOf(row(1, "loud", 900), row(2, "loud", 900), row(1, "true", 10), row(2, "true", 10), row(3, "true", 10))
        val (artist, months) = RecapCards.loyal(rows)!!
        assertEquals("true", artist.id)
        assertEquals(3, months)
        assertNull(RecapCards.loyal(emptyList()))
    }

    @Test
    fun theReceiptAddsUp() {
        val songs = listOf(entry("s1", 2 * hour, 30, RecapEntryKind.SONG), entry("s2", hour, 10, RecapEntryKind.SONG))
        val receipt =
            RecapReceipt.of(2026, null, facts(at("2026-01-01", 1, hour), at("2026-01-02", 12, 4 * hour), plays = 1_234, tracks = 50), songs, "a", now)
        assertEquals(receipt.plays, receipt.otherPlays + songs.sumOf { it.plays })
        assertEquals(receipt.milliseconds, receipt.otherMilliseconds + songs.sumOf { it.milliseconds })
        assertEquals(48L, receipt.otherTracks)
        assertEquals(hour, receipt.nightMilliseconds)
        assertEquals("202600001234", receipt.number)
    }

    @Test
    fun pricesAreHoursAndMinutes() {
        assertEquals("0:07", RecapReceipt.price(7 * 60_000L + 59_000L))
        assertEquals("412:30", RecapReceipt.price(412 * hour + 30 * 60_000L))
    }
}
