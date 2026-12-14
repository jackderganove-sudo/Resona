package dev.jackderganove.resona.desktop.audio

import dev.jackderganove.resona.desktop.data.Paths
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * EQ per output device, like Android's OutputEq: each device keeps its own setting, or all
 * devices share one ("same for all"). Stored in ~/.config/resona/eq.json.
 */
class EqStore(private val file: File = File(Paths.configDir, "eq.json")) {
    @Serializable
    data class State(
        val sameForAll: Boolean = false,
        val shared: EqSetting = EqSetting(),
        val devices: Map<String, EqSetting> = emptyMap(),
        /** Devices for which the AutoEq suggestion was declined for good. */
        val noSuggest: Set<String> = emptySet(),
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Volatile var state: State = load()
        private set

    private fun load(): State = runCatching { json.decodeFromString<State>(file.readText()) }.getOrDefault(State())

    fun forDevice(key: String): EqSetting = if (state.sameForAll) state.shared else state.devices[key] ?: state.shared

    fun hasOwn(key: String): Boolean = !state.sameForAll && key in state.devices

    @Synchronized
    fun set(key: String, eq: EqSetting) {
        state = if (state.sameForAll) state.copy(shared = eq) else state.copy(devices = state.devices + (key to eq))
        save()
    }

    @Synchronized
    fun setSameForAll(on: Boolean) {
        state = state.copy(sameForAll = on)
        save()
    }

    @Synchronized
    fun neverSuggest(key: String) {
        state = state.copy(noSuggest = state.noSuggest + key)
        save()
    }

    private fun save() {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(state))
        tmp.renameTo(file)
    }
}
