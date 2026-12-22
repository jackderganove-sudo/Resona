/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.karaoke

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/** Lets the platform's MediaExtractor read a song through the player's own data source (cache, file or stream). */
@OptIn(UnstableApi::class)
internal class PlayerMediaDataSource(
    private val factory: DataSource.Factory,
    private val uri: String,
    private val key: String,
) : MediaDataSource() {
    private var source: DataSource? = null
    private var next = 0L
    private var length = -1L

    /** The song could not be loaded (network, blocked stream); it may work later. */
    @Volatile
    var loadFailed = false
        private set

    override fun getSize(): Long {
        if (source == null && length < 0) open(0)
        return length
    }

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (length in 0..position) return -1
        if (source == null || position != next) open(position)
        val read = loading { source?.read(buffer, offset, size) } ?: return -1
        if (read == C.RESULT_END_OF_INPUT) return -1
        next += read
        return read
    }

    private fun open(position: Long) {
        close()
        val created = factory.createDataSource()
        source = created
        val remaining = loading { created.open(DataSpec.Builder().setUri(uri.toUri()).setPosition(position).setKey(key).build()) }
        if (remaining != C.LENGTH_UNSET.toLong()) length = position + remaining
        next = position
    }

    private inline fun <T> loading(block: () -> T): T =
        try {
            block()
        } catch (e: IOException) {
            loadFailed = true
            throw e
        }

    override fun close() {
        source?.let { runCatching { it.close() } }
        source = null
    }
}

/**
 * Decodes a song from its beginning into a scratch file. Always from the start and never by
 * seeking: time stamps after a seek are only accurate to a few samples, which would click at
 * the seams. Decoding is far faster than playback, so this costs a second or two.
 */
internal class SongDecoder(source: MediaDataSource, scratch: File, maxSeconds: Int) : SongPcm, Closeable {
    class UnsupportedException(message: String) : Exception(message)

    private val extractor = MediaExtractor()
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var channels: Int
    private var float = false
    private var inputDone = false
    private var data: MappedByteBuffer? = null

    override val rate: Int

    /** Upper limit until [finished], then the real length. */
    val capacity: Long

    /** Frames decoded so far. */
    var decoded = 0L
        private set
    var finished = false
        private set

    init {
        var created: MediaCodec? = null
        try {
            extractor.setDataSource(source)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw UnsupportedException("no audio track")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            if (durationUs <= 0 || durationUs > maxSeconds * 1_000_000L) throw UnsupportedException("length $durationUs us")
            // Keep the encoder's lead-in: the player counts it too when it starts in the middle.
            format.setInteger(MediaFormat.KEY_ENCODER_DELAY, 0)
            format.setInteger(MediaFormat.KEY_ENCODER_PADDING, 0)
            created = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            created.configure(format, null, null, 0)
            created.start()
            codec = created
            channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var outputRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            // The decoder has the last word on the rate (HE-AAC doubles it), so wait for its format.
            while (!finished && !step { outputRate = it }) Unit
            rate = outputRate
            capacity = (durationUs / 1_000_000.0 * rate).toLong() + rate
            scratch.parentFile?.mkdirs()
            RandomAccessFile(scratch, "rw").use { access ->
                access.setLength(capacity * 4)
                data = access.channel.map(FileChannel.MapMode.READ_WRITE, 0, capacity * 4).also { it.order(ByteOrder.nativeOrder()) }
            }
            scratch.delete()
        } catch (e: Throwable) {
            created?.release()
            extractor.release()
            throw e
        }
    }

    /** Decodes until [frame] is available or the song ends; [keepGoing] = false stops early. */
    fun decodeTo(frame: Long, keepGoing: () -> Boolean) {
        while (!finished && decoded < frame && keepGoing()) step {}
    }

    /** One round of the codec; true once the output format is known. */
    private fun step(onRate: (Int) -> Unit): Boolean {
        if (!inputDone) {
            val index = codec.dequeueInputBuffer(0)
            if (index >= 0) {
                val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                if (size < 0) {
                    codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inputDone = true
                } else {
                    codec.queueInputBuffer(index, 0, size, extractor.sampleTime.coerceAtLeast(0), 0)
                    extractor.advance()
                }
            }
        }
        val index = codec.dequeueOutputBuffer(info, 2_000)
        if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            val format = codec.outputFormat
            channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            if (channels !in 1..2) throw UnsupportedException("$channels channels")
            float = format.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
            onRate(format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
            return true
        }
        if (index >= 0) {
            if (info.size > 0) store(codec.getOutputBuffer(index)!!)
            codec.releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) finished = true
        }
        return false
    }

    private fun store(buffer: java.nio.ByteBuffer) {
        val target = data ?: return
        buffer.order(ByteOrder.nativeOrder())
        buffer.position(info.offset)
        buffer.limit(info.offset + info.size)
        val frames = info.size / (channels * if (float) 4 else 2)
        repeat(frames) {
            var left: Short = 0
            var right: Short = 0
            for (channel in 0 until channels) {
                val value = if (float) {
                    (buffer.getFloat() * 32_768f).toInt().coerceIn(-32_768, 32_767).toShort()
                } else {
                    buffer.getShort()
                }
                if (channel == 0) left = value
                right = value
            }
            if (decoded < capacity) {
                val at = (decoded * 4).toInt()
                target.putShort(at, left)
                target.putShort(at + 2, right)
                decoded++
            }
        }
    }

    override fun read(start: Long, left: FloatArray, right: FloatArray) {
        val source = data ?: return
        left.fill(0f)
        right.fill(0f)
        val from = start.coerceIn(0, decoded)
        val to = (start + left.size).coerceIn(from, decoded)
        val samples = ShortArray(((to - from) * 2).toInt())
        val view = source.duplicate().order(ByteOrder.nativeOrder())
        view.position((from * 4).toInt())
        view.asShortBuffer().get(samples)
        val offset = (from - start).toInt()
        for (i in 0 until samples.size / 2) {
            left[offset + i] = samples[2 * i] / 32_768f
            right[offset + i] = samples[2 * i + 1] / 32_768f
        }
    }

    /** Frees the decoder; what was decoded can still be read. */
    override fun close() {
        runCatching { codec.release() }
        runCatching { extractor.release() }
    }
}
