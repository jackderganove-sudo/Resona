/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.retro

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.datastore.preferences.core.booleanPreferencesKey
import moe.rukamori.archivetune.constants.PlayerDesignStyle
import moe.rukamori.archivetune.constants.PlayerDesignStyleKey
import moe.rukamori.archivetune.utils.rememberEnumPreference
import moe.rukamori.archivetune.utils.rememberPreference

/** All three start switched off, so the player keeps its look until someone wants another one. */

/** The player shows a record player; the tonearm seeks. */
val RecordPlayerKey = booleanPreferencesKey("resona_record_player")

/** The player shows a cassette. Only one of the two can be on. */
val CassettePlayerKey = booleanPreferencesKey("resona_cassette_player")

/** A metal wheel instead of the sliders for the position, the tempo and the pitch. */
val MetalWheelKey = booleanPreferencesKey("resona_metal_wheel")

enum class RetroPlayerStyle { NONE, RECORD, CASSETTE }

internal fun retroPlayerStyle(
    record: Boolean,
    cassette: Boolean,
): RetroPlayerStyle =
    when {
        record -> RetroPlayerStyle.RECORD
        cassette -> RetroPlayerStyle.CASSETTE
        else -> RetroPlayerStyle.NONE
    }

/** These designs put the cover into a square of its own, where the record player and the cassette fit. */
private val DesignsWithRoom =
    setOf(PlayerDesignStyle.V1, PlayerDesignStyle.V2, PlayerDesignStyle.V3, PlayerDesignStyle.V4, PlayerDesignStyle.V6)

internal fun designFor(
    stored: PlayerDesignStyle,
    style: RetroPlayerStyle,
): PlayerDesignStyle = if (style == RetroPlayerStyle.NONE || stored in DesignsWithRoom) stored else PlayerDesignStyle.V4

@Composable
fun rememberRetroPlayerStyle(): State<RetroPlayerStyle> {
    val record = rememberPreference(RecordPlayerKey, false)
    val cassette = rememberPreference(CassettePlayerKey, false)
    return remember { derivedStateOf { retroPlayerStyle(record.value, cassette.value) } }
}

/**
 * The player design that is really shown: the chosen one, or design 4 while the record player or
 * the cassette is on and the chosen design has no room for them. The stored choice stays.
 */
@Composable
fun rememberShownPlayerDesign(): State<PlayerDesignStyle> {
    val stored = rememberEnumPreference(PlayerDesignStyleKey, PlayerDesignStyle.V4)
    val retro = rememberRetroPlayerStyle()
    return remember { derivedStateOf { designFor(stored.value, retro.value) } }
}
