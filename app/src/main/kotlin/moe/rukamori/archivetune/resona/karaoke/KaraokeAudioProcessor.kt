/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.karaoke

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Plays the separated song instead of the original wherever it is finished, with the vocals
 * at the chosen level. First in the chain, so it sees the song's own time line. Both parts
 * come from the store, so they always fit together; the original is only faded out and in
 * where karaoke starts, stops or the computation is not far enough yet.
 */
@OptIn(UnstableApi::class)
internal class KaraokeAudioProcessor(
    private val mediaIdOf: (AudioProcessor.StreamMetadata) -> String? = { mediaIdOf(it.timeline, it.periodUid) },
) : BaseAudioProcessor() {
    private var mediaId: String? = null
    private var positionUs = 0L
    private var framesSinceFlush = 0L

    /** 0 = original … 1 = separated song. */
    private var blend = 0f
    private var level = 1f

    /** Frames between the player's time line and the store's (encoder lead-in, rounding after a seek). */
    private var shift = 0L
    private var aligned = false

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> inputAudioFormat
            else -> AudioFormat.NOT_SET
        }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        super.onFlush(streamMetadata)
        mediaId = mediaIdOf(streamMetadata)
        positionUs = streamMetadata.positionOffsetUs
        framesSinceFlush = 0L
        shift = 0L
        aligned = false
        // After a seek or song change there is nothing to fade from.
        blend = if (separatedAt(storeOrNull(), positionFrame())) 1f else 0f
        level = KaraokeMix.vocalLevel
    }

    override fun onReset() {
        mediaId = null
        positionUs = 0L
        framesSinceFlush = 0L
        blend = 0f
    }

    private fun positionFrame(): Long {
        val rate = inputAudioFormat.sampleRate.coerceAtLeast(1).toLong()
        return Math.floorDiv(positionUs * rate + 500_000L, 1_000_000L) + framesSinceFlush + shift
    }

    private fun storeOrNull(): KaraokeStore? =
        mediaId?.let { KaraokeMix.stores[it] }?.takeIf { it.rate == inputAudioFormat.sampleRate && inputAudioFormat.channelCount in 1..2 }

    private fun separatedAt(store: KaraokeStore?, frame: Long): Boolean =
        KaraokeMix.enabled && store != null && store.isFrameReady(frame)

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val output = replaceOutputBuffer(remaining)
        val format = inputAudioFormat
        val channels = format.channelCount.coerceAtLeast(1)
        val float = format.encoding == C.ENCODING_PCM_FLOAT
        val frames = remaining / (channels * if (float) 4 else 2)
        val store = storeOrNull()
        if (store == null || (!KaraokeMix.enabled && blend == 0f)) {
            blend = 0f
            level = KaraokeMix.vocalLevel
            output.put(inputBuffer)
        } else {
            mix(store, inputBuffer, output, frames, channels, float)
        }
        inputBuffer.position(inputBuffer.limit())
        framesSinceFlush += frames
        output.flip()
    }

    private fun mix(store: KaraokeStore, input: ByteBuffer, output: ByteBuffer, frames: Int, channels: Int, float: Boolean) {
        if (!aligned) align(store, input, frames, channels, float)
        val first = positionFrame()
        val fadeFrames = (store.rate * FADE_SECONDS).toInt().coerceAtLeast(1)
        val step = 1f / fadeFrames
        val wantedLevel = KaraokeMix.vocalLevel
        val enabled = KaraokeMix.enabled
        // Chunk borders are far apart: look the readiness up once per short run of frames.
        var here = false
        var ahead = false
        for (i in 0 until frames) {
            val frame = first + i
            if (i % CHECK_FRAMES == 0) {
                here = store.isFrameReady(frame) && store.isFrameReady(minOf(frame + CHECK_FRAMES, store.frames - 1))
                val later = minOf(frame + fadeFrames + CHECK_FRAMES, store.frames - 1)
                ahead = here && store.isFrameReady(later)
            }
            val target = if (enabled && ahead) 1f else 0f
            blend = when {
                !here || frame >= store.frames -> 0f
                blend < target -> minOf(1f, blend + step)
                blend > target -> maxOf(0f, blend - step)
                else -> blend
            }
            // Heard from here on: a later correction would jump.
            if (blend == 1f) aligned = true
            level = when {
                level < wantedLevel -> minOf(wantedLevel, level + step)
                level > wantedLevel -> maxOf(wantedLevel, level - step)
                else -> level
            }
            for (channel in 0 until channels) {
                val original = if (float) input.getFloat() else input.getShort() / 32_768f
                val value = if (blend == 0f) {
                    original
                } else {
                    val separated = if (channels == 1) {
                        (store.sample(frame, 0, level) + store.sample(frame, 1, level)) / 2
                    } else {
                        store.sample(frame, channel, level)
                    }
                    original + (separated - original) * blend
                }
                if (float) {
                    output.putFloat(value)
                } else {
                    output.putShort((value * 32_768f).roundToInt().coerceIn(-32_768, 32_767).toShort())
                }
            }
        }
    }

    /**
     * Finds the exact place of this audio in the store. Both parts together are the original, so
     * the right offset matches almost perfectly; then fading between the two is inaudible.
     */
    private fun align(store: KaraokeStore, input: ByteBuffer, frames: Int, channels: Int, float: Boolean) {
        if (frames < ALIGN_FRAMES) return
        val reach = store.rate * ALIGN_REACH_MS / 1000
        val expected = positionFrame()
        val from = maxOf(0L, expected - reach)
        val to = minOf(store.frames - ALIGN_FRAMES, expected + reach)
        if (from > to || !store.isFrameReady(from) || !store.isFrameReady(to + ALIGN_FRAMES - 1)) return
        val stride = channels * if (float) 4 else 2
        val start = input.position()
        var loudness = 0f
        for (i in 0 until ALIGN_FRAMES) {
            val at = start + i * stride
            probe[i] = if (float) input.getFloat(at) else input.getShort(at) / 32_768f
            loudness += abs(probe[i])
        }
        // Silence fits everywhere: wait for the next buffer.
        if (loudness < ALIGN_FRAMES * 0.002f) return
        var best = loudness * 0.2f
        for (candidate in from..to) {
            var error = 0f
            var i = 0
            while (i < ALIGN_FRAMES && error < best) {
                error += abs(probe[i] - store.sample(candidate + i, 0, 1f))
                i++
            }
            if (error < best) {
                best = error
                shift = candidate - expected
            }
        }
        aligned = true
    }

    private val probe = FloatArray(ALIGN_FRAMES)

    companion object {
        private const val ALIGN_FRAMES = 256
        private const val ALIGN_REACH_MS = 60
        private const val FADE_SECONDS = 0.04f
        private const val CHECK_FRAMES = 64

        fun mediaIdOf(timeline: Timeline, periodUid: Any?): String? {
            if (timeline.isEmpty || periodUid == null) return null
            val index = timeline.getIndexOfPeriod(periodUid)
            if (index == C.INDEX_UNSET) return null
            val window = timeline.getPeriod(index, Timeline.Period()).windowIndex
            return timeline.getWindow(window, Timeline.Window()).mediaItem.mediaId
        }
    }
}
