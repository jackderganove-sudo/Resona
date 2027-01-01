/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.karaoke

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicIntegerArray
import kotlin.math.roundToInt

/**
 * The separated song in a memory-mapped scratch file: per frame music L/R and vocals L/R as
 * 16-bit samples. The worker writes whole chunks, the audio thread reads the finished ones.
 */
internal class KaraokeStore(file: File, val rate: Int, val frames: Long) {
    val chunks = KaraokeGrid.chunkCount(frames, rate)
    private val done = AtomicIntegerArray(chunks.coerceAtLeast(1))
    private val data: MappedByteBuffer

    init {
        val size = frames * FRAME_BYTES
        require(size in 1..Int.MAX_VALUE.toLong()) { "song too long" }
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { access ->
            access.setLength(size)
            data = access.channel.map(FileChannel.MapMode.READ_WRITE, 0, size)
        }
        data.order(ByteOrder.nativeOrder())
        // The mapping keeps the space; without a name nothing is left behind when the app dies.
        file.delete()
    }

    fun isReady(chunk: Int): Boolean = chunk in 0 until chunks && done.get(chunk) == 1

    fun isFrameReady(frame: Long): Boolean = frame in 0 until frames && isReady(KaraokeGrid.chunkOf(frame, rate))

    fun write(chunk: Int, part: SeparatedChunk) {
        val count = minOf(part.musicLeft.size.toLong(), frames - part.startFrame).toInt()
        val samples = ShortArray(count * 4)
        var at = 0
        for (i in 0 until count) {
            samples[at] = pcm(part.musicLeft[i])
            samples[at + 1] = pcm(part.musicRight[i])
            samples[at + 2] = pcm(part.vocalLeft[i])
            samples[at + 3] = pcm(part.vocalRight[i])
            at += 4
        }
        val target = data.duplicate().order(ByteOrder.nativeOrder())
        target.position((part.startFrame * FRAME_BYTES).toInt())
        target.asShortBuffer().put(samples)
        done.set(chunk, 1)
    }

    /** Music plus vocals at [level] (0 … 1) for one frame and channel (0 = left, 1 = right). */
    fun sample(frame: Long, channel: Int, level: Float): Float {
        val at = (frame * FRAME_BYTES).toInt() + channel * 2
        return (data.getShort(at) + data.getShort(at + 4) * level) / SCALE
    }

    /** The vocals alone in mono from frame [start] on; silence outside the song. */
    fun readVocals(start: Long, target: FloatArray) {
        for (i in target.indices) {
            val frame = start + i
            target[i] = if (frame in 0 until frames) {
                val at = (frame * FRAME_BYTES).toInt()
                (data.getShort(at + 4) + data.getShort(at + 6)) / (2 * SCALE)
            } else {
                0f
            }
        }
    }

    private fun pcm(value: Float): Short = (value * SCALE).roundToInt().coerceIn(-32_768, 32_767).toShort()

    companion object {
        const val FRAME_BYTES = 8
        private const val SCALE = 32_768f
    }
}

/** What the audio thread needs to know; written by [ResonaKaraoke]. */
internal object KaraokeMix {
    val stores = ConcurrentHashMap<String, KaraokeStore>()

    @Volatile
    var enabled = false

    /** Loudness of the vocals, 0 (gone) … 1 (as recorded). */
    @Volatile
    var vocalLevel = 0f
}
