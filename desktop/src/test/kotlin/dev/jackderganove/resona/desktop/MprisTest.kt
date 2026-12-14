package dev.jackderganove.resona.desktop

import dev.jackderganove.resona.desktop.data.Track
import dev.jackderganove.resona.desktop.system.Mpris
import dev.jackderganove.resona.desktop.system.MprisTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Talks to the exported MPRIS object with gdbus (like KDE/GNOME/playerctl would).
 * Runs only inside a session bus, e.g. `dbus-run-session -- ./gradlew :desktop:test`.
 */
class MprisTest {
    private class Fake : MprisTarget {
        var playing = false
        var vol = 70
        var seek = -1.0
        val calls = mutableListOf<String>()
        val track = Track("AAAAAAAA-1_", "Lichtung", "Nebelwald, Velvet Static", "Moos", 200_000, "https://example.invalid/a.jpg")

        override fun snapshot() = MprisTarget.Snapshot(track, playing, 12.5, 200.0, vol, canNext = true, canPrevious = true)

        override fun play() { calls += "play"; playing = true }

        override fun pause() { calls += "pause"; playing = false }

        override fun playPause() { calls += "playPause"; playing = !playing }

        override fun stop() { calls += "stop" }

        override fun next() { calls += "next" }

        override fun previous() { calls += "previous" }

        override fun seekTo(seconds: Double) { seek = seconds }

        override fun setVolume(volume: Int) { vol = volume }

        override fun raise() { calls += "raise" }

        override fun quit() { calls += "quit" }
    }

    private fun gdbus(vararg args: String): String {
        val p = ProcessBuilder(listOf("gdbus", "call", "--session", "--dest", Mpris.BUS_NAME, "--object-path", Mpris.PATH) + args).redirectErrorStream(true).start()
        p.waitFor(10, TimeUnit.SECONDS)
        return p.inputStream.bufferedReader().readText().trim()
    }

    private fun available(): Boolean =
        System.getenv("DBUS_SESSION_BUS_ADDRESS") != null && runCatching { ProcessBuilder("gdbus", "help").start().waitFor() }.isSuccess

    @Test
    fun exposesMetadataAndTakesCommands() {
        assumeTrue("needs a session bus and gdbus", available())
        val fake = Fake()
        val r = Mpris.start(fake)
        assumeTrue("session bus unusable: $r", r is Mpris.Companion.StartResult.Started)
        val mpris = (r as Mpris.Companion.StartResult.Started).mpris
        try {
            val meta = gdbus("--method", "org.freedesktop.DBus.Properties.Get", Mpris.PLAYER_IFACE, "Metadata")
            assertTrue(meta, meta.contains("'xesam:title': <'Lichtung'>"))
            assertTrue(meta, meta.contains("'xesam:artist': <['Nebelwald', 'Velvet Static']>"))
            assertTrue(meta, meta.contains("'mpris:length': <int64 200000000>"))
            assertTrue(meta, meta.contains("/dev/jackderganove/resona/track/AAAAAAAA_1_"))

            val status = gdbus("--method", "org.freedesktop.DBus.Properties.Get", Mpris.PLAYER_IFACE, "PlaybackStatus")
            assertEquals("(<'Paused'>,)", status)
            val identity = gdbus("--method", "org.freedesktop.DBus.Properties.Get", Mpris.ROOT_IFACE, "Identity")
            assertEquals("(<'Resona'>,)", identity)

            gdbus("--method", "${Mpris.PLAYER_IFACE}.PlayPause")
            gdbus("--method", "${Mpris.PLAYER_IFACE}.Next")
            gdbus("--method", "${Mpris.PLAYER_IFACE}.Seek", "10000000")
            assertEquals(listOf("playPause", "next"), fake.calls)
            assertEquals(22.5, fake.seek, 0.001)

            gdbus("--method", "org.freedesktop.DBus.Properties.Set", Mpris.PLAYER_IFACE, "Volume", "<0.25>")
            assertEquals(25, fake.vol)

            val all = gdbus("--method", "org.freedesktop.DBus.Properties.GetAll", Mpris.PLAYER_IFACE)
            assertTrue(all, all.contains("'PlaybackStatus': <'Playing'>"))
            assertTrue(all, all.contains("'CanGoNext': <true>"))
            mpris.update()

            // A second instance finds the name taken and raises the first one.
            val second = Mpris.start(Fake())
            assertEquals(Mpris.Companion.StartResult.AlreadyRunning, second)
            assertTrue(fake.calls.contains("raise"))
        } finally {
            mpris.close()
        }
    }
}
