/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.karaoke

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.KaraokeEnabledKey
import moe.rukamori.archivetune.constants.KaraokeVocalLevelKey
import moe.rukamori.archivetune.ui.component.MenuRowIcon
import moe.rukamori.archivetune.ui.component.MenuRowTone
import moe.rukamori.archivetune.ui.component.rememberControlledSliderState
import moe.rukamori.archivetune.utils.rememberPreference
import kotlin.math.roundToInt

/** Null while everything runs as expected. */
@Composable
private fun karaokeMessage(status: KaraokeStatus): String? =
    when (status) {
        KaraokeStatus.Off, KaraokeStatus.Active -> null
        is KaraokeStatus.Downloading ->
            stringResource(R.string.resona_karaoke_downloading, (status.progress * 100).roundToInt())
        KaraokeStatus.DownloadFailed -> stringResource(R.string.resona_karaoke_failed)
        KaraokeStatus.Preparing -> stringResource(R.string.resona_karaoke_preparing)
        KaraokeStatus.Unsupported -> stringResource(R.string.resona_karaoke_unsupported)
        KaraokeStatus.TooSlow -> stringResource(R.string.resona_karaoke_slow)
        KaraokeStatus.BitPerfect -> stringResource(R.string.resona_karaoke_bitperfect)
    }

/** Karaoke switch and vocal level for the player menu. MusicService applies both. */
@Composable
fun KaraokeCard(modifier: Modifier = Modifier) {
    var enabled by rememberPreference(KaraokeEnabledKey, false)
    val status by ResonaKaraoke.status.collectAsStateWithLifecycle()
    val title = stringResource(R.string.resona_karaoke)
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth().testTag("karaokeCard"),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                MenuRowIcon(icon = R.drawable.mic, tone = if (enabled) MenuRowTone.Active else MenuRowTone.Neutral)
                Text(text = title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Switch(
                    checked = enabled,
                    onCheckedChange = { enabled = it },
                    modifier = Modifier.semantics { contentDescription = title },
                )
            }
            Text(
                text = (if (enabled) karaokeMessage(status) else null) ?: stringResource(R.string.resona_karaoke_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AnimatedVisibility(visible = enabled) {
                VocalLevelRow(
                    textColor = MaterialTheme.colorScheme.onSurface,
                    colors =
                        SliderDefaults.colors(
                            inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            activeTickColor = Color.Transparent,
                            inactiveTickColor = Color.Transparent,
                        ),
                )
            }
        }
    }
}

/** The vocal level above the lyrics, shown only while karaoke is on. */
@Composable
fun KaraokeLyricsBar(foregroundColor: Color, modifier: Modifier = Modifier) {
    val enabled by rememberPreference(KaraokeEnabledKey, false)
    val status by ResonaKaraoke.status.collectAsStateWithLifecycle()
    AnimatedVisibility(visible = enabled, modifier = modifier) {
        Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("karaokeLyricsBar")) {
            VocalLevelRow(
                textColor = foregroundColor,
                colors =
                    SliderDefaults.colors(
                        thumbColor = foregroundColor,
                        activeTrackColor = foregroundColor,
                        inactiveTrackColor = foregroundColor.copy(alpha = 0.24f),
                        activeTickColor = Color.Transparent,
                        inactiveTickColor = Color.Transparent,
                    ),
            )
            karaokeMessage(status)?.let {
                Text(text = it, style = MaterialTheme.typography.bodySmall, color = foregroundColor.copy(alpha = 0.7f))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VocalLevelRow(textColor: Color, colors: SliderColors) {
    var stored by rememberPreference(KaraokeVocalLevelKey, 0)
    var dragging by remember { mutableIntStateOf(-1) }
    val shown = if (dragging >= 0) dragging else stored.coerceIn(0, 100)
    val label = stringResource(R.string.resona_karaoke_vocals)
    val sliderState =
        rememberControlledSliderState(value = shown.toFloat(), valueRange = 0f..100f, steps = 0, syncValue = dragging < 0)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = textColor)
        Slider(
            state = sliderState,
            onValueChange = { updated ->
                sliderState.value = updated
                dragging = updated.roundToInt().coerceIn(0, 100)
                // Audible at once; stored when the finger lifts.
                ResonaKaraoke.setVocalLevel(dragging)
            },
            onValueChangeFinished = {
                if (dragging >= 0) stored = dragging
                dragging = -1
            },
            modifier = Modifier.weight(1f).semantics { contentDescription = label },
            colors = colors,
        )
        Text(text = "$shown %", style = MaterialTheme.typography.bodyMedium, color = textColor)
    }
}
