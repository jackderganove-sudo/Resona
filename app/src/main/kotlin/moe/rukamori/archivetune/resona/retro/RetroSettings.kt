/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.retro

import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.component.PreferenceGroup
import moe.rukamori.archivetune.ui.component.SwitchPreference
import moe.rukamori.archivetune.utils.rememberPreference

/** The switches on the Extras page. Turning the record player on turns the cassette off and the other way round. */
@Composable
fun RetroPlayerSettings() {
    val (record, setRecord) = rememberPreference(RecordPlayerKey, false)
    val (cassette, setCassette) = rememberPreference(CassettePlayerKey, false)
    val (wheel, setWheel) = rememberPreference(MetalWheelKey, false)
    PreferenceGroup(title = stringResource(R.string.resona_retro_group)) {
        item {
            SwitchPreference(
                title = { Text(stringResource(R.string.resona_record_player_title)) },
                description = stringResource(R.string.resona_record_player_desc),
                icon = { Icon(painterResource(R.drawable.album), null) },
                checked = record,
                onCheckedChange = {
                    setRecord(it)
                    if (it) setCassette(false)
                },
            )
        }
        item {
            SwitchPreference(
                title = { Text(stringResource(R.string.resona_cassette_player_title)) },
                description = stringResource(R.string.resona_cassette_player_desc),
                icon = { Icon(painterResource(R.drawable.resona_cassette), null) },
                checked = cassette && !record,
                onCheckedChange = {
                    setCassette(it)
                    if (it) setRecord(false)
                },
            )
        }
        item {
            SwitchPreference(
                title = { Text(stringResource(R.string.resona_metal_wheel_title)) },
                description = stringResource(R.string.resona_metal_wheel_desc),
                icon = { Icon(painterResource(R.drawable.discover_tune), null) },
                checked = wheel,
                onCheckedChange = setWheel,
            )
        }
    }
}
