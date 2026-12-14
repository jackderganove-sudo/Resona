package dev.jackderganove.resona.desktop.audio

import moe.rukamori.archivetune.resona.autoeq.AutoEqMatcher
import moe.rukamori.archivetune.resona.autoeq.AutoEqProfile

/** The AutoEq bundle of the Android app (~6000 models, copied into the resources). */
object AutoEqBundle {
    val profiles: List<AutoEqProfile> by lazy {
        AutoEqBundle::class.java.getResourceAsStream("/autoeq/profiles.txt")?.bufferedReader()?.useLines { l ->
            l.mapNotNull(AutoEqProfile::parseLine).toList()
        } ?: emptyList()
    }

    /** Best model for a sink description ("soundcore Space One"), or null. */
    fun match(deviceName: String): AutoEqProfile? = AutoEqMatcher.best(deviceName, profiles, { it.name }, limit = 1).firstOrNull()?.first

    fun search(q: String): List<AutoEqProfile> = AutoEqMatcher.search(q, profiles, { it.name })

    /** Built-in outputs (speakers, HDMI, line out) never get a headphone profile suggested. */
    fun isHeadphoneLike(description: String): Boolean {
        val d = description.lowercase()
        if (listOf("hdmi", "displayport", "built-in", "speaker", "lautsprecher", "line out", "analog stereo", "digital stereo").any { it in d }) {
            return listOf("bluez", "bluetooth", "headset", "headphone", "kopfhörer", "buds", "airpods").any { it in d }
        }
        return true
    }
}
