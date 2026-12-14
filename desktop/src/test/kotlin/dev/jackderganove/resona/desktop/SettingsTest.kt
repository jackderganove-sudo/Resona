package dev.jackderganove.resona.desktop

import dev.jackderganove.resona.desktop.data.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SettingsTest {
    @Test
    fun defaultsAndPersistence() {
        val f = File(Files.createTempDirectory("resona-settings").toFile(), "s.properties")
        val a = Settings(f)
        assertEquals(70, a.volume)
        assertTrue(a.historyEnabled)
        assertFalse(a.closeToTray)
        a.volume = 140
        a.historyEnabled = false
        a.closeToTray = true
        val b = Settings(f)
        assertEquals(100, b.volume)
        assertFalse(b.historyEnabled)
        assertTrue(b.closeToTray)
    }
}
