/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.lyricsvideo

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.resona.karaoke.KaraokeSong
import moe.rukamori.archivetune.resona.karaoke.PlayerMediaDataSource
import moe.rukamori.archivetune.resona.karaoke.SongDecoder
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Where the sound of the video comes from: the song and the player's own data sources. */
@OptIn(UnstableApi::class)
class LyricsVideoSound internal constructor(internal val factory: DataSource.Factory, internal val song: KaraokeSong)

/** Renders a lyrics passage with its sound into an MP4. Everything happens on the phone. */
@OptIn(UnstableApi::class)
object LyricsVideoExporter {
    private const val FPS = 30
    private const val AUDIO_BITRATE = 192_000
    private const val LONGEST_SONG_SECONDS = 60 * 60
    private const val TIMEOUT_US = 10_000L
    private const val STUCK_NS = 15_000_000_000L

    /** Full HD first; a few older encoders only manage the smaller size in portrait. */
    private val sizes = listOf(Triple(1080, 1920, 10_000_000), Triple(720, 1280, 5_000_000))

    /** Returns the finished video, ready to share; on Android 10 and later it is also in the gallery. */
    suspend fun export(
        context: Context,
        clip: LyricsVideoClip,
        sound: LyricsVideoSound,
        painter: LyricsVideoPainter,
        art: LyricsVideoArt,
        onProgress: (Float) -> Unit,
    ): Uri =
        withContext(Dispatchers.IO) {
            val folder = File(context.cacheDir, "lyrics-video")
            // Videos of earlier shares; on old Android versions the other app reads them from here.
            folder.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 3_600_000L) it.delete() }
            folder.mkdirs()
            val file = File(folder, "resona-lyrics-${System.currentTimeMillis()}.mp4")
            val check = { ensureActive() }
            try {
                val audio = encodeSound(loadSound(sound, clip, folder, check), check)
                onProgress(0.1f)
                writeVideo(file, clip, painter, art, audio, check) { onProgress(0.1f + 0.9f * it) }
                check()
                publish(context, file)
            } catch (e: Throwable) {
                file.delete()
                throw e
            }
        }

    private class Sound(val rate: Int, val left: FloatArray, val right: FloatArray)

    private fun loadSound(sound: LyricsVideoSound, clip: LyricsVideoClip, folder: File, check: () -> Unit): Sound {
        val source = PlayerMediaDataSource(sound.factory, sound.song.uri, sound.song.key)
        val startUs = (clip.startMs - 1_000).coerceAtLeast(0) * 1_000
        try {
            return SongDecoder(source, File(folder, "pcm"), LONGEST_SONG_SECONDS, startUs).use { decoder ->
                val start = clip.startMs * decoder.rate / 1_000
                val frames = (clip.durationMs * decoder.rate / 1_000).toInt()
                decoder.decodeTo(start + frames) {
                    check()
                    true
                }
                if (decoder.decoded <= start) throw IOException("no sound at ${clip.startMs} ms")
                val left = FloatArray(frames)
                val right = FloatArray(frames)
                decoder.read(start, left, right)
                // AAC encoders know these two rates everywhere.
                val rate = if (decoder.rate == 44_100) 44_100 else 48_000
                Sound(rate, LyricsVideoAudio.resample(left, decoder.rate, rate), LyricsVideoAudio.resample(right, decoder.rate, rate)).also {
                    LyricsVideoAudio.fade(it.left, rate)
                    LyricsVideoAudio.fade(it.right, rate)
                }
            }
        } finally {
            source.close()
        }
    }

    private class Packet(val data: ByteArray, val timeUs: Long, val flags: Int)

    private class EncodedSound(val format: MediaFormat, val packets: List<Packet>)

    private fun encodeSound(sound: Sound, check: () -> Unit): EncodedSound {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sound.rate, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val info = MediaCodec.BufferInfo()
            val packets = mutableListOf<Packet>()
            var outputFormat: MediaFormat? = null
            var frame = 0
            var inputDone = false
            var lastProgress = System.nanoTime()
            while (true) {
                check()
                if (!inputDone) {
                    val index = codec.dequeueInputBuffer(0)
                    if (index >= 0) {
                        val buffer = codec.getInputBuffer(index)!!.order(ByteOrder.nativeOrder())
                        buffer.clear()
                        val count = minOf(buffer.remaining() / 4, sound.left.size - frame)
                        for (i in frame until frame + count) {
                            buffer.putShort(LyricsVideoAudio.toPcm16(sound.left[i]))
                            buffer.putShort(LyricsVideoAudio.toPcm16(sound.right[i]))
                        }
                        val timeUs = frame * 1_000_000L / sound.rate
                        frame += count
                        inputDone = frame >= sound.left.size
                        codec.queueInputBuffer(index, 0, count * 4, timeUs, if (inputDone) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        lastProgress = System.nanoTime()
                    }
                }
                val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    outputFormat = codec.outputFormat
                } else if (index >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val data = ByteArray(info.size)
                        codec.getOutputBuffer(index)!!.apply { position(info.offset) }.get(data)
                        packets += Packet(data, info.presentationTimeUs.coerceAtLeast(0), info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    }
                    codec.releaseOutputBuffer(index, false)
                    lastProgress = System.nanoTime()
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                } else if (System.nanoTime() - lastProgress > STUCK_NS) {
                    throw IOException("sound encoder stuck")
                }
            }
            return EncodedSound(outputFormat ?: throw IOException("no sound format"), packets)
        } finally {
            codec.release()
        }
    }

    private fun writeVideo(
        file: File,
        clip: LyricsVideoClip,
        painter: LyricsVideoPainter,
        art: LyricsVideoArt,
        sound: EncodedSound,
        check: () -> Unit,
        onProgress: (Float) -> Unit,
    ) {
        var refused: Exception? = null
        for ((width, height, bitrate) in sizes) {
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            try {
                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                try {
                    codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                } catch (e: IllegalArgumentException) {
                    refused = e
                    continue
                } catch (e: IllegalStateException) {
                    // Includes MediaCodec.CodecException.
                    refused = e
                    continue
                }
                render(codec, width, height, file, clip, painter, art, sound, check, onProgress)
                return
            } finally {
                codec.release()
            }
        }
        throw IOException("no video encoder", refused)
    }

    private fun render(
        codec: MediaCodec,
        width: Int,
        height: Int,
        file: File,
        clip: LyricsVideoClip,
        painter: LyricsVideoPainter,
        art: LyricsVideoArt,
        sound: EncodedSound,
        check: () -> Unit,
        onProgress: (Float) -> Unit,
    ) {
        val surface = codec.createInputSurface()
        var gl: LyricsVideoGl? = null
        var output: Output? = null
        try {
            gl = LyricsVideoGl(surface, width, height, art.background)
            codec.start()
            output = Output(codec, file, sound)
            val picture = createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(picture).apply { scale(width / LyricsVideoPainter.WIDTH, height / LyricsVideoPainter.HEIGHT) }
            val frames = (clip.durationMs * FPS / 1_000).toInt().coerceAtLeast(1)
            for (frame in 0 until frames) {
                check()
                val songMs = clip.startMs + frame * 1_000L / FPS
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                painter.drawText(canvas, songMs)
                gl.draw(picture, painter.backgroundView(songMs), frame * 1_000_000_000L / FPS)
                output.drain(end = false, check)
                onProgress((frame + 1f) / frames)
            }
            codec.signalEndOfInputStream()
            output.drain(end = true, check)
            output.finish()
        } finally {
            output?.close()
            gl?.close()
            surface.release()
        }
    }

    /** Writes the encoder's pictures and the finished sound into the file, in the order of their time. */
    private class Output(private val codec: MediaCodec, file: File, private val sound: EncodedSound) {
        private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        private val info = MediaCodec.BufferInfo()
        private val soundInfo = MediaCodec.BufferInfo()
        private var videoTrack = -1
        private var soundTrack = -1
        private var nextPacket = 0

        fun drain(end: Boolean, check: () -> Unit) {
            val deadline = System.nanoTime() + STUCK_NS
            while (true) {
                check()
                val index = codec.dequeueOutputBuffer(info, if (end) TIMEOUT_US else 0)
                when {
                    index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!end) return
                        if (System.nanoTime() > deadline) throw IOException("video encoder stuck")
                    }

                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        videoTrack = muxer.addTrack(codec.outputFormat)
                        soundTrack = muxer.addTrack(sound.format)
                        muxer.start()
                    }

                    index >= 0 -> {
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            if (videoTrack < 0) throw IOException("no video format")
                            writeSound(info.presentationTimeUs)
                            muxer.writeSampleData(videoTrack, codec.getOutputBuffer(index)!!, info)
                        }
                        codec.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        }

        private fun writeSound(untilUs: Long) {
            while (nextPacket < sound.packets.size && sound.packets[nextPacket].timeUs <= untilUs) {
                val packet = sound.packets[nextPacket++]
                soundInfo.set(0, packet.data.size, packet.timeUs, packet.flags)
                muxer.writeSampleData(soundTrack, ByteBuffer.wrap(packet.data), soundInfo)
            }
        }

        /** Throws if the file could not be completed. */
        fun finish() {
            writeSound(Long.MAX_VALUE)
            muxer.stop()
        }

        fun close() {
            muxer.release()
        }
    }

    private fun publish(context: Context, file: File): Uri {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return FileProvider.getUriForFile(context, "${context.packageName}.FileProvider", file)
        }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Resona")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: throw IOException("gallery refused the video")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("gallery refused the video")).use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }.onFailure { Timber.w(it) }
            throw e
        }
        file.delete()
        return uri
    }
}
