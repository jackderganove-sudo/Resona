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

    /** $XDG_DATA_HOME itself (~/.local/share), for icons and .desktop files of this user. */
    val dataHome: File get() = xdg("XDG_DATA_HOME", ".local/share")

    /** $XDG_STATE_HOME (~/.local/state), where Caelestia keeps its colour scheme. */
    val stateHome: File get() = xdg("XDG_STATE_HOME", ".local/state")

    /** XDG music folder (xdg-user-dirs), fallback ~/Music. Downloads go to <music>/Resona. */
    val musicDir: File by lazy {
        val home = System.getProperty("user.home")
        val cfg = File(xdg("XDG_CONFIG_HOME", ".config"), "user-dirs.dirs")
        val fromCfg =
            runCatching {
                cfg.readLines().firstOrNull { it.startsWith("XDG_MUSIC_DIR=") }
                    ?.substringAfter('=')?.trim('"')?.replace("\$HOME", home)
            }.getOrNull()
        File(fromCfg?.takeIf { it.isNotBlank() } ?: "$home/Music")
    }
}
