/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Glass under the queue's text stays readable whatever the cover looks like. */
class ReadableGlassTest {
    private val darkSurface = Color(0xFF1A1211)
    private val darkText = Color(0xFFD8C2BE)
    private val lightSurface = Color(0xFFFFF8F7)
    private val lightText = Color(0xFF534341)

    private fun ratio(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    @Test
    fun brightCoverInDarkThemeStaysReadable() {
        val behind = Color(0xFFADADAD)
        val sheet = readableGlass(Color(0xFFA09A98), darkSurface, darkText, behind)
        assertTrue(ratio(darkText, sheet.compositeOver(behind)) >= 4.4f)
        assertTrue("still glass", sheet.alpha < 0.85f)
    }

    @Test
    fun darkCoverInLightThemeStaysReadable() {
        val behind = Color.Black
        val sheet = readableGlass(Color(0xFF706060), lightSurface, lightText, behind)
        assertTrue(ratio(lightText, sheet.compositeOver(behind)) >= 4.4f)
    }

    @Test
    fun darkCoverKeepsTheUsualGlass() {
        val tint = Color(0xFF502324)
        val sheet = readableGlass(tint, darkSurface, darkText, Color(0xFF402020))
        assertEquals(tint.copy(alpha = ResonaGlass.TINT_OPACITY), sheet)
    }

    @Test
    fun snackbarColourIsSolid() {
        val color = readableGlass(Color(0xFFA09A98), darkSurface, Color(0xFFF1DFDC), null)
        assertEquals(1f, color.alpha, 0f)
        assertTrue(ratio(Color(0xFFF1DFDC), color) >= 4.4f)
    }
}
