package dev.jackderganove.resona.desktop

import dev.jackderganove.resona.desktop.mpv.LibMpv
import dev.jackderganove.resona.desktop.mpv.MpvMissingException
import dev.jackderganove.resona.desktop.mpv.MpvPlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.sin

/** Plays a generated 3-second sine WAV through the real libmpv (null audio output). Skipped without libmpv. */
class MpvPlayerTest {
    private fun sineWav(seconds: Int): File {
        val rate = 44_100
        val pcm = ByteBuffer.allocate(rate * seconds * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until rate * seconds) pcm.putShort((sin(2 * PI * 440 * i / rate) * 8000).toInt().toShort())
        val out = ByteArrayOutputStream()
        fun le32(v: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
        fun le16(v: Int) = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array()
        val data = pcm.array()
        out.write("RIFF".toByteArray()); out.write(le32(36 + data.size)); out.write("WAVEfmt ".toByteArray())
        out.write(le32(16)); out.write(le16(1)); out.write(le16(1)); out.write(le32(rate)); out.write(le32(rate * 2))
        out.write(le16(2)); out.write(le16(16)); out.write("data".toByteArray()); out.write(le32(data.size)); out.write(data)
        return Files.createTempFile("sine", ".wav").toFile().apply { writeBytes(out.toByteArray()) }
    }

    @Test
    fun playsFileToTheEnd() {
        val loaded = CountDownLatch(1)
        val ended = CountDownLatch(1)
        var duration = 0.0
        var maxPos = 0.0
        var endReason = -1
        val listener =
            object : MpvPlayer.Listener {
                override fun onFileLoaded() = loaded.countDown()

                override fun onDuration(seconds: Double) {
                    duration = seconds
                }

                override fun onPosition(seconds: Double) {
                    maxPos = maxOf(maxPos, seconds)
                }

                override fun onEndFile(reason: Int, error: Int) {
                    endReason = reason
                    ended.countDown()
                }
            }
        val player =
            try {
                MpvPlayer(listener, listOf("ao" to "null", "ytdl" to "no"))
            } catch (e: MpvMissingException) {
                assumeTrue("libmpv not installed", false)
                return
            }
        player.use {
            it.load(sineWav(3).absolutePath)
            assertTrue("file loaded", loaded.await(10, TimeUnit.SECONDS))
            assertTrue("reached the end", ended.await(15, TimeUnit.SECONDS))
        }
        assertEquals(LibMpv.END_REASON_EOF, endReason)
        assertEquals(3.0, duration, 0.1)
        assertTrue("position advanced ($maxPos)", maxPos > 2.0)
    }
}
