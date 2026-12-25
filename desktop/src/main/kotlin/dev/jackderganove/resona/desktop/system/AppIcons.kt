package dev.jackderganove.resona.desktop.system

import dev.jackderganove.resona.desktop.data.Paths
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jetbrains.skia.Color
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import org.jetbrains.skia.svg.SVGDOM
import java.io.File

/**
 * The selectable Resona app icons (same set as iPad/Android, `ResonaIcons/` in the repo, copied
 * into the resources under `icons/`). On Linux there is no per-app icon API, so choosing an icon
 * writes PNGs named `resona` into the user's icon theme (`~/.local/share/icons/hicolor`), which
 * wins over the system-wide package icon in menus/docks, and the window/tray icon follows.
 */
object AppIcons {
    const val DEFAULT = "resona-violet"
    val SIZES = listOf(16, 22, 24, 32, 48, 64, 96, 128, 256, 512)

    @Serializable
    data class Icon(
        val Id: String,
        val Name: String,
        val Author: String = "",
        val Source: String,
    )

    private val json = Json { ignoreUnknownKeys = true }

    val all: List<Icon> by lazy {
        val text = AppIcons::class.java.getResourceAsStream("/icons/metadata.json")?.bufferedReader()?.readText() ?: return@lazy emptyList()
        json.decodeFromString<List<Icon>>(text).filter { AppIcons::class.java.getResource("/icons/svg/${it.Source}") != null }
    }

    fun svg(id: String): ByteArray? {
        val icon = all.firstOrNull { it.Id == id } ?: return null
        return AppIcons::class.java.getResourceAsStream("/icons/svg/${icon.Source}")?.readBytes()
    }

    /**
     * Renders [svg] as a square PNG of [size] px with rounded corners and a little margin
     * (Linux launchers do not mask icons, the full-bleed square would look like a tile).
     */
    fun renderPng(svg: ByteArray, size: Int, rounded: Boolean = true): ByteArray {
        val surface = Surface.makeRasterN32Premul(size, size)
        val canvas = surface.canvas
        canvas.clear(Color.TRANSPARENT)
        val dom = SVGDOM(Data.makeFromBytes(svg))
        val margin = if (rounded && size >= 32) size * 0.06f else 0f
        val inner = size - 2 * margin
        canvas.save()
        if (rounded) {
            canvas.clipRRect(RRect.makeXYWH(margin, margin, inner, inner, inner * 0.22f), true)
        }
        canvas.translate(margin, margin)
        // The SVGs carry width/height 1024: scale the canvas instead of relying on the viewBox.
        val intrinsic = dom.root?.width?.value?.takeIf { it > 0f } ?: inner
        canvas.scale(inner / intrinsic, inner / intrinsic)
        dom.setContainerSize(intrinsic, intrinsic)
        dom.render(canvas)
        canvas.restore()
        if (rounded && size >= 48) {
            // Hairline so dark icons stay visible on dark panels.
            val p = Paint().apply {
                color = Color.makeARGB(40, 255, 255, 255)
                mode = org.jetbrains.skia.PaintMode.STROKE
                strokeWidth = size / 256f
                isAntiAlias = true
            }
            canvas.drawRRect(RRect.makeXYWH(margin, margin, inner, inner, inner * 0.22f), p)
        }
        val img = surface.makeImageSnapshot()
        return img.encodeToData(EncodedImageFormat.PNG)?.bytes ?: error("PNG encode failed")
    }

    /** Writes `<dir>/<size>x<size>/apps/resona.png` (+ scalable svg) for every size. */
    fun exportTheme(id: String, dir: File) {
        val svg = svg(id) ?: error("unknown icon $id")
        for (s in SIZES) {
            val f = File(dir, "${s}x$s/apps/resona.png")
            f.parentFile.mkdirs()
            f.writeBytes(renderPng(svg, s))
        }
    }

    private val userTheme get() = File(Paths.dataHome, "icons/hicolor")

    /**
     * Makes [id] the launcher icon for this user. [DEFAULT] removes the override so the packaged
     * icon is used again. Refreshes the icon cache if the tool exists (best effort).
     */
    fun applyUserIcon(id: String) {
        if (Platform.isMac) return applyDockIcon(id)
        if (id == DEFAULT) {
            for (s in SIZES) File(userTheme, "${s}x$s/apps/resona.png").delete()
        } else {
            exportTheme(id, userTheme)
        }
        runCatching { ProcessBuilder("gtk-update-icon-cache", "-f", "-t", userTheme.path).redirectErrorStream(true).start().waitFor() }
        // Touch the theme dir so launchers (and Hyprland/Caelestia app lists) re-read it.
        userTheme.setLastModified(System.currentTimeMillis())
    }

    /** macOS: the Dock icon of the running app; the Finder keeps the packaged one. */
    fun applyDockIcon(id: String) {
        val png = renderPng(svg(id) ?: return, 512)
        val image = javax.imageio.ImageIO.read(png.inputStream())
        javax.swing.SwingUtilities.invokeLater { runCatching { java.awt.Taskbar.getTaskbar().iconImage = image } }
    }

    /** CLI used by the build: `IconExport <outDir> [iconId]` writes the hicolor tree + resona.png. */
    @JvmStatic
    fun main(args: Array<String>) {
        val out = File(args.getOrNull(0) ?: "build/icons")
        val id = args.getOrNull(1) ?: DEFAULT
        exportTheme(id, File(out, "hicolor"))
        File(out, "resona.png").writeBytes(renderPng(svg(id)!!, 512))
        println("Icons for $id written to $out")
    }
}
