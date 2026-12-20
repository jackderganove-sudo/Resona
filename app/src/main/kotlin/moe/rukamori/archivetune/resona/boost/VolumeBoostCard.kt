package moe.rukamori.archivetune.resona.boost

import moe.rukamori.archivetune.utils.rememberEnumPreference
import moe.rukamori.archivetune.constants.SliderStyleKey
import moe.rukamori.archivetune.constants.SliderStyle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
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
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.VolumeBoostDbKey
import moe.rukamori.archivetune.ui.component.MenuRowIcon
import moe.rukamori.archivetune.ui.component.MenuRowTone
import moe.rukamori.archivetune.ui.component.rememberControlledSliderState
import moe.rukamori.archivetune.utils.rememberPreference
import kotlin.math.roundToInt

/** "Off" or "+6 dB". */
@Composable
fun volumeBoostLabel(db: Int): String =
    if (VolumeBoost.isOn(db)) {
        stringResource(R.string.resona_volume_boost_value, VolumeBoost.clamp(db))
    } else {
        stringResource(R.string.dark_theme_off)
    }

/**
 * Volume booster slider (Off … +12 dB), used in the player menu and in
 * Settings > Player. Writes the preference; MusicService applies it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VolumeBoostCard(
    modifier: Modifier = Modifier,
    showDescription: Boolean = false,
) {
    var stored by rememberPreference(VolumeBoostDbKey, 0)
    var dragging by remember { mutableIntStateOf(-1) }
    val shown = if (dragging >= 0) dragging else VolumeBoost.clamp(stored)
    val title = stringResource(R.string.resona_volume_boost)

    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth().testTag("volumeBoostCard"),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                MenuRowIcon(
                    icon = R.drawable.volume_up,
                    tone = if (VolumeBoost.isOn(shown)) MenuRowTone.Active else MenuRowTone.Neutral,
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = volumeBoostLabel(shown),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (showDescription) {
                Text(
                    text = stringResource(R.string.resona_volume_boost_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val sliderState =
                rememberControlledSliderState(
                    value = shown.toFloat(),
                    valueRange = 0f..VolumeBoost.MAX_DB.toFloat(),
                    steps = VolumeBoost.MAX_DB - 1,
                    syncValue = dragging < 0,
                )
            // Resona: the app's own slider style (Liquid Glass or the chosen player slider).
            val sliderStyle by rememberEnumPreference(SliderStyleKey, SliderStyle.Standard)
            moe.rukamori.archivetune.ui.player.StyledPlaybackSlider(
                sliderStyle = sliderStyle,
                value = sliderState.value,
                valueRange = 0f..VolumeBoost.MAX_DB.toFloat(),
                onValueChange = { updated ->
                    val snapped = VolumeBoost.clamp(updated.roundToInt())
                    sliderState.value = snapped.toFloat()
                    dragging = snapped
                },
                onValueChangeFinished = {
                    if (dragging >= 0) stored = dragging
                    dragging = -1
                },
                activeColor = MaterialTheme.colorScheme.primary,
                isPlaying = false,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = title },
            )
        }
    }
}
