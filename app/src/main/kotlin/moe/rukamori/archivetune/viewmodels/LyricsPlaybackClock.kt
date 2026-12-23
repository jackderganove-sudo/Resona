/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.viewmodels

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToLong

internal class LyricsPlaybackClock {
    private var previousSampleNanos = Long.MIN_VALUE
    private var previousSourcePositionMs = 0L
    private var previousSpeed = 1f
    private var wasAdvancing = false
    private var positionMs = 0.0

    fun reset(positionMs: Long): Long {
        val position = positionMs.coerceAtLeast(0L)
        this.positionMs = position.toDouble()
        previousSampleNanos = Long.MIN_VALUE
        previousSourcePositionMs = position
        wasAdvancing = false
        return position
    }

    /**
     * Resona: re-sync on a play/pause or speed change, which is not a seek. A position up to
     * [SEEK_THRESHOLD_MS] behind the current one is ignored instead of stepping back, which
     * made a finished word light up again for a frame (Emil 23.12.: rare flicker left).
     */
    fun sync(positionMs: Long): Long {
        val position = positionMs.coerceAtLeast(0L)
        val behindMs = this.positionMs - position
        if (previousSampleNanos != Long.MIN_VALUE && behindMs >= 0.0 && behindMs <= SEEK_THRESHOLD_MS) {
            return this.positionMs.roundToLong()
        }
        return reset(position)
    }

    fun update(
        sourcePositionMs: Long,
        sampleTimeNanos: Long,
        speed: Float,
        isAdvancing: Boolean,
        durationMs: Long,
    ): Long {
        val source = sourcePositionMs.coerceAtLeast(0L)
        val previousTime = previousSampleNanos
        val advancing = isAdvancing && speed.isFinite() && speed > 0f
        // Resona: a small step back of the reported position (audio clock jitter) is not a
        // seek. Snapping back to it made word-synced lyrics flicker: a word that had just
        // finished became active again for a frame (Emil 21.12.). Only a real jump resets.
        val jitterBack = source < previousSourcePositionMs && previousSourcePositionMs - source <= SEEK_THRESHOLD_MS
        if (
            previousTime == Long.MIN_VALUE || sampleTimeNanos <= previousTime ||
            !advancing || !wasAdvancing || speed != previousSpeed ||
            (source < previousSourcePositionMs && !jitterBack)
        ) {
            // A real seek, the first sample or a pause/resume. Only a step back that is just
            // jitter (within the seek threshold, e.g. right after resuming) is not followed.
            val keepAhead =
                previousTime != Long.MIN_VALUE && sampleTimeNanos > previousTime &&
                    source < positionMs && positionMs - source <= SEEK_THRESHOLD_MS &&
                    (source >= previousSourcePositionMs || jitterBack)
            if (!keepAhead) positionMs = source.toDouble()
        } else {
            val elapsedMs = (sampleTimeNanos - previousTime) / NANOS_PER_MILLISECOND
            val projectedPosition = positionMs + elapsedMs * speed
            positionMs =
                if (source != previousSourcePositionMs) {
                    val errorMs = source - projectedPosition
                    if (abs(errorMs) > SEEK_THRESHOLD_MS) {
                        source.toDouble()
                    } else {
                        // Pull towards the reported position smoothly and never backwards,
                        // so the lyrics never step back while the song keeps playing.
                        val correction = errorMs * (1.0 - exp(-elapsedMs / CORRECTION_TIME_MS))
                        (projectedPosition + correction).coerceAtLeast(positionMs)
                    }
                } else {
                    projectedPosition
                }
        }
        val maximumPositionMs = if (durationMs > 0L) durationMs.toDouble() else Long.MAX_VALUE.toDouble()
        positionMs = positionMs.coerceIn(0.0, maximumPositionMs)
        previousSampleNanos = sampleTimeNanos
        previousSourcePositionMs = source
        previousSpeed = speed
        wasAdvancing = advancing
        return positionMs.roundToLong()
    }

    private companion object {
        const val NANOS_PER_MILLISECOND = 1_000_000.0
        /** Larger differences are a seek or a stall and are followed at once (was 32 ms). */
        const val SEEK_THRESHOLD_MS = 400L
        const val CORRECTION_TIME_MS = 60.0
    }
}
