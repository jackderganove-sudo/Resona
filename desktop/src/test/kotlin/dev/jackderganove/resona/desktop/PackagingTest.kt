package dev.jackderganove.resona.desktop

import dev.jackderganove.resona.desktop.system.AppIcons
import dev.jackderganove.resona.desktop.system.DisplayScale
import dev.jackderganove.resona.desktop.system.UpdateCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PackagingTest {
    @Test
    fun scaleOrder() {
        val noHypr: (List<String>) -> String? = { null }
        assertEquals(1.5, DisplayScale.detect("1.5", { null }, noHypr), 0.0)
        assertEquals(2.0, DisplayScale.detect("auto", { if (it == "GDK_SCALE") "2" else null }, noHypr), 0.0)
        assertEquals(1.0, DisplayScale.detect("auto", { null }, noHypr), 0.0)
        // Hyprland without force_zero_scaling: Hyprland scales XWayland itself → 1.
        val env: (String) -> String? = { if (it == "HYPRLAND_INSTANCE_SIGNATURE") "abc" else null }
        assertEquals(1.0, DisplayScale.detect("auto", env) { if (it.contains("getoption")) "{\"option\":\"xwayland:force_zero_scaling\",\"int\": 0}" else "" }, 0.0)
        val monitors = """[{"id":0,"name":"DP-1","scale":1.00,"focused":false},{"id":1,"name":"eDP-1","scale":1.60,"focused":true}]"""
        assertEquals(1.6, DisplayScale.detect("auto", env) { if (it.contains("getoption")) "{\"int\": 1}" else monitors }, 1e-9)
    }

    @Test
    fun hyprlandScaleFallsBackToLargest() {
        assertEquals(2.0, DisplayScale.hyprlandScale("""[{"scale":1.0},{"scale":2.0}]""")!!, 0.0)
        assertNull(DisplayScale.hyprlandScale("[]"))
    }

    @Test
    fun updatePicksNewestDesktopTag() {
        assertTrue(UpdateCheck.newer("0.1.10", "0.1.9"))
        assertTrue(!UpdateCheck.newer("0.1.2", "0.1.2"))
        val json =
            """[
            {"tag_name":"v1.0.40","html_url":"a","draft":false,"prerelease":false,"body":""},
            {"tag_name":"desktop-v0.1.4","html_url":"u4","draft":false,"prerelease":false,"body":"x"},
            {"tag_name":"desktop-v0.2.0","html_url":"u20","draft":true,"prerelease":false,"body":""},
            {"tag_name":"desktop-v0.1.10","html_url":"u10","draft":false,"prerelease":false,"body":""}
            ]"""
        assertEquals("0.1.10", UpdateCheck.pick(json, "0.1.3")!!.version)
        assertNull(UpdateCheck.pick(json, "0.1.10"))
    }

    @Test
    fun iconsRenderEverySize() {
        assertTrue(AppIcons.all.size >= 20)
        val dir = Files.createTempDirectory("icons").toFile()
        AppIcons.exportTheme(AppIcons.DEFAULT, dir)
        for (s in AppIcons.SIZES) {
            val img = javax.imageio.ImageIO.read(File(dir, "${s}x$s/apps/resona.png"))
            assertEquals(s, img.width)
            assertEquals(s, img.height)
        }
        // Every icon of the set renders (invalid SVGs would throw or come out empty).
        for (i in AppIcons.all) {
            val png = AppIcons.renderPng(AppIcons.svg(i.Id)!!, 64)
            val img = javax.imageio.ImageIO.read(png.inputStream())
            val centre = img.getRGB(32, 32) ushr 24
            assertTrue("${i.Id} empty", centre > 0)
        }
        dir.deleteRecursively()
    }

    @Test
    fun fractionalScaleIsSplitIntoWholeToolkitAndComposeDensity() {
        assertEquals(1 to 1.5f, DisplayScale.split(1.5))
        assertEquals(2 to 1.25f, DisplayScale.split(2.5))
        assertEquals(2 to 1f, DisplayScale.split(2.0))
        assertEquals(1 to 0.75f, DisplayScale.split(0.75))
    }
}
