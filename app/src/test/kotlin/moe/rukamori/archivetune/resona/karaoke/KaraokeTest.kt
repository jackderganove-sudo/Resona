package moe.rukamori.archivetune.resona.karaoke

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class KaraokeTest {
    @After
    fun tearDown() {
        KaraokeMix.enabled = false
        KaraokeMix.vocalLevel = 0f
        KaraokeMix.stores.clear()
    }

    private class Tone(override val rate: Int, val frequency: Double) : SongPcm {
        fun at(frame: Long) = (0.4 * sin(2 * PI * frequency * frame / rate)).toFloat()

        override fun read(start: Long, left: FloatArray, right: FloatArray) {
            for (i in left.indices) {
                left[i] = if (start + i < 0) 0f else at(start + i)
                right[i] = left[i] / 2
            }
        }
    }

    @Test
    fun fftMatchesTheDefinition() {
        val n = 96
        val random = Random(1)
        val re = FloatArray(n) { random.nextFloat() - 0.5f }
        val im = FloatArray(n) { random.nextFloat() - 0.5f }
        val a = re.copyOf()
        val b = im.copyOf()
        val fft = KaraokeFft(n)
        fft.transform(a, b, inverse = false)
        for (k in 0 until n) {
            var x = 0.0
            var y = 0.0
            for (t in 0 until n) {
                val w = -2 * PI * k * t / n
                x += re[t] * cos(w) - im[t] * sin(w)
                y += re[t] * sin(w) + im[t] * cos(w)
            }
            assertEquals(x, a[k].toDouble(), 1e-4)
            assertEquals(y, b[k].toDouble(), 1e-4)
        }
        fft.transform(a, b, inverse = true)
        for (t in 0 until n) assertEquals(re[t], a[t] / n, 1e-5f)
    }

    @Test
    fun chunksCoverTheSongWithoutGaps() {
        for (rate in listOf(22_050, 44_100, 48_000)) {
            for (chunk in 0..50) {
                val start = KaraokeGrid.startFrame(chunk, rate)
                assertEquals(chunk, KaraokeGrid.chunkOf(start, rate))
                if (chunk > 0) assertEquals(chunk - 1, KaraokeGrid.chunkOf(start - 1, rate))
            }
        }
    }

    @Test
    fun computesWhatIsHeardNext() {
        val rate = 44_100
        val done = mutableSetOf<Int>()
        fun next(seconds: Double) = KaraokeGrid.nextChunk((seconds * rate).toLong(), rate.toLong(), 10, rate, done::contains)
        assertEquals(0, next(0.0))
        // Two seconds into a 2.8 s chunk with one second of work: too late for this one.
        assertEquals(1, next(2.0))
        done += listOf(1, 2)
        assertEquals(3, next(2.0))
        assertEquals(9, next(27.9))
        done += 9
        assertEquals(-1, next(27.9))
    }

    /** With a network that returns its input everything is "vocals": checks STFT, resampling and seams. */
    @Test
    fun separationKeepsTheSignalAtEveryRate() {
        val separator = ChunkSeparator { input, output -> input.copyInto(output) }
        for (rate in listOf(44_100, 48_000)) {
            val song = Tone(rate, 440.0)
            for (chunk in 1..2) {
                val part = separator.separate(song, chunk)
                assertEquals(KaraokeGrid.startFrame(chunk, rate), part.startFrame)
                assertEquals(KaraokeGrid.startFrame(chunk + 1, rate) - part.startFrame, part.vocalLeft.size.toLong())
                for (i in part.vocalLeft.indices) {
                    val wanted = song.at(part.startFrame + i)
                    assertEquals(wanted * 1.035f, part.vocalLeft[i], 0.002f)
                    assertEquals(wanted / 2 * 1.035f, part.vocalRight[i], 0.002f)
                    assertEquals(wanted, part.vocalLeft[i] + part.musicLeft[i], 1e-5f)
                }
            }
        }
    }

    private val rate = 44_100
    private fun music(frame: Long) = (0.3 * sin(2 * PI * 200 * frame / rate + 3e-9 * frame * frame)).toFloat()
    private fun vocal(frame: Long) = (0.2 * sin(2 * PI * 731.7 * frame / rate + 1e-7 * frame * frame)).toFloat()

    private fun store(vararg chunks: Int): KaraokeStore {
        val store = KaraokeStore(File.createTempFile("karaoke", null), rate, rate * 10L)
        for (chunk in chunks) {
            val start = KaraokeGrid.startFrame(chunk, rate)
            val size = KaraokeGrid.GENERATED
            val music = FloatArray(size) { music(start + it) }
            val vocal = FloatArray(size) { vocal(start + it) }
            store.write(chunk, SeparatedChunk(start, music, music, vocal, vocal))
        }
        return store
    }

    private fun processor(): KaraokeAudioProcessor =
        KaraokeAudioProcessor { "song" }.apply {
            configure(AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
        }

    /** Feeds the original from [from] on and returns the left channel. */
    private fun play(processor: KaraokeAudioProcessor, from: Long, frames: Int): FloatArray {
        val out = FloatArray(frames)
        var done = 0
        while (done < frames) {
            val count = minOf(1024, frames - done)
            val input = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder())
            for (i in 0 until count) {
                val sample = ((music(from + done + i) + vocal(from + done + i)) * 32_768).toInt().toShort()
                input.putShort(sample).putShort(sample)
            }
            input.flip()
            processor.queueInput(input)
            val output = processor.output
            for (i in 0 until count) {
                out[done + i] = output.getShort() / 32_768f
                output.getShort()
            }
            done += count
        }
        return out
    }

    @Test
    fun removesTheVocalsWhereSeparated() {
        KaraokeMix.stores["song"] = store(0, 1)
        KaraokeMix.enabled = true
        val processor = processor()
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val end = KaraokeGrid.startFrame(2, rate).toInt()
        val out = play(processor, 0, end + 4_000)
        for (i in 0 until end - 3_000) assertEquals("frame $i", music(i.toLong()), out[i], 0.001f)
        // The third chunk is missing: original again.
        for (i in end until out.size) assertEquals(music(i.toLong()) + vocal(i.toLong()), out[i], 0.001f)
        // And no jump on the way there.
        for (i in 1 until out.size) assertTrue("step at $i", abs(out[i] - out[i - 1]) < 0.06f)
    }

    @Test
    fun staysUntouchedWhenOff() {
        KaraokeMix.stores["song"] = store(0)
        val processor = processor()
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val out = play(processor, 0, 5_000)
        for (i in out.indices) assertEquals(music(i.toLong()) + vocal(i.toLong()), out[i], 0.0001f)
    }

    @Test
    fun findsTheExactPlaceWhenThePlayersClockIsOff() {
        KaraokeMix.stores["song"] = store(0)
        val processor = processor()
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        // The player says 0, but its audio starts 2112 frames (AAC lead-in) later.
        val lead = 2_112L
        play(processor, lead, 10_240)
        KaraokeMix.enabled = true
        val out = play(processor, lead + 10_240, 10_240)
        for (i in 3_000 until out.size) assertEquals("frame $i", music(lead + 10_240 + i), out[i], 0.001f)
    }

    @Test
    fun usesTheMiddleCores() {
        val pixel = mapOf(0 to 2_649L, 1 to 2_649L, 2 to 3_380L, 3 to 3_380L, 4 to 3_380L, 5 to 3_380L, 6 to 4_110L)
        assertEquals(listOf(2, 3, 4, 5), KaraokeCpu.middle(pixel))
        assertEquals(listOf(4, 5), KaraokeCpu.middle((0..7).associateWith { if (it < 4) 1L else 2L }))
        assertTrue(KaraokeCpu.middle(mapOf(0 to 1L, 1 to 1L)).isEmpty())
    }

    @Test
    fun `the bundled model is complete`() {
        // *.bin is ignored by git as a rule; without its exception the app is built without the weights.
        val hashes =
            mapOf(
                "uvr-mdxnet-9482.param" to "8ae17a882fb75273523a614308f08c3d972e26f1efcbcf9b5b91d752e3d5f202",
                "uvr-mdxnet-9482.bin" to "d272e0b0363fcc5a103c45845ac175a674eeeb5e84d2b73c21937b35f509829c",
            )
        hashes.forEach { (name, expected) ->
            val file = java.io.File("src/main/assets/karaoke/$name")
            assertTrue("$name is missing", file.isFile)
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            assertEquals(name, expected, digest.joinToString("") { "%02x".format(it) })
        }
    }
}
