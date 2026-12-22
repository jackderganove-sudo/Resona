/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.karaoke

import java.io.File

/**
 * Keeps the separation off the slowest cores, where one lagging thread holds up the other. It may
 * use all others: on the two fastest alone it competed with the renderer of the lyrics screen.
 */
internal object KaraokeCpu {
    private val available = runCatching { System.loadLibrary("resona_karaoke") }.isSuccess

    /** Pins the current thread and all threads it starts later; without success everything still works. */
    fun avoidSlowCores(): Boolean {
        if (!available) return false
        val cores = faster(frequencies())
        return cores.isNotEmpty() && runCatching { pinThread(cores.toIntArray()) }.getOrDefault(false)
    }

    /** All cores above the slowest kind, or none if that leaves no real choice. */
    fun faster(frequencies: Map<Int, Long>): List<Int> {
        val slowest = frequencies.values.minOrNull() ?: return emptyList()
        return frequencies.filterValues { it > slowest }.keys.sorted().takeIf { it.size >= 2 }.orEmpty()
    }

    private fun frequencies(): Map<Int, Long> =
        (0 until Runtime.getRuntime().availableProcessors()).mapNotNull { core ->
            runCatching {
                core to File("/sys/devices/system/cpu/cpu$core/cpufreq/cpuinfo_max_freq").readText().trim().toLong()
            }.getOrNull()
        }.toMap()

    private external fun pinThread(cores: IntArray): Boolean
}
