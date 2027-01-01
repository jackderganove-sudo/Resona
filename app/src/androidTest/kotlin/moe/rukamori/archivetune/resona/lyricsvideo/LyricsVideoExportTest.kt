/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.lyricsvideo

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import androidx.media3.datasource.DefaultDataSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.lyrics.LyricsEntry
import moe.rukamori.archivetune.lyrics.WordTimestamp
import moe.rukamori.archivetune.resona.karaoke.KaraokeSong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/** Renders a whole video with the device's encoders and looks at the result. */
@RunWith(AndroidJUnit4::class)
class LyricsVideoExportTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** 12 seconds of a tone as WAV. */
    private fun song(file: File) {
        val rate = 44_100
        val size = 12 * rate * 4
        val data = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16)
        data.putShort(1).putShort(2).putInt(rate).putInt(rate * 4).putShort(4).putShort(16)
        data.put("data".toByteArray()).putInt(size)
        for (i in 0 until 12 * rate) {
            val sample = (8_000 * sin(2 * PI * 440 * i / rate)).toInt().toShort()
            data.putShort(sample).putShort(sample)
        }
        file.writeBytes(data.array())
    }

    @Test
    fun rendersVideoWithSound() = runBlocking {
        val folder = File(context.getExternalFilesDir(null), "lyrics-video-test").apply { mkdirs() }
        val wav = File(context.cacheDir, "lyrics-video-test.wav").also(::song)
        // Red at the top and blue at the bottom show whether the picture is upright.
        val cover = File(context.cacheDir, "lyrics-video-test.png")
        createBitmap(600, 600).let { bitmap ->
            for (y in 0 until 600) for (x in 0 until 600) bitmap.setPixel(x, y, if (y < 300) Color.RED else Color.BLUE)
            cover.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val entries =
            listOf(
                LyricsEntry(2_000, "Die erste Zeile ist etwas länger als die anderen"),
                LyricsEntry(
                    4_000,
                    "Hier kommt Wort für Wort",
                    "Hier kommt Wort für Wort".split(" ").mapIndexed { i, word -> WordTimestamp(word, 4 + i * 0.4, 4.4 + i * 0.4) },
                ),
                LyricsEntry(6_500, "Und Schluss"),
            )
        val clip = LyricsVideoClip.of("song", entries, entries.map { it.time }, 0)!!
        val art = LyricsVideoArt.load(context, cover.toUri().toString())
        val sound = LyricsVideoSound(DefaultDataSource.Factory(context), KaraokeSong("song", wav.toUri().toString(), "song"))
        var progress = 0f
        val started = System.nanoTime()
        val uri =
            LyricsVideoExporter.export(context, clip, sound, LyricsVideoPainter(clip, art, "Testlied", "Testband"), art) {
                assertTrue(it >= progress)
                progress = it
            }
        println("rendered ${clip.durationMs} ms in ${(System.nanoTime() - started) / 1_000_000} ms")
        assertEquals(1f, progress, 0.001f)

        val extractor = MediaExtractor().apply { setDataSource(context, uri, null) }
        val formats = (0 until extractor.trackCount).map(extractor::getTrackFormat)
        extractor.release()
        for (type in listOf("video/avc", "audio/mp4a-latm")) {
            val format = formats.single { it.getString(MediaFormat.KEY_MIME) == type }
            assertEquals(type, clip.durationMs / 1_000f, format.getLong(MediaFormat.KEY_DURATION) / 1_000_000f, 0.2f)
        }

        val retriever = MediaMetadataRetriever().apply { setDataSource(context, uri) }
        for (at in listOf(700L, 3_200L, 6_000L)) {
            val picture = retriever.getFrameAtTime(at * 1_000, MediaMetadataRetriever.OPTION_CLOSEST)!!.copy(Bitmap.Config.ARGB_8888, false)
            File(folder, "at-$at.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertEquals(9f / 16f, picture.width / picture.height.toFloat(), 0.01f)
            val top = picture.getPixel(picture.width / 2, picture.height / 20)
            val bottom = picture.getPixel(picture.width / 2, picture.height * 19 / 20)
            assertTrue("top at $at", Color.red(top) > Color.blue(top) + 40)
            assertTrue("bottom at $at", Color.blue(bottom) > Color.red(bottom) + 40)
            // The line being sung is white.
            val bright = (0 until picture.width step 2).sumOf { x ->
                (picture.height * 40 / 100 until picture.height * 50 / 100 step 2).count { y -> Color.green(picture.getPixel(x, y)) > 200 }
            }
            assertTrue("text at $at", bright > 100)
        }
        retriever.release()
        context.contentResolver.delete(uri, null, null)
        Unit
    }
}
