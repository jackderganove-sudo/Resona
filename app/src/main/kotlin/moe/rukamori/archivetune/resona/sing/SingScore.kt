/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.sing

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt

/** One bar: frames [start] until [end] (20 ms each) at [pitch] (MIDI number with fraction). */
internal data class SingNote(val start: Int, val end: Int, val pitch: Float)

/** [points] 0 … 10,000; [hit] = share of the notes heard so far that were hit. */
internal data class SingStand(val points: Int, val hit: Float, val noteFrames: Int)

internal object SingNotes {
    private const val SHORTEST = 5
    private const val BRIDGED_GAP = 3
    private const val SAME_NOTE = 1f
    private const val REMEMBERED = 15
    private const val NEIGHBOURS = 4
    private const val FAR_AWAY = 9f

    /** Cuts the pitch curve of the original vocals into notes; vibrato stays one note. */
    fun of(pitches: FloatArray): List<SingNote> {
        val notes = ArrayList<SingNote>()
        val current = ArrayList<Float>()
        var start = 0
        var last = 0
        var middle = 0f

        fun finish() {
            if (last + 1 - start >= SHORTEST) notes += SingNote(start, last + 1, median(current))
            current.clear()
        }
        for (frame in pitches.indices) {
            val pitch = smoothed(pitches, frame)
            if (pitch.isNaN()) continue
            if (current.isNotEmpty() && (frame - last > BRIDGED_GAP + 1 || abs(pitch - middle) > SAME_NOTE)) finish()
            if (current.isEmpty()) start = frame
            current += pitch
            last = frame
            middle = median(current.subList(max(0, current.size - REMEMBERED), current.size))
        }
        if (current.isNotEmpty()) finish()
        return inOneRange(notes)
    }

    /**
     * Short notes are sometimes read an octave too high or low. Octaves do not matter for the points,
     * so a note far away from its neighbours moves next to them; the bars jump less.
     */
    private fun inOneRange(notes: List<SingNote>): List<SingNote> =
        notes.mapIndexed { index, note ->
            val around = median(notes.subList(max(0, index - NEIGHBOURS), min(notes.size, index + NEIGHBOURS + 1)).map { it.pitch })
            if (abs(note.pitch - around) > FAR_AWAY) note.copy(pitch = nearestOctave(note.pitch, around)) else note
        }

    /** Median of three: single wrong frames (mostly octave slips) disappear. */
    private fun smoothed(pitches: FloatArray, frame: Int): Float {
        val here = pitches[frame]
        if (here.isNaN() || frame == 0 || frame == pitches.size - 1) return here
        val before = pitches[frame - 1]
        val after = pitches[frame + 1]
        if (before.isNaN() || after.isNaN()) return here
        return max(min(before, after), min(max(before, after), here))
    }

    private fun median(values: List<Float>): Float = values.sorted()[values.size / 2]
}

/** [pitch] moved by whole octaves so that it is closest to [reference]: every voice may sing in its own range. */
internal fun nearestOctave(pitch: Float, reference: Float): Float = pitch - 12 * round((pitch - reference) / 12)

/**
 * The own voice along one song, and what it is worth. A note counts while the voice is within one
 * semitone (half within one and a half), up to 120 ms early or late, in any octave. Singing a part again
 * replaces the first try. Parts of the song that were not sung along give no points.
 */
internal class SingScore(durationMs: Long) {
    val frames = (durationMs / FRAME_MS).toInt().coerceAtLeast(1)
    private val voice = FloatArray(frames) { Float.NaN }
    private val covered = BooleanArray(frames)

    /** The voice in frames [from] until [to]; [pitches] holds (frame, pitch) pairs in that range. */
    @Synchronized
    fun sung(from: Int, to: Int, pitches: List<Pair<Int, Float>>) {
        for (frame in from.coerceAtLeast(0) until to.coerceAtMost(frames)) {
            voice[frame] = Float.NaN
            covered[frame] = true
        }
        for ((frame, pitch) in pitches) if (frame in voice.indices) voice[frame] = pitch
    }

    fun voiceAt(frame: Int): Float = if (frame in voice.indices) voice[frame] else Float.NaN

    fun isCovered(frame: Int): Boolean = frame in covered.indices && covered[frame]

    /** Whether at least half of the song was sung along. */
    @Synchronized
    fun mostlyCovered(): Boolean = covered.count { it } * 2 >= frames

    /** 0, 0.5 or 1 for a note of [pitch] sounding in [frame]. */
    fun credit(frame: Int, pitch: Float): Float {
        var best = 0f
        for (at in max(0, frame - TOLERANCE)..min(frames - 1, frame + TOLERANCE)) {
            val sung = voice[at]
            if (sung.isNaN()) continue
            val distance = abs(nearestOctave(sung, pitch) - pitch)
            if (distance <= FULL) return 1f
            if (distance <= HALF) best = 0.5f
        }
        return best
    }

    @Synchronized
    fun stand(notes: List<SingNote>): SingStand {
        var heard = 0
        var hit = 0f
        for (note in notes) {
            for (frame in note.start until min(note.end, frames)) {
                if (!covered[frame]) continue
                heard++
                hit += credit(frame, note.pitch)
            }
        }
        val share = if (heard == 0) 0f else hit / heard
        // The last moments may be missing: the player often moves on a little early.
        val part = min(1f, covered.count { it } / (frames * 0.97f))
        return SingStand((share * part * MOST_POINTS).roundToInt(), share, heard)
    }

    companion object {
        const val MOST_POINTS = 10_000
        private const val TOLERANCE = 6
        private const val FULL = 1f
        private const val HALF = 1.5f

        fun stars(points: Int): Int = listOf(1_500, 3_500, 5_000, 6_500, 8_000).count { points >= it }
    }
}

/** Where the song was at one moment ([nanos] = System.nanoTime). */
internal data class SingClock(
    val score: SingScore,
    val positionMs: Double,
    val nanos: Long,
    val playing: Boolean,
    val speed: Float,
    /** Semitones by which the player shifts the song. */
    val shift: Float,
)

/**
 * Brings microphone and player together: the voice is stamped with the time it was recorded, and goes to
 * the place the song had then. Pauses and jumps in between are left out.
 */
internal class SingTimeline {
    private val clocks = ArrayDeque<SingClock>()
    private val voices = ArrayDeque<Pair<Long, Float>>()
    private var listening = false

    @Synchronized
    fun listening(on: Boolean) {
        listening = on
        clocks.clear()
        voices.clear()
    }

    @Synchronized
    fun clock(now: SingClock) {
        if (!listening) return
        clocks.addLast(now)
        if (clocks.size > 100) clocks.removeFirst()
    }

    /** One look at the voice, NaN = nothing sung. */
    @Synchronized
    fun voice(nanos: Long, pitch: Float) {
        if (!listening) return
        voices.addLast(nanos to pitch)
        while (clocks.size >= 2 && clocks[1].nanos <= nanos) commit(clocks.removeFirst(), clocks.first())
        if (clocks.isEmpty()) voices.clear()
    }

    private fun commit(from: SingClock, to: SingClock) {
        while (voices.isNotEmpty() && voices.first().first < from.nanos) voices.removeFirst()
        val between = ArrayList<Pair<Int, Float>>()
        val length = (to.nanos - from.nanos).toDouble()
        val way = to.positionMs - from.positionMs
        var heard = false
        while (voices.isNotEmpty() && voices.first().first < to.nanos) {
            val (nanos, pitch) = voices.removeFirst()
            heard = true
            val position = from.positionMs + way * ((nanos - from.nanos) / length)
            if (!pitch.isNaN()) between += (position / FRAME_MS).toInt() to pitch - from.shift
        }
        val smooth = from.playing && to.playing && from.score === to.score &&
            abs(way - length / 1e6 * from.speed) < MOST_DRIFT_MS
        if (!heard || !smooth) return
        from.score.sung((from.positionMs / FRAME_MS).toInt(), (to.positionMs / FRAME_MS).toInt(), between)
    }

    private companion object {
        const val MOST_DRIFT_MS = 80.0
    }
}
