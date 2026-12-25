/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.extras

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.playback.PlayerConnection
import moe.rukamori.archivetune.utils.rememberPreference

/** What came out of picking the next songs again. */
class NextSongsRepick(
    @StringRes val message: Int,
    /** Brings the songs from before back; null when nothing was changed. */
    val undo: (() -> Unit)? = null,
) {
    /**
     * The same, but undoing also takes back [previous] while that is still offered: whoever shakes
     * several times in a row wants the songs from before the first shake back.
     */
    fun after(previous: NextSongsRepick?): NextSongsRepick {
        val undoPrevious = previous?.undo ?: return this
        return NextSongsRepick(message) {
            undo?.invoke()
            undoPrevious()
        }
    }
}

/**
 * Shaking the phone picks other next songs, and a bar at the top of the screen says so and can
 * undo it. Listens only while Resona is open on the screen.
 */
@Composable
fun ShakeForNewSongs(
    connection: PlayerConnection,
    modifier: Modifier = Modifier,
) {
    val enabled by rememberPreference(ShakeForNewSongsKey, true)
    // There, shaking unlocks the screen.
    val aodMode by connection.aodModeEnabled.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val onShake by rememberUpdatedState {
        if (connection.service.repickNextSongs()) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    if (enabled && resumed && !aodMode) {
        DisposableEffect(context) {
            val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            val accelerometer = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            val detector = ShakeDetector()
            val listener =
                object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        val (x, y, z) = event.values
                        if (detector.onAcceleration(x, y, z, event.timestamp / 1_000_000L)) onShake()
                    }

                    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
                }
            if (accelerometer != null) sensors.registerListener(listener, accelerometer, SensorManager.SENSOR_DELAY_GAME)
            onDispose { sensors?.unregisterListener(listener) }
        }
    }
    RepickBar(connection, modifier)
}

@Composable
private fun RepickBar(connection: PlayerConnection, modifier: Modifier) {
    val repicks = connection.service.nextSongsRepick
    val current by repicks.collectAsStateWithLifecycle()
    // Keeps its text while it fades out.
    var shown by remember { mutableStateOf<NextSongsRepick?>(null) }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(current) {
        val repick = current
        visible = repick != null
        if (repick != null) {
            shown = repick
            delay(if (repick.undo != null) OFFER_MS else MESSAGE_MS)
            visible = false
            // The queue sheet covers this bar, so its own undo button stays longer.
            if (repick.undo != null) delay(UNDO_MS - OFFER_MS)
            repicks.compareAndSet(repick, null)
        }
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically { -it / 2 },
        exit = fadeOut() + slideOutVertically { -it / 2 },
        modifier = modifier,
    ) {
        shown?.let { repick ->
            Snackbar(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
                action =
                    repick.undo?.let { undo ->
                        {
                            TextButton(onClick = undo) {
                                Text(stringResource(R.string.undo), color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    },
            ) {
                Text(stringResource(repick.message))
            }
        }
    }
}

private const val MESSAGE_MS = 3_000L
private const val OFFER_MS = 6_000L
private const val UNDO_MS = 60_000L
