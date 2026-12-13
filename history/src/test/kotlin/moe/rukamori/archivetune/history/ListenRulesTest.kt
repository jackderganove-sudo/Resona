package moe.rukamori.archivetune.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Same cases as ListenRulesTests.swift. */
class ListenRulesTest {
    @Test
    fun skippedBeforeHalf() {
        assertTrue(ListenRules.isSkipped(40_000, 240_000))
        assertTrue(ListenRules.isSkipped(119_999, 240_000))
        assertFalse(ListenRules.isSkipped(120_000, 240_000))
        assertFalse(ListenRules.isSkipped(240_000, 240_000))
    }

    @Test
    fun longMixesNeedTenMinutes() {
        assertTrue(ListenRules.isSkipped(9 * 60_000L, 2 * 3_600_000L))
        assertFalse(ListenRules.isSkipped(10 * 60_000L, 2 * 3_600_000L))
    }

    @Test
    fun unknownLengthIsNeverSkipped() {
        assertFalse(ListenRules.isSkipped(31_000, null))
        assertFalse(ListenRules.isSkipped(31_000, 0))
    }

    @Test
    fun sourceFromMediaId() {
        assertEquals("youtube", ListenRules.sourceOf("AAAAAAAAAA1"))
        assertEquals("soundcloud", ListenRules.sourceOf("soundcloud:123"))
        assertEquals("mixcloud", ListenRules.sourceOf("mixcloud:/dj/mix/"))
        assertEquals("local", ListenRules.sourceOf("local-abc"))
        assertEquals("local", ListenRules.sourceOf("AAAAAAAAAA1", isLocal = true))
    }
}
