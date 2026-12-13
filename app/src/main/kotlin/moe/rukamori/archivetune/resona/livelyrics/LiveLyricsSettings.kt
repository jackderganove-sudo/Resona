/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.livelyrics

import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.component.PreferenceGroupScope
import moe.rukamori.archivetune.ui.component.SwitchPreference
import moe.rukamori.archivetune.utils.rememberPreference

/** Round 16: the "Lyrics outside the app" items of the lyrics settings. */
fun PreferenceGroupScope.liveLyricsItems() {
    item { LockScreenItem() }
    item { FloatingItem() }
}

/** Re-checks system permissions whenever the settings screen comes back to the front. */
@Composable
private fun rememberResumeTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        tick++
        onPauseOrDispose { }
    }
    return tick
}

@Composable
private fun LockScreenItem() {
    val context = LocalContext.current
    val (enabled, setEnabled) = rememberPreference(ResonaLockScreenLyricsKey, false)
    val tick = rememberResumeTick()
    val allowed = remember(tick) { LockScreenLyrics.canUseFullScreen(context) }
    Column {
        SwitchPreference(
            title = { Text(stringResource(R.string.resona_lock_screen_lyrics)) },
            description = stringResource(R.string.resona_lock_screen_lyrics_desc),
            icon = { Icon(painterResource(R.drawable.lyrics), null) },
            checked = enabled,
            onCheckedChange = { on ->
                setEnabled(on)
                if (on && !LockScreenLyrics.canUseFullScreen(context)) {
                    runCatching { context.startActivity(LockScreenLyrics.fullScreenSettingsIntent(context)) }
                }
            },
        )
        if (enabled && !allowed) {
            PermissionHint(R.string.resona_lock_screen_lyrics_permission) {
                runCatching { context.startActivity(LockScreenLyrics.fullScreenSettingsIntent(context)) }
            }
        }
    }
}

@Composable
private fun FloatingItem() {
    val context = LocalContext.current
    val (enabled, setEnabled) = rememberPreference(ResonaFloatingLyricsKey, false)
    val (size, setSize) = rememberPreference(ResonaFloatingLyricsSizeKey, 1f)
    val (opacity, setOpacity) = rememberPreference(ResonaFloatingLyricsOpacityKey, 0.85f)
    val tick = rememberResumeTick()
    val allowed = remember(tick) { Settings.canDrawOverlays(context) }
    Column {
        SwitchPreference(
            title = { Text(stringResource(R.string.resona_floating_lyrics)) },
            description = stringResource(R.string.resona_floating_lyrics_desc),
            icon = { Icon(painterResource(R.drawable.lyrics), null) },
            checked = enabled,
            onCheckedChange = { on ->
                setEnabled(on)
                if (on && !Settings.canDrawOverlays(context)) {
                    runCatching { context.startActivity(FloatingLyrics.permissionIntent(context)) }
                }
            },
        )
        if (enabled && !allowed) {
            PermissionHint(R.string.resona_floating_lyrics_permission) {
                runCatching { context.startActivity(FloatingLyrics.permissionIntent(context)) }
            }
        }
        if (enabled) {
            LabeledSlider(stringResource(R.string.resona_floating_lyrics_size), "${(size * 100).toInt()} %", size, 0.8f..1.6f, setSize)
            LabeledSlider(stringResource(R.string.resona_floating_lyrics_opacity), "${(opacity * 100).toInt()} %", opacity, 0.3f..1f, setOpacity)
        }
    }
}

@Composable
private fun PermissionHint(
    text: Int,
    onClick: () -> Unit,
) {
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 24.dp, vertical = 8.dp),
    )
}

@Composable
private fun LabeledSlider(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp)) {
        Text("$label · $valueLabel", style = MaterialTheme.typography.bodyMedium)
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}
