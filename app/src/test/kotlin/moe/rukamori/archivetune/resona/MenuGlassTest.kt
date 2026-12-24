/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona

import androidx.compose.material3.darkColorScheme
import moe.rukamori.archivetune.resona.liquid.GlassWindow
import moe.rukamori.archivetune.resona.liquid.ResonaSheetGlass
import moe.rukamori.archivetune.resona.liquid.withGlassContainers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuGlassTest {
    private val solid = darkColorScheme()

    @Test
    fun `glass menus use the queue's row opacity and keep surface and text solid`() {
        val glass = solid.withGlassContainers(true)
        assertEquals(ResonaSheetGlass.ROW_OPACITY, glass.surfaceContainerLow.alpha, 0.01f)
        assertEquals(ResonaSheetGlass.ROW_OPACITY, glass.surfaceContainerHigh.alpha, 0.01f)
        assertTrue(glass.surfaceContainerHighest.alpha in 0.5f..0.6f)
        assertEquals(ResonaSheetGlass.CURRENT_OPACITY, glass.secondaryContainer.alpha, 0.01f)
        assertEquals(1f, glass.surface.alpha, 0f)
        assertEquals(1f, glass.onSurface.alpha, 0f)
    }

    @Test
    fun `a menu without blur inside a glass menu is solid again`() {
        val back = solid.withGlassContainers(true).withGlassContainers(true).withGlassContainers(false)
        assertEquals(solid.surfaceContainerLow, back.surfaceContainerLow)
        assertEquals(solid.surfaceContainerHigh, back.surfaceContainerHigh)
        assertEquals(solid.tertiaryContainer, back.tertiaryContainer)
        assertEquals(solid.surfaceContainerHighest, back.surfaceContainerHighest)
    }

    @Test
    fun `a covered menu comes back only when the last window above it closes`() {
        val fades = mutableListOf<Float>()
        val menu = GlassWindow { alpha, _ -> fades += alpha }
        menu.setCovered("playlist", true)
        menu.setCovered("create", true)
        menu.setCovered("create", covered = false, closed = true)
        assertEquals(listOf(0f), fades)
        menu.setCovered("playlist", covered = false, closed = true)
        assertEquals(listOf(0f, 1f), fades)
    }

    @Test
    fun `a menu comes back while the sheet above slides away and hides again if it stays open`() {
        val fades = mutableListOf<Float>()
        val menu = GlassWindow { alpha, _ -> fades += alpha }
        menu.setCovered("tempo", false)
        menu.setCovered("tempo", true)
        menu.setCovered("tempo", false)
        menu.setCovered("tempo", true)
        assertEquals(listOf(0f, 1f, 0f), fades)
    }
}
