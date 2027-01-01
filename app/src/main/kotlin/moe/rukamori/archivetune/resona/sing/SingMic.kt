/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.sing

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaRecorder
import android.os.Process
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber

/** Listens with the microphone and hands the sung pitches to the timeline. Nothing is recorded to a file. */
internal object SingMic {
    /** A restart waits until the cancelled run before it has let go of the microphone. */
    private val microphone = Mutex()
    private val wiredMicrophones = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET)

    private val headphones = setOf(
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_HEARING_AID,
    )

    /** Without headphones the microphone hears the song as well. */
    fun headphonesConnected(context: Context): Boolean =
        context.getSystemService(AudioManager::class.java)
            .getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .any { it.type in headphones }

    /** Runs until cancelled; false if the microphone could not be used. Needs RECORD_AUDIO. */
    suspend fun listen(context: Context, timeline: SingTimeline): Boolean =
        microphone.withLock { withContext(Dispatchers.IO) { listenUntilCancelled(context, timeline) } }

    private suspend fun listenUntilCancelled(context: Context, timeline: SingTimeline): Boolean {
        val rate = intArrayOf(48_000, 44_100).firstOrNull { minBuffer(it) > 0 } ?: return false
        val record = open(context, rate) ?: return false
        val priority = Process.getThreadPriority(Process.myTid())
        return try {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) return false
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            timeline.listening(true)
            val tracker = PitchTracker(rate, minLoudness = 0.003f)
            val hop = rate * FRAME_MS / 1000
            val block = FloatArray(hop)
            val reduced = hop / tracker.step
            val samples = FloatArray(maxOf(tracker.window, reduced))
            val stamp = AudioTimestamp()
            var read = 0L
            while (currentCoroutineContext().isActive) {
                val got = record.read(block, 0, hop, AudioRecord.READ_BLOCKING)
                if (got < 0) return false
                if (got < hop) continue
                read += hop
                samples.copyInto(samples, 0, reduced, samples.size)
                tracker.reduce(block, 0, samples, samples.size - reduced, reduced)
                val known = record.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS
                val end = if (known) {
                    stamp.nanoTime + (read - stamp.framePosition) * 1_000_000_000L / rate
                } else {
                    System.nanoTime()
                }
                val middle = end - tracker.window.toLong() * tracker.step * 500_000_000L / rate
                timeline.voice(middle, tracker.pitch(samples, samples.size - tracker.window))
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            Timber.tag("SingMic").w(e, "microphone")
            false
        } finally {
            timeline.listening(false)
            Process.setThreadPriority(priority)
            runCatching { record.stop() }
            record.release()
        }
    }

    private fun minBuffer(rate: Int): Int =
        AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)

    @SuppressLint("MissingPermission")
    private fun open(context: Context, rate: Int): AudioRecord? =
        try {
            val record = AudioRecord(
                // Without automatic gain or noise suppression, which are made for speech and swallow singing.
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_FLOAT,
                maxOf(minBuffer(rate), rate / 5 * 4),
            )
            if (record.state == AudioRecord.STATE_INITIALIZED) {
                // Not the microphone of Bluetooth headphones: that would switch the music to phone quality.
                val inputs = context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_INPUTS)
                (inputs.firstOrNull { it.type in wiredMicrophones } ?: inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC })
                    ?.let { record.preferredDevice = it }
                record
            } else {
                record.release()
                null
            }
        } catch (e: RuntimeException) {
            Timber.tag("SingMic").w(e, "open")
            null
        }
}
