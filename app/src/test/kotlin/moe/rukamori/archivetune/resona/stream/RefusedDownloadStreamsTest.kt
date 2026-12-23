/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.stream

import org.junit.Assert.assertEquals
import org.junit.Test

class RefusedDownloadStreamsTest {
    private val forgotten = mutableListOf<String>()
    private val blocked = mutableListOf<String>()
    private val refused =
        RefusedDownloadStreams(
            forgetLinks = { forgotten += it },
            blockClient = { id, client, status -> blocked += "$id $client $status" },
        )

    @Test
    fun everyRefusalForgetsTheLinkAndTheSecondBlocksTheClient() {
        refused.onRefused("song", "VISIONOS@0.1", 403, linkExpired = false)
        assertEquals(listOf("song"), forgotten)
        assertEquals(emptyList<String>(), blocked)
        refused.onRefused("song", "VISIONOS@0.1", 403, linkExpired = false)
        assertEquals(listOf("song", "song"), forgotten)
        assertEquals(listOf("song VISIONOS@0.1 403"), blocked)
    }

    @Test
    fun clientsAndSongsCountSeparately() {
        refused.onRefused("a", "VISIONOS@0.1", 403, linkExpired = false)
        refused.onRefused("a", "WEB@2", 403, linkExpired = false)
        refused.onRefused("b", "VISIONOS@0.1", 403, linkExpired = false)
        assertEquals(emptyList<String>(), blocked)
    }

    @Test
    fun anExpiredLinkNeverBlocksTheClient() {
        repeat(3) { refused.onRefused("song", "VISIONOS@0.1", 403, linkExpired = true) }
        assertEquals(3, forgotten.size)
        assertEquals(emptyList<String>(), blocked)
    }

    @Test
    fun aFinishedDownloadStartsCountingAgain() {
        refused.onRefused("song", "VISIONOS@0.1", 403, linkExpired = false)
        refused.onFinished("song")
        refused.onRefused("song", "VISIONOS@0.1", 403, linkExpired = false)
        assertEquals(emptyList<String>(), blocked)
    }
}
