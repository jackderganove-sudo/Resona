package dev.jackderganove.resona.desktop.system

import java.util.concurrent.TimeUnit

/**
 * HiDPI for the AWT/Skiko window. Compose Desktop on Linux runs through X11 (on Wayland via
 * XWayland, Skiko has no Wayland backend yet), so the scale has to be given to Java before the
 * toolkit starts: `sun.java2d.uiScale`.
 *
 * Order: setting (if not auto) → RESONA_SCALE → GDK_SCALE/QT_SCALE_FACTOR → Hyprland (only when
 * `xwayland:force_zero_scaling` is on, otherwise Hyprland already scales X11 windows itself and a
 * second factor would make everything twice as big) → 1.
 */
object DisplayScale {
    fun detect(setting: String?, env: (String) -> String? = System::getenv, hyprctl: (List<String>) -> String? = ::run): Double {
        setting?.toDoubleOrNull()?.takeIf { it in 0.5..4.0 }?.let { return it }
        env("RESONA_SCALE")?.toDoubleOrNull()?.takeIf { it in 0.5..4.0 }?.let { return it }
        env("GDK_SCALE")?.toDoubleOrNull()?.takeIf { it in 0.5..4.0 }?.let { return it }
        env("QT_SCALE_FACTOR")?.toDoubleOrNull()?.takeIf { it in 0.5..4.0 }?.let { return it }
        if (!env("HYPRLAND_INSTANCE_SIGNATURE").isNullOrBlank()) {
            val zero = hyprctl(listOf("hyprctl", "getoption", "xwayland:force_zero_scaling", "-j"))
            val on = zero != null && Regex("\"int\"\\s*:\\s*1").containsMatchIn(zero)
            if (on) {
                val monitors = hyprctl(listOf("hyprctl", "monitors", "-j")).orEmpty()
                return hyprlandScale(monitors) ?: 1.0
            }
        }
        return 1.0
    }

    /** Scale of the focused monitor in `hyprctl monitors -j`, else the largest one. */
    fun hyprlandScale(json: String): Double? {
        val blocks = json.split(Regex("\\},\\s*\\{"))
        val parsed =
            blocks.mapNotNull { b ->
                val scale = Regex("\"scale\"\\s*:\\s*([0-9.]+)").find(b)?.groupValues?.get(1)?.toDoubleOrNull() ?: return@mapNotNull null
                val focused = Regex("\"focused\"\\s*:\\s*true").containsMatchIn(b)
                scale to focused
            }
        return (parsed.firstOrNull { it.second } ?: parsed.maxByOrNull { it.first })?.first
    }

    /**
     * Rest of the scale that Java cannot do: on Linux `sun.java2d.uiScale` only takes whole
     * numbers (1.5 is read as 1), so the toolkit gets the whole part and Compose the rest via
     * LocalDensity (see ResonaTheme). 1.5 → toolkit 1 × density 1.5; 2.5 → 2 × 1.25.
     */
    @Volatile var extraDensity: Float = 1f
        private set

    /** Splits [scale] into the whole toolkit factor and the Compose density factor. */
    fun split(scale: Double): Pair<Int, Float> {
        val whole = scale.toInt().coerceAtLeast(1)
        return whole to (scale / whole).toFloat()
    }

    /** Must run before any AWT/Compose class is touched. */
    fun apply(scale: Double) {
        if (Platform.isMac) return // macOS scales windows itself
        if (System.getProperty("sun.java2d.uiScale") != null && System.getenv("RESONA_SCALE") == null) return
        val (whole, extra) = split(scale)
        System.setProperty("sun.java2d.uiScale.enabled", "true")
        System.setProperty("sun.java2d.uiScale", whole.toString())
        extraDensity = extra
    }

    private fun run(cmd: List<String>): String? =
        runCatching {
            val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
            if (!p.waitFor(2, TimeUnit.SECONDS)) {
                p.destroy()
                null
            } else {
                p.inputStream.bufferedReader().readText()
            }
        }.getOrNull()
}
