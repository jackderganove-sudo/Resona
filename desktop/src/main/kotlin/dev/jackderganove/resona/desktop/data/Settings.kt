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

    /** "auto" or a factor like "1.5" (applied at the next start, see DisplayScale). */
    var scale: String
        get() = props.getProperty("scale") ?: "auto"
        set(v) = put("scale", v)

    /** Selected app icon id (AppIcons). */
    var appIcon: String
        get() = props.getProperty("appIcon") ?: dev.jackderganove.resona.desktop.system.AppIcons.DEFAULT
        set(v) = put("appIcon", v)

    var updateCheck: Boolean
        get() = bool("updateCheck", true)
        set(v) = put("updateCheck", v.toString())

    /** Update version the user dismissed (banner stays hidden until a newer one appears). */
    var dismissedUpdate: String
        get() = props.getProperty("dismissedUpdate").orEmpty()
        set(v) = put("dismissedUpdate", v)

    fun bool(key: String, default: Boolean): Boolean = props.getProperty(key)?.toBooleanStrictOrNull() ?: default

    fun setBool(key: String, v: Boolean) = put(key, v.toString())

    fun string(key: String): String? = props.getProperty(key)

    fun setString(key: String, v: String?) = if (v == null) remove(key) else put(key, v)

    fun double(key: String, default: Double): Double = props.getProperty(key)?.toDoubleOrNull() ?: default

    fun setDouble(key: String, v: Double) = put(key, v.toString())

    fun int(key: String, default: Int): Int = props.getProperty(key)?.toIntOrNull() ?: default

    fun setInt(key: String, v: Int) = put(key, v.toString())

    @Synchronized
    private fun remove(key: String) {
        if (props.remove(key) == null) return
        save()
    }

    @Synchronized
    private fun put(key: String, value: String) {
        if (props.getProperty(key) == value) return
        props.setProperty(key, value)
        save()
    }

    private fun save() {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.outputStream().use { props.store(it, "Resona desktop") }
        tmp.renameTo(file)
    }
}
