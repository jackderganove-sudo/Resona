package dev.jackderganove.resona.desktop

import moe.rukamori.archivetune.history.HistoryMixes
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.Locale

class StringsTest {
    private val de = Strings(Locale.GERMANY)
    private val en = Strings(Locale.UK)

    @Test
    fun mixTitlesMatchAndroid() {
        val m = HistoryMixes.Mix(HistoryMixes.Kind.ON_REPEAT, emptyList())
        assertEquals("Deine Dauerbrenner", de.mixTitle(m))
        assertEquals("On repeat", en.mixTitle(m))
    }

    @Test
    fun thisTimeSubtitle() {
        val m = HistoryMixes.Mix(HistoryMixes.Kind.THIS_TIME, emptyList(), weekday = DayOfWeek.SUNDAY, dayPart = HistoryMixes.DayPart.EVENING)
        assertEquals("Typisch für Sonntagabend", de.mixSubtitle(m))
        assertEquals("Typical for Sunday evening", en.mixSubtitle(m))
    }

    @Test
    fun playlistName() {
        val m = HistoryMixes.Mix(HistoryMixes.Kind.ONE_YEAR_AGO, emptyList())
        assertEquals("Vor einem Jahr · 14.12.2026", de.mixPlaylistName(m, LocalDate.of(2026, 12, 14)))
    }
}
