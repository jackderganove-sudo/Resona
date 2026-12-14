package dev.jackderganove.resona.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Same vectors as HomeSyncTests.testConcurrentPlaylistMergeVectors on the iPad. */
class SyncConflictVectorTest {
    @Test
    fun mergeVectors() {
        val l = SyncPlaylist("P", "Abendrunde", listOf("S1", "S2", "S3"), 200)
        val r = SyncPlaylist("P", "Abendrunde", listOf("S4", "S1", "S2"), 210)
        val res = SyncMerge.resolvePlaylists(mapOf("P" to l), listOf(r), 100)
        assertEquals(listOf(SyncPlaylist("P", "Abendrunde", listOf("S4", "S1", "S2", "S3"), 211)), res.apply)
        assertEquals(listOf(SyncConflict("playlist", "P", "Abendrunde", "merged")), res.conflicts)
        assertEquals(res.apply, SyncMerge.resolvePlaylists(mapOf("P" to r), listOf(l), 100).apply)
        assertEquals(listOf(r), SyncMerge.resolvePlaylists(mapOf("P" to l), listOf(r), 205).apply)
        val deleted = SyncPlaylist("P", "Abendrunde", listOf("S1"), 220, deleted = true)
        val kept = SyncMerge.resolvePlaylists(mapOf("P" to deleted), listOf(r), 100)
        assertEquals(listOf(SyncPlaylist("P", "Abendrunde", listOf("S4", "S1", "S2"), 221)), kept.apply)
        assertEquals(listOf("kept"), kept.conflicts.map { it.resolution })
        assertEquals(listOf(deleted), SyncMerge.resolvePlaylists(mapOf("P" to l), listOf(deleted), 205).apply)
        val likes = SyncMerge.resolveLikes(mapOf("S" to SyncLike("S", false, 150)), listOf(SyncLike("S", true, 160)), 100)
        assertEquals(1, likes.apply.size)
        assertEquals(listOf("liked"), likes.conflicts.map { it.resolution })
        assertTrue(SyncMerge.resolveLikes(mapOf("S" to SyncLike("S", true, 160)), listOf(SyncLike("S", false, 150)), 100).conflicts.isEmpty())
    }
}
