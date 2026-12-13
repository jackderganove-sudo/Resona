package moe.rukamori.archivetune.history

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/**
 * Round 18 point 2: offline mixes from the listening history, without AI, network or keys
 * (idea from Namida, research round 14 no. 6). Twin of HistoryMixes.swift: same rules,
 * same order, same test cases. Times are local wall-clock times.
 *
 * Signals per song: a non-skipped play counts +1, a skipped play (event marked skipped or
 * a play below the history threshold) counts −1. Songs whose score in the mix window is
 * not above 0 never appear. Ties: score, then latest play, then song ID.
 */
object HistoryMixes {
    /** Below this many counted plays in total, the whole section stays hidden. */
    const val MIN_TOTAL_PLAYS = 50

    /** History must cover at least this many days. */
    const val MIN_HISTORY_DAYS = 7

    /** A mix with fewer songs is hidden. */
    const val MIN_SONGS = 8

    const val MAX_SONGS = 30

    enum class Kind { ONE_YEAR_AGO, THIS_TIME, UNDERRATED, LONG_TIME, ON_REPEAT, DISCOVERED }

    enum class DayPart { MORNING, MIDDAY, AFTERNOON, EVENING, NIGHT }

    data class Play(
        val songId: String,
        val time: LocalDateTime,
        val playedMs: Long,
        val durationMs: Long?,
        val skipped: Boolean,
    )

    data class Mix(
        val kind: Kind,
        val songIds: List<String>,
        /** ONE_YEAR_AGO: the day one year ago. */
        val date: LocalDate? = null,
        /** THIS_TIME: weekday and part of the day. */
        val weekday: DayOfWeek? = null,
        val dayPart: DayPart? = null,
        /** DISCOVERED: the month. */
        val month: YearMonth? = null,
    )

    fun dayPart(hour: Int): DayPart =
        when (hour) {
            in 5..10 -> DayPart.MORNING
            in 11..13 -> DayPart.MIDDAY
            in 14..17 -> DayPart.AFTERNOON
            in 18..21 -> DayPart.EVENING
            else -> DayPart.NIGHT
        }

    fun hasEnoughHistory(plays: List<Play>): Boolean {
        val counted = plays.filter { !it.skipped }
        if (counted.size < MIN_TOTAL_PLAYS) return false
        val first = counted.minOf { it.time }
        val last = counted.maxOf { it.time }
        return ChronoUnit.DAYS.between(first.toLocalDate(), last.toLocalDate()) >= MIN_HISTORY_DAYS
    }

    /** All mixes that have enough songs, in the fixed order of [Kind]. */
    fun compute(plays: List<Play>, now: LocalDateTime): List<Mix> {
        val past = plays.filter { !it.time.isAfter(now) }
        if (!hasEnoughHistory(past)) return emptyList()
        return listOfNotNull(
            oneYearAgo(past, now),
            thisTime(past, now),
            underrated(past, now),
            longTime(past, now),
            onRepeat(past, now),
            discovered(past, now),
        )
    }

    private class Agg {
        var score = 0
        var complete = 0
        var skips = 0
        var last: LocalDateTime = LocalDateTime.MIN
        var first: LocalDateTime = LocalDateTime.MAX
    }

    private fun aggregate(plays: List<Play>, weight: (Play) -> Int = { 1 }): Map<String, Agg> {
        val map = HashMap<String, Agg>()
        for (p in plays) {
            val w = weight(p)
            if (w == 0) continue
            val a = map.getOrPut(p.songId) { Agg() }
            if (p.skipped) {
                a.score -= w
                a.skips++
            } else {
                a.score += w
                a.complete++
            }
            if (p.time.isAfter(a.last)) a.last = p.time
            if (p.time.isBefore(a.first)) a.first = p.time
        }
        return map
    }

    private fun ranked(map: Map<String, Agg>, minScore: Int = 1): List<String> =
        map.entries
            .filter { it.value.score >= minScore }
            .sortedWith(
                compareByDescending<Map.Entry<String, Agg>> { it.value.score }
                    .thenByDescending { it.value.last }
                    .thenBy { it.key },
            ).map { it.key }

    private fun mixOrNull(kind: Kind, ids: List<String>, build: (List<String>) -> Mix = { Mix(kind, it) }): Mix? =
        if (ids.size < MIN_SONGS) null else build(ids.take(MAX_SONGS))

    /** "Vor einem Jahr": the same date one year ago, ±3 days. */
    fun oneYearAgo(plays: List<Play>, now: LocalDateTime): Mix? {
        val day = now.toLocalDate().minusYears(1)
        val from = day.minusDays(3)
        val to = day.plusDays(3)
        val window = plays.filter { val d = it.time.toLocalDate(); !d.isBefore(from) && !d.isAfter(to) }
        return mixOrNull(Kind.ONE_YEAR_AGO, ranked(aggregate(window))) { Mix(Kind.ONE_YEAR_AGO, it, date = day) }
    }

    /**
     * "Um diese Uhrzeit": last 90 days, same part of the day as now. Plays on the same
     * weekday count double.
     */
    fun thisTime(plays: List<Play>, now: LocalDateTime): Mix? {
        val part = dayPart(now.hour)
        val since = now.minusDays(90)
        val window = plays.filter { it.time.isAfter(since) && dayPart(it.time.hour) == part }
        val agg = aggregate(window) { if (it.time.dayOfWeek == now.dayOfWeek) 2 else 1 }
        return mixOrNull(Kind.THIS_TIME, ranked(agg)) {
            Mix(Kind.THIS_TIME, it, weekday = now.dayOfWeek, dayPart = part)
        }
    }

    /**
     * "Unterschätzt": songs heard completely (on average ≥ 90 % of their length) but played
     * only 1–3 times and never skipped. Newest first.
     */
    fun underrated(plays: List<Play>, now: LocalDateTime): Mix? {
        val bySong = plays.groupBy { it.songId }
        val ids =
            bySong.mapNotNull { (id, list) ->
                if (list.any { it.skipped }) return@mapNotNull null
                if (list.size !in 1..3) return@mapNotNull null
                val withDuration = list.filter { (it.durationMs ?: 0) > 0 }
                if (withDuration.size != list.size) return@mapNotNull null
                val completion = withDuration.map { minOf(it.playedMs.toDouble() / it.durationMs!!, 1.0) }.average()
                if (completion < 0.9) return@mapNotNull null
                Triple(id, list.maxOf { it.time }, list.size)
            }.sortedWith(
                compareByDescending<Triple<String, LocalDateTime, Int>> { it.second }.thenBy { it.first },
            ).map { it.first }
        return mixOrNull(Kind.UNDERRATED, ids)
    }

    /** "Lange nicht gehört": all-time score ≥ 5, nothing heard for more than 60 days. */
    fun longTime(plays: List<Play>, now: LocalDateTime): Mix? {
        val cutoff = now.minusDays(60)
        val agg = aggregate(plays).filter { it.value.last.isBefore(cutoff) }
        return mixOrNull(Kind.LONG_TIME, ranked(agg, minScore = 5))
    }

    /** "Deine Dauerbrenner": score ≥ 2 within the last 30 days. */
    fun onRepeat(plays: List<Play>, now: LocalDateTime): Mix? {
        val since = now.minusDays(30)
        return mixOrNull(Kind.ON_REPEAT, ranked(aggregate(plays.filter { it.time.isAfter(since) }), minScore = 2))
    }

    /**
     * "Entdeckt im <Monat>": songs first heard (not skipped) in the last full month, with a
     * positive score since. If that month has too few, up to two months further back.
     */
    fun discovered(plays: List<Play>, now: LocalDateTime): Mix? {
        val firstHeard = HashMap<String, LocalDateTime>()
        for (p in plays) {
            if (p.skipped) continue
            val f = firstHeard[p.songId]
            if (f == null || p.time.isBefore(f)) firstHeard[p.songId] = p.time
        }
        val agg = aggregate(plays)
        val current = YearMonth.from(now)
        for (back in 1L..3L) {
            val month = current.minusMonths(back)
            val ids = firstHeard.filter { YearMonth.from(it.value) == month }.keys
            val subset = agg.filterKeys { it in ids }
            val mix = mixOrNull(Kind.DISCOVERED, ranked(subset)) { Mix(Kind.DISCOVERED, it, month = month) }
            if (mix != null) return mix
        }
        return null
    }
}
