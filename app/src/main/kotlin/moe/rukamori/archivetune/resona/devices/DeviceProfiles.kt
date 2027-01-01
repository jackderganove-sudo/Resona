/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.devices

import android.content.Context
import android.util.Log
import android.view.KeyEvent
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.resona.extras.DeviceProfilesKey
import moe.rukamori.archivetune.resona.livelyrics.ResonaLiveLyrics
import moe.rukamori.archivetune.resona.speakers.AudioOutput
import moe.rukamori.archivetune.resona.speakers.OutputEq
import moe.rukamori.archivetune.resona.speakers.OutputEqRules
import moe.rukamori.archivetune.resona.speakers.OutputKind
import moe.rukamori.archivetune.utils.dataStore

/**
 * "My devices": every headphone or speaker has its own lyrics delay, its own meaning of
 * the next/previous buttons and its own autostart. A device is recognised by the same key
 * as its EQ ([OutputEqRules.key]), so both settings always mean the same device.
 */
@Serializable
data class DeviceProfile(
    val name: String,
    val kind: OutputKind = OutputKind.BLUETOOTH,
    /** How much later the sound arrives than the player thinks; positive = lyrics wait. */
    val lyricsDelayMs: Int = 0,
    val autostart: DeviceAutostart = DeviceAutostart.DEFAULT,
    val next: DeviceButtonAction = DeviceButtonAction.DEFAULT,
    val previous: DeviceButtonAction = DeviceButtonAction.DEFAULT,
) {
    val output: AudioOutput get() = AudioOutput(kind, name)

    val isUntouched: Boolean get() = this == DeviceProfile(name, kind)
}

/** DEFAULT follows the switch for all Bluetooth devices in the player settings. */
@Serializable
enum class DeviceAutostart { DEFAULT, ON, OFF }

/** What a button does; DEFAULT = what it always did. */
@Serializable
enum class DeviceButtonAction { DEFAULT, NEXT, PREVIOUS, SEEK_FORWARD, SEEK_BACK, LIKE, SHUFFLE, NOTHING }

/** Pure rules, unit-tested. */
object DeviceProfileRules {
    const val MIN_DELAY_MS = -1_000
    const val MAX_DELAY_MS = 3_000
    const val DELAY_STEP_MS = 50

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    fun decode(raw: String?): Map<String, DeviceProfile> =
        raw?.let { runCatching { json.decodeFromString<Map<String, DeviceProfile>>(it) }.getOrNull() }.orEmpty()

    fun encode(profiles: Map<String, DeviceProfile>): String = json.encodeToString(profiles)

    /** Changes one device; a device without any setting of its own is forgotten. */
    fun update(
        profiles: Map<String, DeviceProfile>,
        device: AudioOutput,
        change: (DeviceProfile) -> DeviceProfile,
    ): Map<String, DeviceProfile> {
        val key = OutputEqRules.key(device)
        val changed = change(profiles[key] ?: DeviceProfile(device.name.trim(), device.kind))
        val profile = changed.copy(lyricsDelayMs = changed.lyricsDelayMs.coerceIn(MIN_DELAY_MS, MAX_DELAY_MS))
        return if (profile.isUntouched) profiles - key else profiles + (key to profile)
    }

    /** The phone's own speaker never has a profile. */
    fun profileFor(
        profiles: Map<String, DeviceProfile>,
        output: AudioOutput,
    ): DeviceProfile? = if (output.isExternal) profiles[OutputEqRules.key(output)] else null

    /** [names]: what Android calls the connecting device (its own name and the one the user gave it). */
    fun autostart(
        profiles: Map<String, DeviceProfile>,
        names: List<String>,
    ): DeviceAutostart =
        names.firstNotNullOfOrNull { profiles[OutputEqRules.key(AudioOutput(OutputKind.BLUETOOTH, it))] }?.autostart
            ?: DeviceAutostart.DEFAULT

    fun listensForDevices(
        profiles: Map<String, DeviceProfile>,
        defaultAutostart: Boolean,
    ): Boolean = defaultAutostart || profiles.values.any { it.autostart == DeviceAutostart.ON }

    fun actionFor(
        profile: DeviceProfile?,
        keyCode: Int,
    ): DeviceButtonAction =
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_NEXT -> profile?.next
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> profile?.previous
            else -> null
        } ?: DeviceButtonAction.DEFAULT

    /**
     * Devices for the page: the one playing now, then paired and already set up ones by name.
     * The phone itself is not among them.
     */
    fun devices(
        current: AudioOutput,
        paired: List<String>,
        profiles: Map<String, DeviceProfile>,
    ): List<AudioOutput> {
        val others =
            (paired.map { AudioOutput(OutputKind.BLUETOOTH, it) } + profiles.values.map { it.output })
                .sortedBy { it.name.lowercase() }
        return (listOf(current) + others)
            .filter { it.isExternal && it.name.isNotBlank() }
            .distinctBy { OutputEqRules.key(it) }
    }
}

object DeviceProfiles {
    private const val TAG = "ResonaDevices"
    private val StateKey = stringPreferencesKey("resona_device_profiles")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var context: Context? = null

    private val _saved = MutableStateFlow<Map<String, DeviceProfile>>(emptyMap())

    /** What the user has set, also while the feature is switched off. */
    val saved: StateFlow<Map<String, DeviceProfile>> = _saved.asStateFlow()

    private val _effective = MutableStateFlow<Map<String, DeviceProfile>>(emptyMap())

    /** What counts right now: empty while the feature is switched off. */
    val effective: StateFlow<Map<String, DeviceProfile>> = _effective.asStateFlow()

    /** Profile of the device the music plays on. */
    private val active: StateFlow<DeviceProfile?> =
        combine(_effective, OutputEq.output, DeviceProfileRules::profileFor)
            .stateIn(scope, SharingStarted.Eagerly, null)

    /** Lyrics delay of the device the music plays on. */
    val lyricsDelayMs: StateFlow<Int> =
        active.map { it?.lyricsDelayMs ?: 0 }.stateIn(scope, SharingStarted.Eagerly, 0)

    fun start(app: Context) {
        if (context != null) return
        val ctx = app.applicationContext
        context = ctx
        scope.launch {
            ctx.dataStore.data
                .map { (it[DeviceProfilesKey] ?: true) to it[StateKey] }
                .distinctUntilChanged()
                .collect { (enabled, raw) ->
                    val profiles = DeviceProfileRules.decode(raw)
                    _saved.value = profiles
                    _effective.value = if (enabled) profiles else emptyMap()
                }
        }
        // Views outside the app sleep until the next line: tell them about a new delay.
        scope.launch { lyricsDelayMs.collect { ResonaLiveLyrics.wakeUp() } }
    }

    fun update(
        device: AudioOutput,
        change: (DeviceProfile) -> DeviceProfile,
    ) {
        val ctx = context ?: return
        scope.launch {
            runCatching {
                ctx.dataStore.edit { prefs ->
                    prefs[StateKey] =
                        DeviceProfileRules.encode(DeviceProfileRules.update(DeviceProfileRules.decode(prefs[StateKey]), device, change))
                }
            }.onFailure { Log.w(TAG, "save failed", it) }
        }
    }

    fun buttonAction(keyCode: Int): DeviceButtonAction = DeviceProfileRules.actionFor(active.value, keyCode)

    /** True once the music would really come out of a Bluetooth device, false when none takes over in time. */
    suspend fun awaitBluetoothOutput(timeoutMs: Long = 10_000): Boolean =
        withTimeoutOrNull(timeoutMs) { OutputEq.output.first { it.kind == OutputKind.BLUETOOTH } } != null
}
