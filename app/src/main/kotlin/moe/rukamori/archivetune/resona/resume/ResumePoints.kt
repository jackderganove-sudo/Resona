/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.resume

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File

/** Where a long mix or podcast was stopped. */
@Serializable
data class ResumePoint(
    val positionMs: Long,
    val savedAt: Long,
)

object ResumeRules {
    /** From 20 minutes on it is a mix, a set or a show rather than a song. */
    const val LONG_MS = 20 * 60_000L

    /** Within the first and the last minute there is nothing to go on with. */
    const val EDGE_MS = 60_000L

    /** A little before the place, to find the way back in. */
    const val REWIND_MS = 5_000L

    const val LIMIT = 200

    fun isLong(durationMs: Long, isPodcast: Boolean): Boolean = durationMs >= LONG_MS || (isPodcast && durationMs > 2 * EDGE_MS)

    /**
     * The points after [id] was heard up to [positionMs]. The first minute changes nothing, so that
     * a short listen does not lose the place; the last minute counts as finished.
     */
    fun after(
        points: Map<String, ResumePoint>,
        id: String,
        positionMs: Long,
        durationMs: Long,
        isPodcast: Boolean,
        now: Long,
    ): Map<String, ResumePoint> =
        when {
            !isLong(durationMs, isPodcast) || positionMs < EDGE_MS -> points
            durationMs - positionMs < EDGE_MS -> points - id
            else -> newest(points + (id to ResumePoint(positionMs, now)))
        }

    private fun newest(points: Map<String, ResumePoint>): Map<String, ResumePoint> =
        if (points.size <= LIMIT) {
            points
        } else {
            points.entries.sortedByDescending { it.value.savedAt }.take(LIMIT).associate { it.key to it.value }
        }

    fun startAt(point: ResumePoint): Long = (point.positionMs - REWIND_MS).coerceAtLeast(0L)
}

/** The places on disk. */
class ResumePointFile(directory: File) {
    private val file = directory.resolve("resona_resume_points.json")
    private val json = Json { ignoreUnknownKeys = true }

    fun read(): Map<String, ResumePoint> {
        if (!file.exists()) return emptyMap()
        return try {
            json.decodeFromString<Map<String, ResumePoint>>(file.readText())
        } catch (e: Exception) {
            Timber.w(e, "Resume points could not be read")
            emptyMap()
        }
    }

    fun write(points: Map<String, ResumePoint>) {
        val temp = file.resolveSibling("${file.name}.tmp")
        try {
            temp.writeText(json.encodeToString(points))
            if (!temp.renameTo(file)) error("Could not replace ${file.name}")
        } catch (e: Exception) {
            temp.delete()
            Timber.w(e, "Resume points could not be saved")
        }
    }
}
