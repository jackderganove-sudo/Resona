/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.viewmodels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsPlaybackClockTest {
    private val frameNanos = 16_666_667L

    @Test
    fun smallBackwardJitterNeverMovesLyricsBack() {
        val clock = LyricsPlaybackClock()
        clock.reset(10_000)
        var t = 1_000_000_000L
        var last = clock.update(10_000, t, 1f, true, 200_000)
        // Reported position jumps ahead, then steps back 60 ms (audio clock jitter).
        val reported = listOf(10_016L, 10_033L, 10_100L, 10_040L, 10_060L, 10_080L, 10_100L, 10_120L)
        for (source in reported) {
            t += frameNanos
            val now = clock.update(source, t, 1f, true, 200_000)
            assertTrue("went back from $last to $now", now >= last)
            last = now
        }
    }

    @Test
    fun realSeekBackIsFollowed() {
        val clock = LyricsPlaybackClock()
        clock.reset(60_000)
        var t = 1_000_000_000L
        clock.update(60_000, t, 1f, true, 200_000)
        t += frameNanos
        clock.update(60_016, t, 1f, true, 200_000)
        t += frameNanos
        assertEquals(30_000L, clock.update(30_000, t, 1f, true, 200_000))
    }

    @Test
    fun largeForwardJumpIsFollowed() {
        val clock = LyricsPlaybackClock()
        clock.reset(5_000)
        var t = 1_000_000_000L
        clock.update(5_000, t, 1f, true, 200_000)
        t += frameNanos
        clock.update(5_016, t, 1f, true, 200_000)
        t += frameNanos
        assertEquals(9_000L, clock.update(9_000, t, 1f, true, 200_000))
    }

    @Test
    fun pauseResumeJitterNeverMovesLyricsBack() {
        val clock = LyricsPlaybackClock()
        clock.reset(20_000)
        var t = 1_000_000_000L
        var last = clock.update(20_000, t, 1f, true, 200_000)
        repeat(30) {
            t += frameNanos
            last = clock.update(20_000 + (it + 1) * 16L, t, 1f, true, 200_000)
        }
        // Brief buffering: playing turns false, the player reports a slightly older position.
        assertTrue(clock.sync(last - 40) >= last)
        t += frameNanos
        val paused = clock.update(last - 40, t, 1f, false, 200_000)
        assertTrue("pause went back from $last to $paused", paused >= last)
        t += frameNanos
        val resumed = clock.update(last - 30, t, 1f, true, 200_000)
        assertTrue("resume went back from $last to $resumed", resumed >= last)
    }

    @Test
    fun syncFollowsRealDifference() {
        val clock = LyricsPlaybackClock()
        clock.reset(20_000)
        clock.update(20_000, 1_000_000_000L, 1f, true, 200_000)
        assertEquals(10_000L, clock.sync(10_000))
    }
}
