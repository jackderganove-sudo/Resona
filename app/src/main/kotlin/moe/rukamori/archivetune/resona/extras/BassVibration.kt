/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.extras

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import moe.rukamori.archivetune.playback.PlayerConnection
import moe.rukamori.archivetune.resona.ResonaBassMeter
import moe.rukamori.archivetune.utils.rememberPreference

/** Picks the single beats out of the bass level (0…1, see [moe.rukamori.archivetune.resona.BassEnvelope]). */
class BassBeats {
    private var lowest = 0f
    private var lastBeatMs = Long.MIN_VALUE / 2

    /** The strength (0…1) of a beat that starts now, or null. */
    fun onLevel(level: Float, nowMs: Long): Float? {
        lowest = minOf(lowest, level)
        // The level sinks slowly after a beat, so the next one counts from where it has sunk to.
        if (level < QUIET || level - lowest < RISE || nowMs - lastBeatMs < PAUSE_MS) return null
        lowest = level
        lastBeatMs = nowMs
        return level.coerceAtMost(1f)
    }

    companion object {
        const val QUIET = 0.3f
        const val RISE = 0.25f
        const val PAUSE_MS = 110L
    }
}

/**
 * The bass of the playing song as a fine tap in the hand. Only while Resona is open on the screen,
 * so a phone in the pocket stays still. Silent without own playback (streaming to another device)
 * and with the bit-perfect USB output, which nothing can listen in on.
 */
@Composable
fun BassVibration(connection: PlayerConnection) {
    val enabled by rememberPreference(BassVibrationKey, false)
    val playing by connection.isPlaying.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    if (!enabled || !playing || !resumed) return
    LaunchedEffect(context) {
        val taps = BassTaps.create(context) ?: return@LaunchedEffect
        val beats = BassBeats()
        ResonaBassMeter.acquire()
        try {
            while (true) {
                val now = SystemClock.elapsedRealtime()
                beats.onLevel(ResonaBassMeter.level(now, MOTOR_MS), now)?.let(taps::tap)
                delay(STEP_MS)
            }
        } finally {
            ResonaBassMeter.release()
        }
    }
}

/** The motor needs about this long until it can be felt. */
private const val MOTOR_MS = 25L
private const val STEP_MS = 12L

private class BassTaps(private val vibrator: Vibrator) {
    private val amplitudes = vibrator.hasAmplitudeControl()
    private val ticks =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_LOW_TICK)

    fun tap(strength: Float) {
        val effect =
            when {
                ticks && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                    VibrationEffect
                        .startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.35f + 0.65f * strength)
                        .compose()

                amplitudes -> VibrationEffect.createOneShot(18, (40 + 110 * strength).toInt())

                else -> VibrationEffect.createOneShot(8, VibrationEffect.DEFAULT_AMPLITUDE)
            }
        // As media vibration: the phone's own switch and strength for it apply.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_MEDIA))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
        }
    }

    companion object {
        fun create(context: Context): BassTaps? {
            val vibrator =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    context.getSystemService(VibratorManager::class.java)?.defaultVibrator
                } else {
                    context.getSystemService(Vibrator::class.java)
                }
            return vibrator?.takeIf { it.hasVibrator() }?.let(::BassTaps)
        }
    }
}
