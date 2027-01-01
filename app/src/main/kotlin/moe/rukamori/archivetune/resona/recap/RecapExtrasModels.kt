/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.recap

import androidx.compose.runtime.Immutable
import moe.rukamori.archivetune.recap.RecapDayHourRow
import moe.rukamori.archivetune.recap.RecapEntry
import moe.rukamori.archivetune.recap.RecapMonthlyArtistRow
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.roundToInt

/** A recap period and the same stretch one year earlier. */
data class RecapPeriods(
    val start: LocalDateTime,
    val end: LocalDateTime,
    val previousStart: LocalDateTime,
    val previousEnd: LocalDateTime,
    /** The period is still running, so both years only count up to today's date. */
    val ongoing: Boolean,
) {
    companion object {
        fun of(year: Int, month: Int?, now: LocalDateTime): RecapPeriods {
            val start = LocalDate.of(year, month ?: 1, 1).atStartOfDay()
            val previousStart = start.minusYears(1)
            val fullEnd = if (month == null) start.plusYears(1) else start.plusMonths(1)
            val ongoing = now.isBefore(fullEnd)
            return RecapPeriods(
                start = start,
                end = if (ongoing) now else fullEnd,
                previousStart = previousStart,
                previousEnd =
                    when {
                        ongoing -> now.minusYears(1)
                        month == null -> previousStart.plusYears(1)
                        else -> previousStart.plusMonths(1)
                    },
                ongoing = ongoing,
            )
        }
    }
}

/** What the database knows about one period. */
data class RecapPeriodFacts(
    val milliseconds: Long,
    val plays: Long,
    val tracks: Long,
    val artists: Long,
    val importedPlays: Long,
    val dayHours: List<RecapDayHourRow>,
    /** Artist ids, most heard first. */
    val artistRanking: List<String>,
) {
    val activeDays: Int = dayHours.distinctBy { it.day }.size

    fun monthMilliseconds(month: Int): Long =
        dayHours.sumOf { if (LocalDate.parse(it.day).monthValue == month) it.milliseconds else 0L }

    /** Listening time between two hours of the day, [until] excluded. */
    fun hoursMilliseconds(from: Int, until: Int): Long =
        dayHours.sumOf { if (it.hour in from until until) it.milliseconds else 0L }

    fun busiestDay(): Pair<LocalDate, Long>? =
        dayHours
            .groupBy { it.day }
            .mapValues { (_, rows) -> rows.sumOf { it.milliseconds } }
            .maxByOrNull { it.value }
            ?.let { LocalDate.parse(it.key) to it.value }

    fun longestStreak(): Int {
        var longest = 0
        var streak = 0
        var previous: LocalDate? = null
        dayHours.map { LocalDate.parse(it.day) }.distinct().sorted().forEach { day ->
            streak = if (previous?.plusDays(1) == day) streak + 1 else 1
            longest = maxOf(longest, streak)
            previous = day
        }
        return longest
    }
}

enum class RecapMeasure { TIME, PLAYS, TRACKS, ARTISTS, DAYS }

@Immutable
data class RecapChange(val measure: RecapMeasure, val now: Long, val before: Long)

@Immutable
data class RecapArtistMove(val entry: RecapEntry, val rank: Int, val previousRank: Int?) {
    /** Places won (positive) or lost (negative), null for artists not heard the year before. */
    val places: Int? = previousRank?.minus(rank)
}

@Immutable
data class RecapMonthPair(val month: Int, val now: Long, val before: Long)

@Immutable
data class RecapComparison(
    val previousYear: Int,
    val changes: List<RecapChange>,
    /** Empty for a single month and for a year that has only just begun. */
    val months: List<RecapMonthPair>,
    val artists: List<RecapArtistMove>,
    /** Set when only the time up to this date counts in both years. */
    val through: LocalDate?,
    /** Set when the history begins within the earlier period, so that one is incomplete. */
    val historyBegins: LocalDate?,
    /** Imported plays have no exact listening time. */
    val estimated: Boolean,
) {
    val hasPrevious: Boolean get() = changes.first().before > 0L

    companion object {
        fun of(
            periods: RecapPeriods,
            month: Int?,
            now: RecapPeriodFacts,
            before: RecapPeriodFacts,
            topArtists: List<RecapEntry>,
            firstPlay: LocalDateTime?,
        ): RecapComparison {
            val lastMonth = periods.end.minusNanos(1).monthValue
            return RecapComparison(
                previousYear = periods.previousStart.year,
                changes =
                    listOf(
                        RecapChange(RecapMeasure.TIME, now.milliseconds, before.milliseconds),
                        RecapChange(RecapMeasure.PLAYS, now.plays, before.plays),
                        RecapChange(RecapMeasure.TRACKS, now.tracks, before.tracks),
                        RecapChange(RecapMeasure.ARTISTS, now.artists, before.artists),
                        RecapChange(RecapMeasure.DAYS, now.activeDays.toLong(), before.activeDays.toLong()),
                    ),
                months =
                    if (month != null || lastMonth < 2) {
                        emptyList()
                    } else {
                        (1..lastMonth).map { RecapMonthPair(it, now.monthMilliseconds(it), before.monthMilliseconds(it)) }
                    },
                artists =
                    topArtists.mapIndexed { index, entry ->
                        RecapArtistMove(entry, index + 1, before.artistRanking.indexOf(entry.id).takeIf { it >= 0 }?.plus(1))
                    },
                through = periods.end.toLocalDate().takeIf { periods.ongoing },
                historyBegins =
                    firstPlay?.toLocalDate()?.takeIf {
                        // A first play on the first days of the period is no gap worth a note.
                        it.isAfter(periods.previousStart.toLocalDate().plusDays(6)) && it.isBefore(periods.previousEnd.toLocalDate())
                    },
                estimated = now.importedPlays > 0L || before.importedPlays > 0L,
            )
        }
    }
}

sealed interface RecapDelta {
    data object Same : RecapDelta

    /** [percent] is always positive; [more] gives the direction. */
    data class Percent(val percent: Int, val more: Boolean) : RecapDelta

    /** Used from three times as much on, where percentages stop being readable. */
    data class Times(val factor: Int) : RecapDelta

    /** Nothing to compare with. */
    data object None : RecapDelta

    companion object {
        fun of(now: Long, before: Long): RecapDelta {
            if (before <= 0L) return None
            val ratio = now.toDouble() / before
            if (ratio >= 3.0) return Times(ratio.coerceAtMost(1_000_000.0).roundToInt())
            val percent = ((ratio - 1.0) * 100).roundToInt()
            return if (percent == 0) Same else Percent(kotlin.math.abs(percent), percent > 0)
        }
    }
}

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

/**
 * The trading cards of a year, in album order. [goals] are the values for bronze, silver, gold and holo;
 * times are in milliseconds.
 */
enum class RecapCardKind(val goals: List<Long>, val isTime: Boolean = false) {
    ARTIST(listOf(1 * HOUR, 5 * HOUR, 20 * HOUR, 50 * HOUR), isTime = true),
    SONG(listOf(5, 25, 75, 150)),
    ALBUM(listOf(1 * HOUR, 4 * HOUR, 10 * HOUR, 25 * HOUR), isTime = true),
    TIME(listOf(10 * HOUR, 100 * HOUR, 300 * HOUR, 700 * HOUR), isTime = true),
    MARATHON(listOf(2 * HOUR, 4 * HOUR, 8 * HOUR, 12 * HOUR), isTime = true),
    STREAK(listOf(3, 14, 50, 150)),
    NIGHT(listOf(1 * HOUR, 10 * HOUR, 40 * HOUR, 100 * HOUR), isTime = true),
    MORNING(listOf(1 * HOUR, 10 * HOUR, 40 * HOUR, 100 * HOUR), isTime = true),
    LOOP(listOf(4, 8, 15, 30)),
    LOYAL(listOf(3, 6, 9, 12)),
    DISCOVERY(listOf(10, 50, 150, 400)),
    VARIETY(listOf(50, 250, 750, 2_000)),
}

enum class RecapCardTier { BRONZE, SILVER, GOLD, HOLO }

@Immutable
data class RecapCard(
    val kind: RecapCardKind,
    val value: Long,
    /** The artist, song or album on the card. */
    val entry: RecapEntry? = null,
    val day: LocalDate? = null,
    /** False while the value cannot be known (new artists in the very first year). */
    val countable: Boolean = true,
) {
    private val reached: Int = if (countable) kind.goals.count { value >= it } else 0

    /** Null while the card is not collected yet. */
    val tier: RecapCardTier? = RecapCardTier.entries.getOrNull(reached - 1)
    val nextTier: RecapCardTier? = RecapCardTier.entries.getOrNull(reached)
    val nextGoal: Long? = kind.goals.getOrNull(reached)
    val missing: Long? = nextGoal?.minus(value)?.coerceAtLeast(0L)
}

/** The most played song of a single day. */
data class RecapDayLoop(val entry: RecapEntry, val day: LocalDate, val plays: Long)

object RecapCards {
    fun of(
        facts: RecapPeriodFacts,
        artist: RecapEntry?,
        song: RecapEntry?,
        album: RecapEntry?,
        loop: RecapDayLoop?,
        loyal: Pair<RecapEntry, Int>?,
        newArtists: Long?,
    ): List<RecapCard> {
        val busiest = facts.busiestDay()
        return RecapCardKind.entries.map { kind ->
            when (kind) {
                RecapCardKind.ARTIST -> RecapCard(kind, artist?.milliseconds ?: 0L, artist)
                RecapCardKind.SONG -> RecapCard(kind, song?.plays ?: 0L, song)
                RecapCardKind.ALBUM -> RecapCard(kind, album?.milliseconds ?: 0L, album)
                RecapCardKind.TIME -> RecapCard(kind, facts.milliseconds)
                RecapCardKind.MARATHON -> RecapCard(kind, busiest?.second ?: 0L, day = busiest?.first)
                RecapCardKind.STREAK -> RecapCard(kind, facts.longestStreak().toLong())
                RecapCardKind.NIGHT -> RecapCard(kind, facts.hoursMilliseconds(0, 5))
                RecapCardKind.MORNING -> RecapCard(kind, facts.hoursMilliseconds(5, 9))
                RecapCardKind.LOOP -> RecapCard(kind, loop?.plays ?: 0L, loop?.entry, loop?.day)
                RecapCardKind.LOYAL -> RecapCard(kind, loyal?.second?.toLong() ?: 0L, loyal?.first)
                RecapCardKind.DISCOVERY -> RecapCard(kind, newArtists ?: 0L, countable = newArtists != null)
                RecapCardKind.VARIETY -> RecapCard(kind, facts.tracks)
            }
        }
    }

    /** The artist heard in the most different months; listening time breaks ties. Gives the row and the months. */
    fun loyal(rows: List<RecapMonthlyArtistRow>): Pair<RecapMonthlyArtistRow, Int>? =
        rows
            .groupBy { it.id }
            .values
            .maxWithOrNull(
                compareBy<List<RecapMonthlyArtistRow>> { of -> of.distinctBy { it.month }.size }
                    .thenBy { of -> of.sumOf { it.milliseconds } },
            )?.let { of -> of.first() to of.distinctBy { it.month }.size }
}

@Immutable
data class RecapReceipt(
    val items: List<RecapEntry>,
    val otherPlays: Long,
    val otherMilliseconds: Long,
    val otherTracks: Long,
    val plays: Long,
    val milliseconds: Long,
    val nightMilliseconds: Long,
    val topArtist: String?,
    val printed: LocalDateTime,
    val estimated: Boolean,
    /** Digits under the barcode, the same for the same period and listening. */
    val number: String,
) {
    companion object {
        fun of(year: Int, month: Int?, facts: RecapPeriodFacts, songs: List<RecapEntry>, topArtist: String?, printed: LocalDateTime) =
            RecapReceipt(
                items = songs,
                otherPlays = (facts.plays - songs.sumOf { it.plays }).coerceAtLeast(0L),
                otherMilliseconds = (facts.milliseconds - songs.sumOf { it.milliseconds }).coerceAtLeast(0L),
                otherTracks = (facts.tracks - songs.size).coerceAtLeast(0L),
                plays = facts.plays,
                milliseconds = facts.milliseconds,
                nightMilliseconds = facts.hoursMilliseconds(0, 5),
                topArtist = topArtist,
                printed = printed,
                estimated = facts.importedPlays > 0L,
                number =
                    year.toString() + (month ?: 0).toString().padStart(2, '0') +
                        (facts.plays % 1_000_000).toString().padStart(6, '0'),
            )

        /** Listening time as the price: hours and minutes, "0:07" or "412:30". */
        fun price(milliseconds: Long): String {
            val minutes = milliseconds / MINUTE
            return "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}"
        }
    }
}

@Immutable
data class RecapExtras(
    val year: Int,
    val month: Int?,
    val comparison: RecapComparison?,
    val cards: List<RecapCard>,
    val receipt: RecapReceipt?,
)
