package dev.jackderganove.resona.desktop.data

import java.io.File
import java.util.Properties

/** Small key/value settings in ~/.config/resona/settings.properties. */
class Settings(private val file: File = File(Paths.configDir, "settings.properties")) {
    private val props = Properties().apply { if (file.exists()) file.inputStream().use { load(it) } }

    var volume: Int
        get() = props.getProperty("volume")?.toIntOrNull()?.coerceIn(0, 100) ?: 70
        set(v) = put("volume", v.toString())

    var historyEnabled: Boolean
        get() = props.getProperty("historyEnabled")?.toBooleanStrictOrNull() ?: true
        set(v) = put("historyEnabled", v.toString())

    /** Closing the window keeps Resona playing in the tray (only offered when a tray exists). */
    var closeToTray: Boolean
        get() = props.getProperty("closeToTray")?.toBooleanStrictOrNull() ?: false
        set(v) = put("closeToTray", v.toString())

    var miniPlayerOnTop: Boolean
        get() = props.getProperty("miniPlayerOnTop")?.toBooleanStrictOrNull() ?: true
        set(v) = put("miniPlayerOnTop", v.toString())

    @Synchronized
    private fun put(key: String, value: String) {
        if (props.getProperty(key) == value) return
        props.setProperty(key, value)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.outputStream().use { props.store(it, "Resona desktop") }
        tmp.renameTo(file)
    }
}
