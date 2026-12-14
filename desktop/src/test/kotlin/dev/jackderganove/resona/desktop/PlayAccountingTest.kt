package dev.jackderganove.resona.desktop

import dev.jackderganove.resona.desktop.player.PlayAccounting
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayAccountingTest {
    private fun play(a: PlayAccounting, from: Double, to: Double, step: Double = 0.25) {
        var p = from
        a.onPosition(p, true)
        while (p < to) {
            p += step
            a.onPosition(p, true)
        }
    }

    @Test
    fun fullPlayIsEventNotSkipped() {
        val a = PlayAccounting()
        play(a, 0.0, 200.0)
        val r = a.finish(200_000)
        assertEquals(PlayAccounting.Result.Event(200_000, false), r)
    }

    @Test
    fun belowThresholdIsSkip() {
        val a = PlayAccounting()
        play(a, 0.0, 10.0)
        assertEquals(PlayAccounting.Result.Skip(10_000), a.finish(180_000))
    }

    @Test
    fun underOneSecondIsNothing() {
        val a = PlayAccounting()
        play(a, 0.0, 0.5)
        assertEquals(PlayAccounting.Result.Nothing, a.finish(180_000))
    }

    @Test
    fun endedBeforeHalfIsSkippedEvent() {
        val a = PlayAccounting()
        play(a, 0.0, 60.0)
        assertEquals(PlayAccounting.Result.Event(60_000, true), a.finish(200_000))
    }

    @Test
    fun seeksAndPausesAreNotCounted() {
        val a = PlayAccounting()
        play(a, 0.0, 40.0)
        a.onSeek(150.0)
        a.onPosition(150.0, true)
        a.onPosition(151.0, false) // paused: not counted
        a.onPosition(152.0, true)
        a.onPosition(152.5, true)
        a.onPosition(190.0, true) // jump without onSeek (> 2 s): ignored
        assertEquals(41_500, a.playedMs)
    }

    @Test
    fun playedIsCappedAtDuration() {
        val a = PlayAccounting()
        play(a, 0.0, 100.0)
        assertEquals(PlayAccounting.Result.Event(90_000, false), a.finish(90_000))
    }
}
