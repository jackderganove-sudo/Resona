package dev.jackderganove.resona.desktop.system

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import java.io.File

/**
 * Media keys and the "Now Playing" tile of the Control Centre on macOS, the counterpart of [Mpris].
 * The Objective-C side is desktop/native/macos/ResonaNowPlaying.m.
 */
class MacMedia private constructor(private val lib: Lib, private val target: MprisTarget) : AutoCloseable {
    @Suppress("FunctionName", "ktlint:standard:function-naming")
    private interface Lib : Library {
        fun resona_np_start(cb: Command)

        fun resona_np_update(title: String?, artist: String?, album: String?, cover: String?, duration: Double, position: Double, rate: Double)
    }

    private fun interface Command : Callback {
        fun invoke(command: Int, value: Double)
    }

    // Held in a field: JNA callbacks are garbage collected otherwise.
    private val command =
        Command { command, value ->
            when (command) {
                0 -> target.play()
                1 -> target.pause()
                2 -> target.playPause()
                3 -> target.next()
                4 -> target.previous()
                5 -> target.seekTo(value)
                6 -> target.stop()
            }
        }

    init {
        lib.resona_np_start(command)
    }

    fun update() {
        val s = target.snapshot()
        val t = s.track
        lib.resona_np_update(t?.title, t?.artists, t?.album, t?.thumbnail, s.durationS, s.positionS, if (s.playing && !s.buffering) 1.0 else 0.0)
    }

    override fun close() = lib.resona_np_update(null, null, null, null, 0.0, 0.0, 0.0)

    companion object {
        /** null when not on a Mac or not started from the app bundle. */
        fun start(target: MprisTarget): MacMedia? {
            val file = Platform.frameworks?.let { File(it, "libResonaNowPlaying.dylib") }?.takeIf { it.isFile } ?: return null
            return runCatching {
                MacMedia(Native.load(file.path, Lib::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8")), target)
            }.onFailure { System.err.println("Resona: media keys unavailable: $it") }.getOrNull()
        }
    }
}
