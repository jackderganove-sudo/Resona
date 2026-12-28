package moe.rukamori.archivetune.resona

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.datastore.preferences.core.mutablePreferencesOf
import moe.rukamori.archivetune.constants.ResonaKawaiiThemeKey
import moe.rukamori.archivetune.constants.ResonaViceThemeKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KawaiiThemeTest {
    private fun contrast(
        a: Color,
        b: Color,
    ): Float {
        val (dark, light) = listOf(a.luminance() + 0.05f, b.luminance() + 0.05f).sorted()
        return light / dark
    }

    @Test
    fun `text is readable on every pastel surface`() {
        for (isDark in listOf(false, true)) {
            val c = KawaiiTheme.colorScheme(isDark)
            val pairs =
                buildList {
                    for (surface in listOf(c.background, c.surfaceContainerLow, c.surfaceContainer, c.surfaceContainerHigh, c.surfaceContainerHighest)) {
                        add(c.onSurface to surface)
                        add(c.onSurfaceVariant to surface)
                    }
                    for (accent in listOf(c.primary, c.secondary, c.tertiary)) {
                        add(accent to c.background)
                        add(accent to c.surfaceContainer)
                    }
                    add(c.onPrimary to c.primary)
                    add(c.onSecondary to c.secondary)
                    add(c.onTertiary to c.tertiary)
                    add(c.onPrimaryContainer to c.primaryContainer)
                    add(c.onSecondaryContainer to c.secondaryContainer)
                    add(c.onTertiaryContainer to c.tertiaryContainer)
                }
            pairs.forEachIndexed { index, (text, surface) ->
                val ratio = contrast(text, surface)
                assertTrue("dark=$isDark pair=$index ratio=$ratio", ratio >= 4.5f)
            }
        }
    }

    @Test
    fun `puppy icon switches the theme on and another icon off again`() {
        val prefs = mutablePreferencesOf()
        applyIconTheme(prefs, KawaiiTheme.ICON_ID)
        assertEquals(true, prefs[ResonaKawaiiThemeKey])
        applyIconTheme(prefs, "something-else")
        assertEquals(false, prefs[ResonaKawaiiThemeKey])
    }

    @Test
    fun `theme chosen in the settings survives an icon change`() {
        val prefs = mutablePreferencesOf(ResonaKawaiiThemeKey to true)
        applyIconTheme(prefs, "something-else")
        assertEquals(true, prefs[ResonaKawaiiThemeKey])
    }

    @Test
    fun `the icon chosen last decides between Vice and Kawaii`() {
        val prefs = mutablePreferencesOf(ResonaKawaiiThemeKey to true)
        applyIconTheme(prefs, ViceTheme.ICON_ID)
        assertEquals(true, prefs[ResonaViceThemeKey])
        assertEquals(false, prefs[ResonaKawaiiThemeKey])
        applyIconTheme(prefs, KawaiiTheme.ICON_ID)
        assertEquals(false, prefs[ResonaViceThemeKey])
        assertEquals(true, prefs[ResonaKawaiiThemeKey])
    }

    @Test
    fun `different headings get different animals`() {
        val animals = ('a'..'z').map { KawaiiTheme.sleeper("Heading $it") }.toSet()
        assertEquals(6, animals.size)
    }
}
