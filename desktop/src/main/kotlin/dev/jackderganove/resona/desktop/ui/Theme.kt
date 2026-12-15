package dev.jackderganove.resona.desktop.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import dev.jackderganove.resona.desktop.data.Paths
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/** Dark Resona palette (violet like the default app icon). */
val ResonaDark =
    darkColorScheme(
        primary = Color(0xFFB9A3FF),
        onPrimary = Color(0xFF2A1260),
        primaryContainer = Color(0xFF4A2D8F),
        onPrimaryContainer = Color(0xFFE9DDFF),
        secondary = Color(0xFFCBC2DB),
        background = Color(0xFF16121F),
        onBackground = Color(0xFFE7E0EC),
        surface = Color(0xFF16121F),
        onSurface = Color(0xFFE7E0EC),
        surfaceVariant = Color(0xFF2B2537),
        onSurfaceVariant = Color(0xFFCAC4D0),
        surfaceContainer = Color(0xFF1F1A2A),
        surfaceContainerHigh = Color(0xFF282233),
        surfaceContainerHighest = Color(0xFF332C3F),
        outline = Color(0xFF938F99),
        error = Color(0xFFFFB4AB),
    )

/**
 * Colours of the desktop (optional): Caelestia's current scheme
 * (~/.local/state/caelestia/scheme.json, "colours" with Material names) or a Matugen output
 * (~/.config/resona/colors.json, e.g. from a matugen template; also ~/.cache/matugen/colors.json).
 * Accepts "#rrggbb" or "rrggbb", camelCase or snake_case names, and Matugen's
 * {"colors": {"dark": {...}}} layout.
 */
object SystemColors {
    fun files(): List<File> =
        listOf(
            File(Paths.stateHome, "caelestia/scheme.json"),
            File(Paths.configDir, "colors.json"),
            File(System.getProperty("user.home"), ".cache/matugen/colors.json"),
        )

    fun load(): ColorScheme? = files().firstOrNull { it.isFile }?.let { runCatching { parse(it.readText()) }.getOrNull() }

    fun parse(text: String): ColorScheme? {
        val root = Json.parseToJsonElement(text) as? JsonObject ?: return null
        val map = flatten(root)
        fun c(vararg names: String): Color? =
            names.firstNotNullOfOrNull { n -> map[n.lowercase().replace("_", "")] }?.let(::hex)
        val primary = c("primary") ?: return null
        val base = ResonaDark
        return base.copy(
            primary = primary,
            onPrimary = c("onPrimary") ?: base.onPrimary,
            primaryContainer = c("primaryContainer") ?: base.primaryContainer,
            onPrimaryContainer = c("onPrimaryContainer") ?: base.onPrimaryContainer,
            secondary = c("secondary") ?: base.secondary,
            onSecondary = c("onSecondary") ?: base.onSecondary,
            secondaryContainer = c("secondaryContainer") ?: base.secondaryContainer,
            tertiary = c("tertiary") ?: base.tertiary,
            background = c("background", "surface") ?: base.background,
            onBackground = c("onBackground", "onSurface") ?: base.onBackground,
            surface = c("surface") ?: base.surface,
            onSurface = c("onSurface") ?: base.onSurface,
            surfaceVariant = c("surfaceVariant") ?: base.surfaceVariant,
            onSurfaceVariant = c("onSurfaceVariant") ?: base.onSurfaceVariant,
            surfaceContainer = c("surfaceContainer") ?: base.surfaceContainer,
            surfaceContainerHigh = c("surfaceContainerHigh") ?: base.surfaceContainerHigh,
            surfaceContainerHighest = c("surfaceContainerHighest") ?: base.surfaceContainerHighest,
            outline = c("outline") ?: base.outline,
            error = c("error") ?: base.error,
        )
    }

    /** Collects colour entries; Matugen's "dark" variant wins over "light". */
    private fun flatten(o: JsonObject): Map<String, String> {
        val out = HashMap<String, String>()
        fun walk(obj: JsonObject, darkBranch: Boolean) {
            for ((k, v) in obj) {
                when (v) {
                    is JsonPrimitive -> if (v.isString) {
                        val key = k.lowercase().replace("_", "")
                        if (darkBranch || key !in out) out[key] = v.content
                    }
                    is JsonObject -> if (k != "light") walk(v, darkBranch || k == "dark")
                    else -> Unit
                }
            }
        }
        walk(o, false)
        return out
    }

    private fun hex(s: String): Color? {
        val h = s.trim().removePrefix("#")
        if (h.length != 6 && h.length != 8) return null
        val v = h.toLongOrNull(16) ?: return null
        return if (h.length == 6) Color(0xFF000000 or v) else Color(((v and 0xFF) shl 24) or (v ushr 8))
    }
}

/**
 * [glass]: backgrounds become translucent so a compositor blur (Hyprland `decoration:blur`
 * with a window rule for class "resona") shines through the transparent window.
 */
@Composable
fun ResonaTheme(scheme: ColorScheme = ResonaDark, glass: Boolean = false, content: @Composable () -> Unit) {
    val s =
        if (!glass) {
            scheme
        } else {
            scheme.copy(
                background = scheme.background.copy(alpha = 0.55f),
                surface = scheme.surface.copy(alpha = 0.55f),
                surfaceContainer = scheme.surfaceContainer.copy(alpha = 0.62f),
                surfaceContainerHigh = scheme.surfaceContainerHigh.copy(alpha = 0.7f),
            )
        }
    val extra = dev.jackderganove.resona.desktop.system.DisplayScale.extraDensity
    if (extra == 1f) {
        MaterialTheme(colorScheme = s, content = content)
    } else {
        // Fractional HiDPI (e.g. 1.5): Java only scales by whole numbers, Compose does the rest.
        val d = androidx.compose.ui.platform.LocalDensity.current
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density * extra, d.fontScale),
        ) { MaterialTheme(colorScheme = s, content = content) }
    }
}
