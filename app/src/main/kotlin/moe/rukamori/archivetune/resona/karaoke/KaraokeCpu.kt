/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.karaoke

import java.io.File

/** Puts the separation on the fastest cores: 2.8x instead of 1.7x real time on a Pixel 11 Pro. */
internal object KaraokeCpu {
    private val available = runCatching { System.loadLibrary("resona_cpu") }.isSuccess

    /** Pins the current thread and all threads it starts later; without success everything still works. */
    fun pinToFastest(count: Int): Boolean {
        if (!available) return false
        val cores = fastest(frequencies(), count)
        return cores.isNotEmpty() && runCatching { pinThread(cores.toIntArray()) }.getOrDefault(false)
    }

    /** The [count] fastest cores, or none if all are equal (nothing to gain then). */
    fun fastest(frequencies: Map<Int, Long>, count: Int): List<Int> {
        if (frequencies.size <= count || frequencies.values.distinct().size < 2) return emptyList()
        return frequencies.entries.sortedWith(compareByDescending<Map.Entry<Int, Long>> { it.value }.thenByDescending { it.key })
            .take(count)
            .map { it.key }
    }

    private fun frequencies(): Map<Int, Long> =
        (0 until Runtime.getRuntime().availableProcessors()).mapNotNull { core ->
            runCatching {
                core to File("/sys/devices/system/cpu/cpu$core/cpufreq/cpuinfo_max_freq").readText().trim().toLong()
            }.getOrNull()
        }.toMap()

    private external fun pinThread(cores: IntArray): Boolean
}
