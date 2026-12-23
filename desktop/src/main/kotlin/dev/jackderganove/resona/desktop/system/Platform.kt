package dev.jackderganove.resona.desktop.system

import dev.jackderganove.resona.desktop.data.Paths
import java.io.File

/**
 * What differs between Linux and macOS. On Linux mpv, yt-dlp and ffmpeg come from the system; the
 * Mac app brings them along (desktop/packaging/mac/), because a Mac has no package manager by default.
 */
object Platform {
    val isMac: Boolean = System.getProperty("os.name").orEmpty().startsWith("Mac")

    /** Resona.app/Contents, or null when not started from an app bundle (tests, `gradlew run`). */
    private val bundle: File? by lazy {
        if (!isMac) return@lazy null
        System.getProperty("jpackage.app-path")?.let { File(it).parentFile?.parentFile }?.takeIf { File(it, "Info.plist").isFile }
    }

    /** Bundled libraries (libmpv, Now Playing bridge). */
    val frameworks: File? get() = bundle?.let { File(it, "Frameworks") }

    /**
     * Folders with command line tools on the Mac. Apps started from the Finder only get a minimal
     * PATH. The user's own folder comes first, so a newer yt-dlp can be dropped in there without
     * waiting for a Resona release; Homebrew is only the fallback.
     */
    private val macToolDirs: List<File> by lazy {
        listOfNotNull(
            File(Paths.dataDir, "tools"),
            bundle?.let { File(it, "Resources/tools") },
            File("/opt/homebrew/bin"),
            File("/usr/local/bin"),
        )
    }

    /** PATH for child processes (null = leave it alone). */
    val toolPath: String? by lazy {
        if (!isMac) null else (macToolDirs.map { it.path } + System.getenv("PATH").orEmpty().split(':')).filter { it.isNotBlank() }.distinct().joinToString(":")
    }

    /** Full path of [name], or null if it is not installed. */
    fun findTool(name: String): String? =
        (toolPath ?: System.getenv("PATH").orEmpty()).split(':').filter { it.isNotBlank() }
            .map { File(it, name) }.firstOrNull { it.isFile && it.canExecute() }?.path

    /** ProcessBuilder that finds the bundled tools (yt-dlp itself looks for ffmpeg and deno in PATH). */
    fun process(cmd: List<String>): ProcessBuilder {
        val path = toolPath ?: return ProcessBuilder(cmd)
        return ProcessBuilder(listOf(findTool(cmd.first()) ?: cmd.first()) + cmd.drop(1)).also { it.environment()["PATH"] = path }
    }
}
