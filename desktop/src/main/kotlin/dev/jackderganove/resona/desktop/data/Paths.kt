package dev.jackderganove.resona.desktop.data

import java.io.File

/** XDG base directories (~/.local/share/resona, ~/.config/resona). */
object Paths {
    private fun xdg(env: String, fallback: String): File {
        val v = System.getenv(env)?.takeIf { it.isNotBlank() }
        return File(v ?: (System.getProperty("user.home") + "/" + fallback))
    }

    val dataDir: File by lazy { File(xdg("XDG_DATA_HOME", ".local/share"), "resona").apply { mkdirs() } }
    val configDir: File by lazy { File(xdg("XDG_CONFIG_HOME", ".config"), "resona").apply { mkdirs() } }
    val cacheDir: File by lazy { File(xdg("XDG_CACHE_HOME", ".cache"), "resona").apply { mkdirs() } }
    val database: File get() = File(dataDir, "resona.db")
}
