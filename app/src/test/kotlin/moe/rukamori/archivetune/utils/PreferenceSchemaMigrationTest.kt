/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.utils

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.constants.DynamicAlbumArtThemeKey
import moe.rukamori.archivetune.constants.DynamicThemeKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round 16: settings outside PreferenceKeys were deleted at every app start. */
class PreferenceSchemaMigrationTest {
    private val fade = intPreferencesKey("resona_play_pause_fade_ms")
    private val outputEq = stringPreferencesKey("resonaOutputEq")
    private val floating = booleanPreferencesKey("resona_floating_lyrics")

    @Test
    fun undeclaredKeysSurvive() =
        runBlocking {
            val prefs =
                mutablePreferencesOf(
                    DynamicAlbumArtThemeKey to true,
                    fade to 400,
                    outputEq to "{}",
                    floating to true,
                )
            assertFalse(PreferenceSchemaMigration.shouldMigrate(prefs))
            val migrated = PreferenceSchemaMigration.migrate(prefs)
            assertEquals(400, migrated[fade])
            assertEquals("{}", migrated[outputEq])
            assertEquals(true, migrated[floating])
        }

    @Test
    fun declaredKeyWithWrongTypeIsStillConverted() =
        runBlocking {
            val wrong = stringPreferencesKey(DynamicThemeKey.name)
            val prefs = mutablePreferencesOf(DynamicAlbumArtThemeKey to true, wrong to "false", fade to 250)
            assertTrue(PreferenceSchemaMigration.shouldMigrate(prefs))
            val migrated = PreferenceSchemaMigration.migrate(prefs)
            assertEquals(false, migrated[DynamicThemeKey])
            assertEquals(250, migrated[fade])
        }
}
