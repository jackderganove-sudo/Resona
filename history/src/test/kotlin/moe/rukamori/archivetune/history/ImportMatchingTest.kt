package moe.rukamori.archivetune.history

import moe.rukamori.archivetune.history.ImportMatching.Candidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Same cases as ImportMatchingTests.swift. */
class ImportMatchingTest {
    private val pier = Candidate("vid1", "Midnight Pier", listOf("Velvet Static"), 214)

    @Test
    fun acceptsSameSong() {
        assertTrue(ImportMatching.accepts("Midnight Pier", "Velvet Static", null, pier))
        assertTrue(ImportMatching.accepts("midnight pier (Official Audio)", "VELVET STATIC", 215_000, pier))
        assertTrue(ImportMatching.accepts("Midnight Pier - Remastered 2011", "Velvet Static & Mira Holt", null, pier))
        assertTrue(ImportMatching.accepts("Midnight Pier", "Velvet Static", null, pier.copy(artists = listOf("Mira Holt, Velvet Static"))))
    }

    @Test
    fun rejectsInsteadOfGuessing() {
        assertFalse(ImportMatching.accepts("Midnight Pier", "Nebelwald", null, pier)) // other artist
        assertFalse(ImportMatching.accepts("Midnight Pier 2", "Velvet Static", null, pier)) // other title
        assertFalse(ImportMatching.accepts("Midnight Pier", "Velvet Static", 260_000, pier)) // 46 s longer
        assertFalse(ImportMatching.accepts("Midnight Pier - Live in Bonn", "Velvet Static", null, pier))
        assertFalse(ImportMatching.accepts("", "Velvet Static", null, pier.copy(title = "")))
    }

    @Test
    fun picksFirstAcceptable() {
        val wrong = Candidate("vid0", "Midnight Pier", listOf("Cover Band"), 200)
        assertEquals("vid1", ImportMatching.pick("Midnight Pier", "Velvet Static", null, listOf(wrong, pier))?.id)
        assertNull(ImportMatching.pick("Midnight Pier", "Velvet Static", null, listOf(wrong)))
    }

    @Test
    fun keyGroupsSpellings() {
        assertEquals(ImportMatching.key("Midnight Pier (Remastered)", "Velvet Static"), ImportMatching.key("midnight pier", "Velvet-Static"))
    }

    @Test
    fun dedupesAgainstHistoryAndWithinImport() {
        val existing = mapOf("a" to listOf(1_000_000L, 5_000_000L))
        val planned =
            listOf(
                "a" to 1_100_000L, // 100 s after an own play: duplicate
                "a" to 1_200_000L, // 200 s after: kept
                "a" to 1_210_000L, // 10 s after the kept one: same play twice in the file
                "b" to 1_100_000L, // other song: kept
                "a" to 4_900_000L, // 100 s before an own play: duplicate
            )
        assertEquals(listOf(1, 3), ImportMatching.dedupe(existing, planned))
    }

    @Test
    fun previewNumbers() {
        val p = ImportMatching.Preview(total = 200, matched = 173, duplicates = 20, firstMs = 0, lastMs = 1, unmatched = emptyList())
        assertEquals(87, p.matchPercent)
        assertEquals(153, p.toImport)
    }
}
