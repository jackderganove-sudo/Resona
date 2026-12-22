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
import java.nio.ByteBuffer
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
 * Decodes a song from [startUs] on into a scratch file, without ever seeking again: time stamps
 * after a seek are only accurate to a few samples, so two stretches would not join cleanly.
 */
internal class SongDecoder(source: MediaDataSource, scratch: File, maxSeconds: Int, startUs: Long) : SongPcm, Closeable {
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

    /** The song is decoded from frame [first] up to, not including, [decoded]. */
    var first = 0L
        private set
    var decoded = 0L
        private set
    private var started = false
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
            if (startUs > 0) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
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
            // An estimate until the first samples arrive with their exact time.
            first = startUs * rate / 1_000_000L
            decoded = first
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
        // Fill every free buffer, so that the decoder never waits for the next packet.
        while (!inputDone) {
            val index = codec.dequeueInputBuffer(0)
            if (index < 0) break
            val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
            if (size < 0) {
                codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                inputDone = true
            } else {
                codec.queueInputBuffer(index, 0, size, extractor.sampleTime.coerceAtLeast(0), 0)
                extractor.advance()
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

    private fun store(buffer: ByteBuffer) {
        val target = data ?: return
        if (!started) {
            started = true
            first = (info.presentationTimeUs * rate + 500_000L) / 1_000_000L
            decoded = first
        }
        buffer.order(ByteOrder.nativeOrder())
        buffer.position(info.offset)
        buffer.limit(info.offset + info.size)
        val samples = if (float) {
            FloatArray(info.size / 4).also { buffer.asFloatBuffer().get(it) }
                .let { source -> ShortArray(source.size) { (source[it] * 32_768f).toInt().coerceIn(-32_768, 32_767).toShort() } }
        } else {
            ShortArray(info.size / 2).also { buffer.asShortBuffer().get(it) }
        }
        val stereo = if (channels == 2) samples else ShortArray(samples.size * 2) { samples[it / 2] }
        val frames = minOf(stereo.size / 2L, capacity - decoded).toInt()
        if (frames <= 0) return
        val view = target.duplicate().order(ByteOrder.nativeOrder())
        view.position((decoded * 4).toInt())
        view.asShortBuffer().put(stereo, 0, frames * 2)
        decoded += frames
    }

    override fun read(start: Long, left: FloatArray, right: FloatArray) {
        val source = data ?: return
        left.fill(0f)
        right.fill(0f)
        val from = start.coerceIn(first, decoded)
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
