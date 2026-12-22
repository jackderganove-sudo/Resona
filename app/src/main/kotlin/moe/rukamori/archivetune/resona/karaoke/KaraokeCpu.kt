/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.karaoke

import java.io.File

/**
 * Puts the separation on the middle cores of the phone: the slowest do not keep up with the song,
 * the fastest belongs to the renderer of the lyrics screen, which would take turns with it.
 */
internal object KaraokeCpu {
    private val available = runCatching { System.loadLibrary("resona_karaoke") }.isSuccess

    /** Pins the current thread and all threads it starts later; returns how many threads fit there. */
    fun prepare(): Int {
        val cores = middle(frequencies())
        if (available && cores.isNotEmpty()) runCatching { pinThread(cores.toIntArray()) }
        return cores.size.coerceIn(1, MAX_THREADS)
    }

    /** The cores between the slowest and the fastest kind; with only two kinds, half of the faster ones. */
    fun middle(frequencies: Map<Int, Long>): List<Int> {
        val kinds = frequencies.entries.groupBy({ it.value }, { it.key }).toSortedMap().values.map { it.sorted() }
        return when (kinds.size) {
            0, 1 -> emptyList()
            2 -> kinds[1].take((kinds[1].size + 1) / 2)
            else -> kinds.subList(1, kinds.size - 1).flatten()
        }
    }

    private fun frequencies(): Map<Int, Long> =
        (0 until Runtime.getRuntime().availableProcessors()).mapNotNull { core ->
            runCatching {
                core to File("/sys/devices/system/cpu/cpu$core/cpufreq/cpuinfo_max_freq").readText().trim().toLong()
            }.getOrNull()
        }.toMap()

    private const val MAX_THREADS = 4

    private external fun pinThread(cores: IntArray): Boolean
}
