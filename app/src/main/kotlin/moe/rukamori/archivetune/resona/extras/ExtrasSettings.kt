/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.extras

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.navigation.NavController
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.resona.Scaffold
import moe.rukamori.archivetune.resona.TopAppBar
import moe.rukamori.archivetune.resona.queue.GuestDjFeatureKey
import moe.rukamori.archivetune.resona.party.PartyRequests
import moe.rukamori.archivetune.resona.devices.DEVICES_SETTINGS_ROUTE
import moe.rukamori.archivetune.resona.dropfeed.DropFeedKey
import moe.rukamori.archivetune.resona.radar.ReleaseRadarWorker
import moe.rukamori.archivetune.resona.shuffle.ShuffleChoiceKey
import moe.rukamori.archivetune.resona.recap.RecapCardsKey
import moe.rukamori.archivetune.resona.recap.RecapComparisonKey
import moe.rukamori.archivetune.resona.recap.RecapReceiptKey
import moe.rukamori.archivetune.ui.component.IconButton
import moe.rukamori.archivetune.ui.component.PreferenceEntry
import moe.rukamori.archivetune.ui.component.PreferenceGroup
import moe.rukamori.archivetune.ui.component.SwitchPreference
import moe.rukamori.archivetune.ui.screens.settings.SettingsDimensions
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.utils.rememberPreference

const val EXTRAS_SETTINGS_ROUTE = "settings/extras"

/** One page with the switch of every small extra. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtrasSettings(navController: NavController) {
    val context = LocalContext.current
    val (devicesEnabled) = rememberPreference(DeviceProfilesKey, true)
    val (radarEnabled) = rememberPreference(ReleaseRadarKey, true)
    val askForNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.resona_extras)) },
                navigationIcon = {
                    IconButton(onClick = navController::navigateUp, onLongClick = navController::backToMain) {
                        Icon(painterResource(R.drawable.arrow_back), contentDescription = null)
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier =
                Modifier
                    .padding(top = innerPadding.calculateTopPadding())
                    .verticalScroll(rememberScrollState())
                    .windowInsetsPadding(
                        LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                    ).padding(top = 8.dp, bottom = SettingsDimensions.ScreenBottomPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(Modifier.fillMaxWidth().widthIn(max = SettingsDimensions.HubContentMaxWidth)) {
                PreferenceGroup {
                    item {
                        ExtraSwitch(
                            DropFeedKey,
                            R.string.resona_drop_feed_title,
                            R.string.resona_drop_feed_desc,
                            R.drawable.resona_drop_feed,
                        )
                    }
                    item {
                        ExtraSwitch(
                            AlreadyInKey,
                            R.string.resona_already_in_title,
                            R.string.resona_already_in_desc,
                            R.drawable.library_add_check,
                        )
                    }
                    item {
                        ExtraSwitch(
                            ArtistStoryKey,
                            R.string.resona_artist_story_title,
                            R.string.resona_artist_story_desc,
                            R.drawable.artist,
                        )
                    }
                    item {
                        ExtraSwitch(
                            ArtistMapKey,
                            R.string.resona_artist_map_title,
                            R.string.resona_artist_map_desc,
                            R.drawable.resona_artist_map,
                        )
                    }
                    item {
                        ExtraSwitch(
                            RecapComparisonKey,
                            R.string.resona_recap_compare_title,
                            R.string.resona_recap_compare_desc,
                            R.drawable.stats,
                        )
                    }
                    item {
                        ExtraSwitch(
                            RecapCardsKey,
                            R.string.resona_recap_cards_title,
                            R.string.resona_recap_cards_desc,
                            R.drawable.style,
                        )
                    }
                    item {
                        ExtraSwitch(
                            RecapReceiptKey,
                            R.string.resona_recap_receipt_title,
                            R.string.resona_recap_receipt_desc,
                            R.drawable.list,
                        )
                    }
                    item {
                        ExtraSwitch(
                            ShakeForNewSongsKey,
                            R.string.resona_shake_title,
                            R.string.resona_shake_desc,
                            R.drawable.vibration,
                        )
                    }
                    item {
                        ExtraSwitch(
                            FlyingCoversKey,
                            R.string.resona_flying_covers_title,
                            R.string.resona_flying_covers_desc,
                            R.drawable.album,
                        )
                    }
                    item {
                        ExtraSwitch(
                            ShuffleChoiceKey,
                            R.string.resona_shuffle_choice_setting,
                            R.string.resona_shuffle_choice_desc,
                            R.drawable.shuffle,
                        )
                    }
                    item {
                        ExtraSwitch(
                            GuestDjFeatureKey,
                            R.string.resona_guest_dj,
                            R.string.resona_guest_dj_desc,
                            R.drawable.resona_guest_dj,
                        )
                    }
                    item {
                        ExtraSwitch(
                            BassVibrationKey,
                            R.string.resona_bass_vibration_title,
                            R.string.resona_bass_vibration_desc,
                            R.drawable.graphic_eq,
                            default = false,
                        )
                    }
                    item {
                        ExtraSwitch(
                            LyricsVideoKey,
                            R.string.resona_lyrics_video_title,
                            R.string.resona_lyrics_video_desc,
                            R.drawable.slow_motion_video,
                        )
                    }
                    item {
                        ExtraSwitch(
                            NfcPlaylistsKey,
                            R.string.resona_nfc_title,
                            R.string.resona_nfc_desc,
                            R.drawable.resona_nfc,
                        )
                    }
                    item {
                        ExtraSwitch(
                            LyricsSearchKey,
                            R.string.resona_lyrics_search_title,
                            R.string.resona_lyrics_search_desc,
                            R.drawable.lyrics,
                        )
                    }
                    item {
                        ExtraSwitch(
                            ResumeLongKey,
                            R.string.resona_resume_title,
                            R.string.resona_resume_desc,
                            R.drawable.history,
                        )
                    }
                    item {
                        ExtraSwitch(
                            SoundPathKey,
                            R.string.resona_sound_path_title,
                            R.string.resona_sound_path_desc,
                            R.drawable.graphic_eq,
                        )
                    }
                    item {
                        ExtraSwitch(
                            SingModeKey,
                            R.string.resona_sing_title,
                            R.string.resona_sing_desc,
                            R.drawable.mic,
                        )
                    }
                    item {
                        ExtraSwitch(
                            DeviceProfilesKey,
                            R.string.resona_devices,
                            R.string.resona_devices_desc,
                            R.drawable.resona_headphones,
                        )
                    }
                    item {
                        PreferenceEntry(
                            title = { Text(stringResource(R.string.resona_devices_set_up)) },
                            description = stringResource(R.string.resona_devices_set_up_desc),
                            icon = { Icon(painterResource(R.drawable.bluetooth), null) },
                            trailingContent = { Icon(painterResource(R.drawable.navigate_next), null) },
                            onClick = { navController.navigate(DEVICES_SETTINGS_ROUTE) },
                            isEnabled = devicesEnabled,
                        )
                    }
                    item {
                        ExtraSwitch(
                            SongTreeKey,
                            R.string.resona_tree_title,
                            R.string.resona_tree_desc,
                            R.drawable.resona_family_tree,
                        )
                    }
                    item {
                        ExtraSwitch(
                            ReleaseRadarKey,
                            R.string.resona_radar_title,
                            R.string.resona_radar_desc,
                            R.drawable.resona_radar,
                            onChange = { ReleaseRadarWorker.schedule(context, it) },
                        )
                    }
                    item {
                        ExtraSwitch(
                            ReleaseRadarNotifyKey,
                            R.string.resona_radar_notify_title,
                            R.string.resona_radar_notify_desc,
                            R.drawable.notifications,
                            enabled = radarEnabled,
                            onChange = { on ->
                                if (on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                        )
                    }
                    item {
                        ExtraSwitch(
                            PartyRequestsKey,
                            R.string.resona_party_title,
                            R.string.resona_party_desc,
                            R.drawable.resona_party,
                            onChange = { on -> if (!on) PartyRequests.stop() },
                        )
                    }
                }
                moe.rukamori.archivetune.resona.retro.RetroPlayerSettings()
            }
        }
    }
}

@Composable
private fun ExtraSwitch(
    key: Preferences.Key<Boolean>,
    @StringRes title: Int,
    @StringRes description: Int,
    @DrawableRes icon: Int,
    enabled: Boolean = true,
    default: Boolean = true,
    onChange: (Boolean) -> Unit = {},
) {
    val (checked, onCheckedChange) = rememberPreference(key, default)
    SwitchPreference(
        title = { Text(stringResource(title)) },
        description = stringResource(description),
        icon = { Icon(painterResource(icon), null) },
        checked = checked,
        onCheckedChange = {
            onCheckedChange(it)
            onChange(it)
        },
        isEnabled = enabled,
    )
}
