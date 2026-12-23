package dev.jackderganove.resona.desktop.mpv

import com.sun.jna.Pointer
import dev.jackderganove.resona.desktop.system.Platform
import java.util.Locale

/**
 * Audio-only mpv instance. YouTube links are resolved by mpv's yt-dlp hook (`ytdl=yes`),
 * so Linux needs `mpv` and `yt-dlp` installed (see docs/desktop.md); the Mac app contains both.
 * Events are delivered on a dedicated thread to [listener].
 */
class MpvPlayer(
    private val listener: Listener,
    extraOptions: List<Pair<String, String>> = emptyList(),
) : AutoCloseable {
    interface Listener {
        fun onPosition(seconds: Double) {}

        fun onDuration(seconds: Double) {}

        fun onPause(paused: Boolean) {}

        fun onBuffering(buffering: Boolean) {}

        /** true while no file is loaded (idle-active). */
        fun onIdle(idle: Boolean) {}

        fun onFileLoaded() {}

        /** [reason] is one of LibMpv.END_REASON_*, [error] an mpv error code (0 = none). */
        fun onEndFile(reason: Int, error: Int) {}
    }

    private val mpv: LibMpv = LibMpv.load()
    private val handle: Pointer
    private val thread: Thread

    @Volatile private var closed = false

    init {
        LibC.INSTANCE?.setlocale(LibC.LC_NUMERIC, "C")
        Platform.toolPath?.let { LibC.INSTANCE?.setenv("PATH", it, 1) }
        handle = mpv.mpv_create() ?: throw IllegalStateException("mpv_create failed")
        for ((k, v) in OPTIONS + macOptions() + extraOptions) mpv.mpv_set_option_string(handle, k, v)
        val rc = mpv.mpv_initialize(handle)
        check(rc >= 0) { "mpv_initialize failed: ${mpv.mpv_error_string(rc)}" }
        mpv.mpv_observe_property(handle, ID_TIME, "time-pos", LibMpv.FORMAT_DOUBLE)
        mpv.mpv_observe_property(handle, ID_DURATION, "duration", LibMpv.FORMAT_DOUBLE)
        mpv.mpv_observe_property(handle, ID_PAUSE, "pause", LibMpv.FORMAT_FLAG)
        mpv.mpv_observe_property(handle, ID_CACHE, "paused-for-cache", LibMpv.FORMAT_FLAG)
        mpv.mpv_observe_property(handle, ID_IDLE, "idle-active", LibMpv.FORMAT_FLAG)
        thread = Thread(::loop, "mpv-events").apply {
            isDaemon = true
            start()
        }
    }

    fun load(url: String) = command("loadfile", url, "replace")

    fun stop() = command("stop")

    fun seek(seconds: Double) = command("seek", String.format(Locale.ROOT, "%.3f", seconds), "absolute")

    fun setPaused(paused: Boolean) = setProperty("pause", if (paused) "yes" else "no")

    /** 0..100 */
    fun setVolume(volume: Int) = setProperty("volume", volume.coerceIn(0, 100).toString())

    fun setProperty(name: String, value: String): Int = if (closed) -1 else mpv.mpv_set_property_string(handle, name, value)

    fun getProperty(name: String): String? {
        if (closed) return null
        val p = mpv.mpv_get_property_string(handle, name) ?: return null
        return try {
            p.getString(0, "UTF-8")
        } finally {
            mpv.mpv_free(p)
        }
    }

    fun command(vararg args: String): Int = if (closed) -1 else mpv.mpv_command(handle, arrayOf(*args, null))

    private fun loop() {
        while (!closed) {
            val ev = MpvEvent(mpv.mpv_wait_event(handle, -1.0))
            when (ev.eventId) {
                LibMpv.EVENT_SHUTDOWN -> return
                LibMpv.EVENT_FILE_LOADED -> listener.onFileLoaded()
                LibMpv.EVENT_END_FILE -> ev.data?.let { val e = MpvEventEndFile(it); listener.onEndFile(e.reason, e.error) }
                LibMpv.EVENT_PROPERTY_CHANGE -> ev.data?.let { handleProperty(ev.replyUserdata, MpvEventProperty(it)) }
            }
        }
    }

    private fun handleProperty(id: Long, prop: MpvEventProperty) {
        val data = prop.data
        when (id) {
            ID_TIME -> listener.onPosition(if (prop.format == LibMpv.FORMAT_DOUBLE && data != null) data.getDouble(0) else 0.0)
            ID_DURATION -> listener.onDuration(if (prop.format == LibMpv.FORMAT_DOUBLE && data != null) data.getDouble(0) else 0.0)
            ID_PAUSE -> if (data != null) listener.onPause(data.getInt(0) != 0)
            ID_CACHE -> listener.onBuffering(data != null && data.getInt(0) != 0)
            ID_IDLE -> if (data != null) listener.onIdle(data.getInt(0) != 0)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        mpv.mpv_wakeup(handle)
        thread.join(2_000)
        mpv.mpv_terminate_destroy(handle)
    }

    companion object {
        private const val ID_TIME = 1L
        private const val ID_DURATION = 2L
        private const val ID_PAUSE = 3L
        private const val ID_CACHE = 4L
        private const val ID_IDLE = 5L

        private fun macOptions(): List<Pair<String, String>> =
            if (!Platform.isMac) emptyList() else listOfNotNull(Platform.findTool("yt-dlp")?.let { "script-opts" to "ytdl_hook-ytdl_path=$it" })

        val OPTIONS =
            listOf(
                "vid" to "no",
                "video" to "no",
                "audio-display" to "no",
                "terminal" to "no",
                "idle" to "yes",
                "input-default-bindings" to "no",
                "input-vo-keyboard" to "no",
                "osc" to "no",
                "ytdl" to "yes",
                "ytdl-format" to "bestaudio/best",
                "cache" to "yes",
                "demuxer-max-bytes" to "64MiB",
                "audio-client-name" to "Resona",
                "title" to "Resona",
            )
    }
}
