/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefusedDownloadStreamsTest {
    private val forgotten = mutableListOf<String>()
    private val blocked = mutableListOf<String>()
    private val refused =
        RefusedDownloadStreams(
            forgetLinks = { forgotten += it },
            blockClient = { id, client, status -> blocked += "$id $client $status" },
        )

    private fun refuse(
        id: String,
        client: String,
        status: Int,
        linkExpired: Boolean,
        fromRuntime: Boolean = false,
        signedIn: Boolean = false,
    ) = refused.onRefused(id, client, status, linkExpired, fromRuntime, signedIn)

    @Test
    fun signedOutTheRuntimeIsBlockedAtOnceButNotTheOwnClientOfTheSameName() {
        assertFalse(refuse("song", "VISIONOS@0.1", 403, linkExpired = false, fromRuntime = true))
        assertEquals(listOf("song YOUTUBEI_RUNTIME 403"), blocked)
        // The app's own visionOS client still has its two tries.
        refuse("song", "VISIONOS@0.1", 403, linkExpired = false)
        assertEquals(1, blocked.size)
        refuse("song", "VISIONOS@0.1", 403, linkExpired = false)
        assertEquals("song VISIONOS@0.1 403", blocked.last())
    }

    @Test
    fun signedInTheRuntimeGetsFreshTokensOnceMore() {
        assertTrue(refuse("song", "WEB_CREATOR@1", 403, linkExpired = false, fromRuntime = true, signedIn = true))
        assertEquals(emptyList<String>(), blocked)
        refuse("song", "WEB_CREATOR@1", 403, linkExpired = false, fromRuntime = true, signedIn = true)
        assertEquals(listOf("song YOUTUBEI_RUNTIME 403"), blocked)
    }

    @Test
    fun everyRefusalForgetsTheLinkAndTheSecondBlocksTheClient() {
        refuse("song", "VISIONOS@0.1", 403, linkExpired = false)
        assertEquals(listOf("song"), forgotten)
        assertEquals(emptyList<String>(), blocked)
        refuse("song", "VISIONOS@0.1", 403, linkExpired = false)
        assertEquals(listOf("song", "song"), forgotten)
        assertEquals(listOf("song VISIONOS@0.1 403"), blocked)
    }

    @Test
    fun clientsAndSongsCountSeparately() {
        refuse("a", "VISIONOS@0.1", 403, linkExpired = false)
        refuse("a", "WEB@2", 403, linkExpired = false)
        refuse("b", "VISIONOS@0.1", 403, linkExpired = false)
        assertEquals(emptyList<String>(), blocked)
    }

    @Test
    fun anExpiredLinkNeverBlocksTheClient() {
        repeat(3) { refuse("song", "VISIONOS@0.1", 403, linkExpired = true) }
        assertEquals(3, forgotten.size)
        assertEquals(emptyList<String>(), blocked)
    }

    @Test
    fun aFinishedDownloadStartsCountingAgain() {
        refuse("song", "VISIONOS@0.1", 403, linkExpired = false)
        refused.onFinished("song")
        refuse("song", "VISIONOS@0.1", 403, linkExpired = false)
        assertEquals(emptyList<String>(), blocked)
    }
}
