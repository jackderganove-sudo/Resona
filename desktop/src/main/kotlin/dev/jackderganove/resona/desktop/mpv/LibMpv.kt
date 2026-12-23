package dev.jackderganove.resona.desktop.mpv

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import dev.jackderganove.resona.desktop.system.Platform
import java.io.File

/**
 * Minimal JNA binding to libmpv (client API, mpv/client.h): the system one on Linux, the bundled one on macOS.
 * Only what the desktop player needs: create, options, commands, properties, events.
 */
@Suppress("FunctionName", "ktlint:standard:function-naming")
interface LibMpv : Library {
    fun mpv_create(): Pointer?

    fun mpv_initialize(handle: Pointer): Int

    fun mpv_terminate_destroy(handle: Pointer)

    fun mpv_set_option_string(handle: Pointer, name: String, value: String): Int

    fun mpv_set_property_string(handle: Pointer, name: String, value: String): Int

    fun mpv_get_property_string(handle: Pointer, name: String): Pointer?

    fun mpv_free(data: Pointer)

    fun mpv_command(handle: Pointer, args: Array<String?>): Int

    fun mpv_observe_property(handle: Pointer, replyUserdata: Long, name: String, format: Int): Int

    fun mpv_wait_event(handle: Pointer, timeout: Double): Pointer

    fun mpv_wakeup(handle: Pointer)

    fun mpv_error_string(error: Int): String

    companion object {
        const val FORMAT_NONE = 0
        const val FORMAT_STRING = 1
        const val FORMAT_FLAG = 3
        const val FORMAT_INT64 = 4
        const val FORMAT_DOUBLE = 5

        const val EVENT_NONE = 0
        const val EVENT_SHUTDOWN = 1
        const val EVENT_START_FILE = 6
        const val EVENT_END_FILE = 7
        const val EVENT_FILE_LOADED = 8
        const val EVENT_PLAYBACK_RESTART = 21
        const val EVENT_PROPERTY_CHANGE = 22

        const val END_REASON_EOF = 0
        const val END_REASON_STOP = 2
        const val END_REASON_QUIT = 3
        const val END_REASON_ERROR = 4

        /** Names tried in order: the dev symlink (Arch ships it), then the sonames of mpv 0.35+ and older. */
        private val NAMES: List<String>
            get() =
                if (Platform.isMac) {
                    listOfNotNull(Platform.frameworks, File("/opt/homebrew/lib"), File("/usr/local/lib"))
                        .map { File(it, "libmpv.2.dylib") }.filter { it.isFile }.map { it.path } + "mpv"
                } else {
                    listOf("mpv", "libmpv.so.2", "libmpv.so.1")
                }

        fun load(): LibMpv {
            var last: Throwable? = null
            for (name in NAMES) {
                try {
                    return Native.load(name, LibMpv::class.java)
                } catch (t: UnsatisfiedLinkError) {
                    last = t
                }
            }
            throw MpvMissingException(last)
        }
    }
}

class MpvMissingException(cause: Throwable?) : RuntimeException("libmpv not found", cause)

/** struct mpv_event { mpv_event_id event_id; int error; uint64_t reply_userdata; void *data; } */
@Structure.FieldOrder("eventId", "error", "replyUserdata", "data")
class MpvEvent(p: Pointer) : Structure(p) {
    @JvmField var eventId: Int = 0

    @JvmField var error: Int = 0

    @JvmField var replyUserdata: Long = 0

    @JvmField var data: Pointer? = null

    init {
        read()
    }
}

/** struct mpv_event_property { const char *name; mpv_format format; void *data; } */
@Structure.FieldOrder("name", "format", "data")
class MpvEventProperty(p: Pointer) : Structure(p) {
    @JvmField var name: String? = null

    @JvmField var format: Int = 0

    @JvmField var data: Pointer? = null

    init {
        read()
    }
}

/** struct mpv_event_end_file { int reason; int error; ... } (only the first two fields are read) */
@Structure.FieldOrder("reason", "error")
class MpvEventEndFile(p: Pointer) : Structure(p) {
    @JvmField var reason: Int = 0

    @JvmField var error: Int = 0

    init {
        read()
    }
}

/** setlocale: mpv refuses to start unless LC_NUMERIC is "C". setenv: mpv starts yt-dlp with the native environment. */
@Suppress("FunctionName", "ktlint:standard:function-naming")
interface LibC : Library {
    fun setlocale(category: Int, locale: String): String?

    fun setenv(name: String, value: String, overwrite: Int): Int

    companion object {
        /** The number differs between glibc and macOS. */
        val LC_NUMERIC = if (Platform.isMac) 4 else 1
        val INSTANCE: LibC? = runCatching { Native.load("c", LibC::class.java) }.getOrNull()
    }
}
