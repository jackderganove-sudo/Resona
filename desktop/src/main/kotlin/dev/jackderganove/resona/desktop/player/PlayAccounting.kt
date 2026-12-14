package dev.jackderganove.resona.desktop.player

import moe.rukamori.archivetune.history.ListenRules

/**
 * Counts how long a track was really heard: sums the forward steps of mpv's time-pos
 * between two updates and ignores jumps (seeks) and pauses. Same rules as Android/iPad:
 * below [thresholdMs] the play goes to listen_skip, otherwise it is an event whose
 * `skipped` flag comes from [ListenRules.isSkipped].
 */
class PlayAccounting(
    private val thresholdMs: Long = DEFAULT_THRESHOLD_MS,
) {
    sealed interface Result {
        data object Nothing : Result

        data class Skip(val playedMs: Long) : Result

        data class Event(val playedMs: Long, val skipped: Boolean) : Result
    }

    var playedMs: Long = 0
        private set
    private var lastPos: Double? = null

    fun reset() {
        playedMs = 0
        lastPos = null
    }

    /** Position update from mpv (seconds). [playing] is false while paused or buffering. */
    fun onPosition(pos: Double, playing: Boolean) {
        val last = lastPos
        lastPos = pos
        if (!playing || last == null) return
        val delta = pos - last
        if (delta > 0 && delta <= MAX_STEP_S) playedMs += (delta * 1000).toLong()
    }

    /** Called after a seek so the jump is not counted. */
    fun onSeek(pos: Double) {
        lastPos = pos
    }

    fun finish(durationMs: Long?): Result {
        val played = durationMs?.takeIf { it > 0 }?.let { minOf(playedMs, it) } ?: playedMs
        return when {
            played < ListenRules.MIN_RECORDED_MS -> Result.Nothing
            played < thresholdMs -> Result.Skip(played)
            else -> Result.Event(played, ListenRules.isSkipped(played, durationMs))
        }
    }

    companion object {
        /** Android default "count as played after 30 s". */
        const val DEFAULT_THRESHOLD_MS = 30_000L
        private const val MAX_STEP_S = 2.0
    }
}
