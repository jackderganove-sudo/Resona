/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.stream

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class StreamWarmUpTest {
    private val asked = mutableListOf<String>()

    @Test
    fun `stops after the first link from the runtime`() =
        runBlocking {
            assertTrue(StreamWarmUp.warmUp(listOf("a", "b"), { asked += it }) { true })
            assertEquals(listOf("a"), asked)
        }

    @Test
    fun `asks for another song when the own clients had to help`() =
        runBlocking {
            assertTrue(StreamWarmUp.warmUp(listOf("a", "b"), { asked += it }) { it == "b" })
            assertEquals(listOf("a", "b"), asked)
        }

    @Test
    fun `a failing song does not end the warm-up`() =
        runBlocking {
            val resolve: suspend (String) -> Unit = {
                asked += it
                throw IOException("offline")
            }
            assertFalse(StreamWarmUp.warmUp(listOf("a", "b"), resolve) { true })
            assertEquals(listOf("a", "b"), asked)
        }

    @Test
    fun `a cancelled warm-up stops at once`() {
        val resolve: suspend (String) -> Unit = {
            asked += it
            throw CancellationException("signed out")
        }
        assertThrows(CancellationException::class.java) {
            runBlocking { StreamWarmUp.warmUp(listOf("a", "b"), resolve) { true } }
        }
        assertEquals(listOf("a"), asked)
    }

    @Test
    fun `only two YouTube songs are used`() {
        val recent = listOf("mixcloud:some/show", "16kDPHTqs3Q", "5BA_WStvmkQ", "FZPOX_prrGg")
        assertEquals(listOf("16kDPHTqs3Q", "5BA_WStvmkQ"), StreamWarmUp.candidates(recent))
    }
}
