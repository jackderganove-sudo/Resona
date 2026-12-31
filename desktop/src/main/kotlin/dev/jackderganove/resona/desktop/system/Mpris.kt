@file:Suppress("FunctionName", "ktlint:standard:function-naming")

package dev.jackderganove.resona.desktop.system

import dev.jackderganove.resona.desktop.data.Track
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.Variant

@DBusInterfaceName("org.mpris.MediaPlayer2")
interface MprisRoot : DBusInterface {
    fun Raise()

    fun Quit()
}

@DBusInterfaceName("org.mpris.MediaPlayer2.Player")
interface MprisPlayer : DBusInterface {
    fun Next()

    fun Previous()

    fun Pause()

    fun PlayPause()

    fun Stop()

    fun Play()

    fun Seek(offset: Long)

    fun SetPosition(trackId: DBusPath, position: Long)

    fun OpenUri(uri: String)

    class Seeked(path: String, val position: Long) : DBusSignal(path, position)
}

/** What MPRIS shows and controls; the app implements it on top of PlayerController. */
interface MprisTarget {
    data class Snapshot(
        val track: Track?,
        val playing: Boolean,
        val positionS: Double,
        val durationS: Double,
        val volume: Int,
        val canNext: Boolean,
        val canPrevious: Boolean,
        /** Loading: the position stands still although [playing] is set. */
        val buffering: Boolean = false,
    )

    fun snapshot(): Snapshot

    fun play()

    fun pause()

    fun playPause()

    fun stop()

    fun next()

    fun previous()

    fun seekTo(seconds: Double)

    fun setVolume(volume: Int)

    fun raise()

    fun quit()

    fun openUri(uri: String) {}
}

/**
 * MPRIS 2 on the session bus (org.mpris.MediaPlayer2.resona): media keys, the desktop's
 * media widget (KDE/GNOME), playerctl. Owning the bus name also makes Resona single-instance:
 * a second start finds the name taken, raises the running window and exits.
 */
class Mpris private constructor(
    private val conn: DBusConnection,
    private val target: MprisTarget,
) : MprisRoot,
    MprisPlayer,
    Properties,
    AutoCloseable {
    override fun getObjectPath(): String = PATH

    private var last: Map<String, Variant<*>> = emptyMap()

    // ---- org.mpris.MediaPlayer2 ----
    override fun Raise() = target.raise()

    override fun Quit() = target.quit()

    // ---- org.mpris.MediaPlayer2.Player ----
    override fun Next() = target.next()

    override fun Previous() = target.previous()

    override fun Pause() = target.pause()

    override fun PlayPause() = target.playPause()

    override fun Stop() = target.stop()

    override fun Play() = target.play()

    override fun Seek(offset: Long) {
        val s = target.snapshot()
        target.seekTo((s.positionS + offset / 1_000_000.0).coerceIn(0.0, s.durationS.coerceAtLeast(0.0)))
    }

    override fun SetPosition(trackId: DBusPath, position: Long) {
        val s = target.snapshot()
        if (s.track == null || trackId.path != trackPath(s.track)) return
        val p = position / 1_000_000.0
        if (p < 0 || (s.durationS > 0 && p > s.durationS)) return
        target.seekTo(p)
    }

    override fun OpenUri(uri: String) = target.openUri(uri)

    // ---- org.freedesktop.DBus.Properties ----
    @Suppress("UNCHECKED_CAST")
    override fun <A : Any?> Get(iface: String, prop: String): A = all(iface)[prop] as A

    override fun <A : Any?> Set(iface: String, prop: String, value: A) {
        if (iface == PLAYER_IFACE && prop == "Volume") {
            val v = (value as? Variant<*>)?.value ?: value
            (v as? Double)?.let { target.setVolume((it * 100).toInt()) }
        }
    }

    override fun GetAll(iface: String): Map<String, Variant<*>> = all(iface)

    private fun all(iface: String): Map<String, Variant<*>> =
        when (iface) {
            ROOT_IFACE -> rootProps()
            PLAYER_IFACE -> playerProps(target.snapshot())
            else -> emptyMap()
        }

    private fun rootProps(): Map<String, Variant<*>> =
        mapOf(
            "CanQuit" to Variant(true),
            "CanRaise" to Variant(true),
            "HasTrackList" to Variant(false),
            "Identity" to Variant("Resona"),
            "DesktopEntry" to Variant("resona"),
            "SupportedUriSchemes" to Variant(listOf("file", "https"), "as"),
            "SupportedMimeTypes" to Variant(emptyList<String>(), "as"),
        )

    /** Without Position: it changes constantly and is only read on demand (MPRIS spec). */
    private fun playerProps(s: MprisTarget.Snapshot, withPosition: Boolean = true): Map<String, Variant<*>> =
        buildMap {
            put("PlaybackStatus", Variant(if (s.track == null) "Stopped" else if (s.playing) "Playing" else "Paused"))
            put("Rate", Variant(1.0))
            put("MinimumRate", Variant(1.0))
            put("MaximumRate", Variant(1.0))
            put("Metadata", Variant(metadata(s), "a{sv}"))
            put("Volume", Variant(s.volume / 100.0))
            if (withPosition) put("Position", Variant((s.positionS * 1_000_000).toLong()))
            put("CanGoNext", Variant(s.canNext))
            put("CanGoPrevious", Variant(s.track != null))
            put("CanPlay", Variant(s.track != null))
            put("CanPause", Variant(s.track != null))
            put("CanSeek", Variant(s.track != null && s.durationS > 0))
            put("CanControl", Variant(true))
        }

    private fun metadata(s: MprisTarget.Snapshot): Map<String, Variant<*>> {
        val t = s.track ?: return mapOf("mpris:trackid" to Variant(DBusPath(NO_TRACK)))
        return buildMap {
            put("mpris:trackid", Variant(DBusPath(trackPath(t))))
            val len = if (s.durationS > 0) s.durationS else (t.durationMs ?: 0) / 1000.0
            if (len > 0) put("mpris:length", Variant((len * 1_000_000).toLong()))
            put("xesam:title", Variant(t.title))
            put("xesam:artist", Variant(t.artists.split(", ").filter { it.isNotBlank() }, "as"))
            t.album?.let { put("xesam:album", Variant(it)) }
            t.thumbnail?.let { put("mpris:artUrl", Variant(it)) }
            if (t.source == "youtube") put("xesam:url", Variant(t.playUrl))
        }
    }

    /** Call when the player state changed; sends PropertiesChanged for what differs. */
    fun update() {
        val now = playerProps(target.snapshot(), withPosition = false)
        val changed = now.filter { (k, v) -> last[k]?.let { same(it, v) } != true }
        last = now
        if (changed.isNotEmpty()) runCatching { conn.sendMessage(Properties.PropertiesChanged(PATH, PLAYER_IFACE, changed, emptyList())) }
    }

    /** Call after a seek so widgets re-sync the position. */
    fun seeked(positionS: Double) {
        runCatching { conn.sendMessage(MprisPlayer.Seeked(PATH, (positionS * 1_000_000).toLong())) }
    }

    private fun same(a: Variant<*>, b: Variant<*>): Boolean = a.sig == b.sig && a.value == b.value

    override fun close() {
        runCatching { conn.releaseBusName(BUS_NAME) }
        runCatching { conn.unExportObject(PATH) }
        runCatching { conn.close() }
    }

    companion object {
        const val BUS_NAME = "org.mpris.MediaPlayer2.resona"
        const val PATH = "/org/mpris/MediaPlayer2"
        const val ROOT_IFACE = "org.mpris.MediaPlayer2"
        const val PLAYER_IFACE = "org.mpris.MediaPlayer2.Player"
        private const val NO_TRACK = "/org/mpris/MediaPlayer2/TrackList/NoTrack"

        fun trackPath(t: Track): String = "/dev/jackderganove/resona/track/" + t.id.map { if (it.isLetterOrDigit() && it.code < 128) it else '_' }.joinToString("")

        sealed interface StartResult {
            data class Started(val mpris: Mpris) : StartResult

            /** Another Resona owns the name; it was asked to raise its window. */
            data object AlreadyRunning : StartResult

            /** No session bus (e.g. not a desktop session): run without MPRIS. */
            data class Unavailable(val error: Throwable) : StartResult
        }

        /** Second start with a link/file: hand it to the running instance. */
        fun openUriInRunning(uri: String) {
            runCatching {
                DBusConnectionBuilder.forSessionBus().withShared(false).build().use { c ->
                    c.getRemoteObject(BUS_NAME, PATH, MprisPlayer::class.java).OpenUri(uri)
                }
            }
        }

        fun start(target: MprisTarget): StartResult {
            val conn =
                try {
                    DBusConnectionBuilder.forSessionBus().withShared(false).build()
                } catch (t: Throwable) {
                    return StartResult.Unavailable(t)
                }
            val mpris = Mpris(conn, target)
            try {
                conn.exportObject(PATH, mpris)
                conn.requestBusName(BUS_NAME)
            } catch (t: Throwable) {
                runCatching { conn.unExportObject(PATH) }
                val raised = runCatching { conn.getRemoteObject(BUS_NAME, PATH, MprisRoot::class.java).Raise() }.isSuccess
                runCatching { conn.close() }
                return if (raised) StartResult.AlreadyRunning else StartResult.Unavailable(t)
            }
            return StartResult.Started(mpris)
        }
    }
}
