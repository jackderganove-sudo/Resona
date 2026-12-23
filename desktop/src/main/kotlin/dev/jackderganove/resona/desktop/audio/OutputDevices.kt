package dev.jackderganove.resona.desktop.audio

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** An mpv audio device ("pipewire/alsa_output…", "pulse/…", "auto"). */
data class OutputDevice(val name: String, val description: String) {
    val isAuto get() = name == "auto"
}

object OutputDevices {
    /**
     * Parses mpv's `audio-device-list`. Prefers PipeWire entries; when PipeWire is there,
     * the duplicate pulse/alsa entries of the same sinks are hidden.
     */
    fun parse(json: String?): List<OutputDevice> {
        val arr = runCatching { Json.parseToJsonElement(json ?: return emptyList()) as? JsonArray }.getOrNull() ?: return emptyList()
        val all =
            arr.mapNotNull {
                val o = it.jsonObject
                val n = o["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                OutputDevice(n, o["description"]?.jsonPrimitive?.content ?: n)
            }
        val pw = all.filter { it.name.startsWith("pipewire/") }
        val pulse = all.filter { it.name.startsWith("pulse/") }
        // macOS lists every device once per backend (coreaudio, avfoundation).
        val mac = all.filter { it.name.startsWith("coreaudio/") }
        val chosen =
            when {
                pw.isNotEmpty() -> pw
                pulse.isNotEmpty() -> pulse
                mac.isNotEmpty() -> mac
                else -> all.filter { !it.isAuto }
            }
        return listOf(OutputDevice("auto", "auto")) + chosen.filter { !it.isAuto && !it.name.endsWith(".monitor") }
    }

    /**
     * Key under which the EQ of a device is stored: the sink name without the backend prefix,
     * so "pipewire/x" and "pulse/x" share one setting.
     */
    fun key(name: String): String = name.substringAfter('/')
}
