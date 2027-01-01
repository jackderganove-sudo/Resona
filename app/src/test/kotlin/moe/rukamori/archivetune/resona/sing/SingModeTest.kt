package moe.rukamori.archivetune.resona.sing

import moe.rukamori.archivetune.resona.karaoke.KaraokeGrid
import moe.rukamori.archivetune.resona.karaoke.KaraokeStore
import moe.rukamori.archivetune.resona.karaoke.SeparatedChunk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

class SingModeTest {
    /** A voice-like tone: falling overtones, the first one louder than the base as with many voices. */
    private fun voice(hertz: Double, rate: Int, size: Int, loud: Double = 0.2) = FloatArray(size) { i ->
        val t = 2 * PI * hertz * i / rate
        (loud * (0.6 * sin(t) + sin(2 * t + 0.4) + 0.5 * sin(3 * t + 1) + 0.25 * sin(4 * t))).toFloat()
    }

    private fun hertz(midi: Double) = 440 * 2.0.pow((midi - 69) / 12)

    private fun pitchOf(source: FloatArray, rate: Int): Float {
        val tracker = PitchTracker(rate, 0.003f)
        val reduced = FloatArray(tracker.window)
        tracker.reduce(source, 0, reduced, 0, reduced.size)
        return tracker.pitch(reduced, 0)
    }

    @Test
    fun findsThePitchOfVoices() {
        for (rate in listOf(44_100, 48_000)) {
            for (midi in 40..81) {
                assertEquals("$midi at $rate", midi.toFloat(), pitchOf(voice(hertz(midi.toDouble()), rate, 4_096), rate), 0.15f)
            }
        }
    }

    @Test
    fun hearsNoPitchInNoiseAndSilence() {
        val random = Random(3)
        assertTrue(pitchOf(FloatArray(4_096), 48_000).isNaN())
        assertTrue(pitchOf(voice(220.0, 48_000, 4_096, loud = 0.0005), 48_000).isNaN())
        val found = (0 until 50).count { !pitchOf(FloatArray(4_096) { random.nextFloat() - 0.5f }, 48_000).isNaN() }
        assertTrue("$found of 50", found <= 2)
    }

    @Test
    fun cutsTheCurveIntoNotes() {
        val curve = FloatArray(200) { Float.NaN }
        // With vibrato, a short dropout and one octave slip.
        for (i in 10 until 60) curve[i] = 60f + 0.6f * sin(i * 0.8f)
        curve[30] = Float.NaN
        curve[31] = Float.NaN
        curve[45] = 72f
        for (i in 60 until 90) curve[i] = 64f
        // Too short to be a note.
        for (i in 120 until 123) curve[i] = 50f
        val notes = SingNotes.of(curve)
        assertEquals(notes.toString(), 2, notes.size)
        assertEquals(10, notes[0].start)
        assertEquals(60f, notes[0].pitch, 0.4f)
        assertEquals(64f, notes[1].pitch, 0.01f)
        assertEquals(90, notes[1].end)
        assertTrue(notes[1].start in 58..62)
    }

    @Test
    fun movesOctaveSlipsNextToTheirNeighbours() {
        val curve = FloatArray(100) { if (it in 40 until 50) 74f else 60f + (it / 10) % 2 * 2 }
        val notes = SingNotes.of(curve)
        assertEquals(notes.toString(), 10, notes.size)
        assertTrue(notes.toString(), notes.all { it.pitch in 59f..63f })
    }

    private val notes = listOf(SingNote(0, 250, 60f), SingNote(250, 500, 65f))

    private fun sing(pitch: (Int) -> Float, frames: IntRange = 0 until 1_000): SingStand {
        val score = SingScore(1_000L * FRAME_MS)
        score.sung(frames.first, frames.last + 1, frames.map { it to pitch(it) }.filter { !it.second.isNaN() })
        return score.stand(notes)
    }

    private fun right(frame: Int) = if (frame < 250) 60f else if (frame < 500) 65f else Float.NaN

    @Test
    fun givesPointsForTheRightNotesInAnyOctave() {
        assertEquals(10_000, sing(::right).points)
        assertEquals(10_000, sing({ right(it) - 12 }).points)
        assertEquals(10_000, sing({ right(it) + 24.8f }).points)
        assertEquals(5_000, sing({ right(it) + 1.3f }).points)
        assertEquals(0, sing({ right(it) + 3f }).points)
        assertEquals(0, sing({ Float.NaN }).points)
        // 100 ms late.
        assertTrue(sing({ right((it - 5).coerceAtLeast(0)) }).points > 9_900)
    }

    @Test
    fun onlyWhatWasSungAlongCounts() {
        val half = sing(::right, 0 until 500)
        assertEquals(1f, half.hit, 0f)
        assertEquals(5_155, half.points)
        assertEquals(0, SingScore(20_000).stand(notes).points)
    }

    @Test
    fun aSecondTryReplacesTheFirst() {
        val score = SingScore(20_000)
        score.sung(0, 1_000, emptyList())
        assertEquals(0, score.stand(notes).points)
        score.sung(0, 1_000, (0 until 500).map { it to right(it) })
        assertEquals(10_000, score.stand(notes).points)
    }

    private fun clock(score: SingScore, positionMs: Double, ms: Long, playing: Boolean = true, speed: Float = 1f, shift: Float = 0f) =
        SingClock(score, positionMs, ms * 1_000_000, playing, speed, shift)

    @Test
    fun putsTheVoiceWhereTheSongWas() {
        val score = SingScore(20_000)
        val timeline = SingTimeline()
        timeline.listening(true)
        var ms = 0L
        fun run(until: Long, position: (Long) -> Double, playing: Boolean = true, speed: Float = 1f) {
            while (ms < until) {
                if (ms % 100 == 0L) timeline.clock(clock(score, position(ms), ms, playing, speed, shift = 2f))
                timeline.voice(ms * 1_000_000 + 1, 62f)
                ms += 20
            }
        }
        run(1_000, { 5_000.0 + it })
        // A jump back, then a pause, then faster.
        run(2_000, { 1_000.0 + (it - 1_000) })
        run(3_000, { 2_000.0 }, playing = false)
        run(4_020, { 10_000.0 + (it - 3_000) * 1.5 }, speed = 1.5f)
        assertEquals(60f, score.voiceAt(260), 0.001f)
        assertTrue(score.isCovered(250) && score.isCovered(294))
        assertTrue(score.isCovered(50) && score.isCovered(94))
        assertFalse(score.isCovered(150))
        assertFalse(score.isCovered(100))
        assertTrue((500..570).all(score::isCovered))
        assertFalse(score.isCovered(400))
    }

    @Test
    fun countsNothingWithoutMicrophone() {
        val score = SingScore(20_000)
        val timeline = SingTimeline()
        for (i in 0L..10L) timeline.clock(clock(score, i * 100.0, i * 100))
        timeline.voice(1_100_000_000, 60f)
        assertFalse(score.isCovered(10))
    }

    /** From the separated vocals to full points, across the borders of the pieces. */
    @Test
    fun readsTheNotesOfASong() {
        val rate = 44_100
        val frames = KaraokeGrid.startFrame(3, rate)
        val file = File.createTempFile("sing", "parts")
        val store = KaraokeStore(file, rate, frames)
        val melody = listOf(57.0, 60.0, 64.0, 62.0, 55.0, 69.0, 67.0, 60.0, 59.0)
        val noteFrames = rate * 9 / 10
        for (chunk in 0 until 3) {
            val start = KaraokeGrid.startFrame(chunk, rate)
            val size = (KaraokeGrid.startFrame(chunk + 1, rate) - start).toInt()
            val vocals = FloatArray(size) { i ->
                val at = start + i
                val t = 2 * PI * hertz(melody[(at / noteFrames).toInt().coerceAtMost(melody.size - 1)]) * at / rate
                (0.15 * (sin(t) + 0.8 * sin(2 * t) + 0.4 * sin(3 * t))).toFloat()
            }
            val silence = FloatArray(size)
            store.write(chunk, SeparatedChunk(start, silence, silence, vocals, vocals))
        }
        val run = SingRun("id", "title", frames * 1000 / rate)
        var steps = 0
        while (run.analyseNext(store, 3_000)) steps++
        assertEquals(3, steps)
        assertEquals(run.notes.toString(), melody.size, run.notes.size)
        for ((note, wanted) in run.notes.zip(melody)) assertEquals(wanted.toFloat(), note.pitch, 0.15f)
        run.score.sung(0, run.score.frames, run.notes.flatMap { n -> (n.start until n.end).map { it to n.pitch - 12 } })
        assertEquals(10_000, run.score.stand(run.notes).points)
    }

    @Test
    fun starsFollowThePoints() {
        assertEquals(0, SingScore.stars(0))
        assertEquals(3, SingScore.stars(5_000))
        assertEquals(5, SingScore.stars(10_000))
    }
}
