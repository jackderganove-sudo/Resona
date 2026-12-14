package dev.jackderganove.resona.desktop

import dev.jackderganove.resona.desktop.audio.EqSetting
import dev.jackderganove.resona.desktop.audio.EqStore
import dev.jackderganove.resona.desktop.audio.Tempo
import dev.jackderganove.resona.desktop.data.Database
import dev.jackderganove.resona.desktop.data.Settings
import dev.jackderganove.resona.desktop.mpv.MpvPlayer
import dev.jackderganove.resona.desktop.player.PlayerController
import dev.jackderganove.resona.desktop.player.UriTracks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.Executors

/**
 * Real libmpv (null audio output): crossfade over two decks, EQ + tempo filter chain accepted,
 * sleep timer "end of song". Skipped without libmpv.
 */
class CrossfadeTest {
    private fun wav(seconds: Int) =
        MpvPlayerTest::class.java.getDeclaredMethod("sineWav", Int::class.java).apply { isAccessible = true }.invoke(MpvPlayerTest(), seconds) as java.io.File

    private fun waitFor(ms: Long, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (cond()) return true
            Thread.sleep(100)
        }
        return cond()
    }

    @Test
    fun crossfadesIntoNextSongBeforeTheEnd() {
        assumeTrue("libmpv not installed", runCatching { MpvPlayer(object : MpvPlayer.Listener {}, listOf("ao" to "null")).close() }.isSuccess)
        val dir = Files.createTempDirectory("cf").toFile()
        val exec = Executors.newSingleThreadExecutor()
        val scope = CoroutineScope(SupervisorJob() + exec.asCoroutineDispatcher())
        val db = Database(java.io.File(dir, "t.db"))
        val settings = Settings(java.io.File(dir, "s.properties"))
        val player = PlayerController(db, scope, "test", settings, EqStore(java.io.File(dir, "eq.json")), listOf("ao" to "null", "ytdl" to "no"))
        val recorded = java.util.concurrent.atomic.AtomicInteger()
        player.onHistoryChanged = { recorded.incrementAndGet() }
        try {
            val a = UriTracks.fromArgument(wav(14).path)!!
            val b = UriTracks.fromArgument(wav(14).path)!!
            exec.submit {
                player.setCrossfade(3)
                player.setEq(EqSetting(enabled = true, bandsDb = listOf(4.0) + List(9) { 0.0 }))
                player.setTempo(Tempo(1.0, 1.0))
                player.play(listOf(a, b))
            }.get()
            val ok = waitFor(10_000) { player.state.value.playing && player.state.value.positionS > 0.2 }
            assertTrue("first plays", ok)
            // Crossfade starts 3 s before the end (~11 s): the queue moves on while A still has time left.
            assertTrue("moved to B by crossfade", waitFor(16_000) { player.state.value.queue.index == 1 })
            val movedAt = player.state.value
            assertTrue("B starts from the beginning (${movedAt.positionS})", movedAt.positionS < 4.0)
            assertNull(player.state.value.error)
            assertTrue("B playing", waitFor(5_000) { player.state.value.playing })
            // A (11 s played, below the 30 s threshold) was recorded exactly once, as a skip.
            assertTrue(waitFor(3_000) { recorded.get() == 1 })
            assertEquals(0, db.recentHistory().size)
            // Sleep timer at the end of B: playback stops, no further song.
            exec.submit { player.setSleep(0, endOfTrack = true) }.get()
            assertTrue("stopped after B", waitFor(20_000) { !player.state.value.playing && player.state.value.sleep == null })
        } finally {
            exec.submit { player.shutdown() }.get()
            scope.cancel()
            exec.shutdown()
            db.close()
            dir.deleteRecursively()
        }
    }
}
