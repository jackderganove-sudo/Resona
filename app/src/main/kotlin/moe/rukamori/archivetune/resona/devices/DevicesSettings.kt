/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.devices

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.AutoStartOnBluetoothKey
import moe.rukamori.archivetune.resona.Scaffold
import moe.rukamori.archivetune.resona.TopAppBar
import moe.rukamori.archivetune.resona.livelyrics.ResonaLiveLyrics
import moe.rukamori.archivetune.resona.speakers.AudioOutput
import moe.rukamori.archivetune.resona.speakers.OutputEq
import moe.rukamori.archivetune.resona.speakers.OutputEqRules
import moe.rukamori.archivetune.resona.speakers.OutputKind
import moe.rukamori.archivetune.resona.speakers.Speakers
import moe.rukamori.archivetune.ui.component.EnumListPreference
import moe.rukamori.archivetune.ui.component.IconButton
import moe.rukamori.archivetune.ui.component.ListPreference
import moe.rukamori.archivetune.ui.component.PreferenceEntry
import moe.rukamori.archivetune.ui.component.PreferenceGroup
import moe.rukamori.archivetune.ui.screens.settings.SettingsDimensions
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.utils.rememberPreference
import kotlin.math.abs
import kotlin.math.roundToInt

const val DEVICES_SETTINGS_ROUTE = "settings/extras/devices"

/** "My devices": one card per headphone or speaker, a tap opens its settings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesSettings(navController: NavController) {
    val context = LocalContext.current
    val output by OutputEq.output.collectAsStateWithLifecycle()
    val profiles by DeviceProfiles.saved.collectAsStateWithLifecycle()
    val (autostartForAll) = rememberPreference(AutoStartOnBluetoothKey, false)
    var allowed by remember { mutableStateOf(Speakers.hasConnectPermission(context)) }
    var paired by remember { mutableStateOf(pairedAudioNames(context)) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }

    fun refresh() {
        allowed = Speakers.hasConnectPermission(context)
        paired = pairedAudioNames(context)
    }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    // Also after pairing something in Android's own settings.
    LifecycleResumeEffect(Unit) {
        refresh()
        onPauseOrDispose {}
    }
    val devices = DeviceProfileRules.devices(output, paired, profiles)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.resona_devices)) },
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
            Column(
                Modifier.fillMaxWidth().widthIn(max = SettingsDimensions.HubContentMaxWidth),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!allowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PreferenceGroup {
                        item {
                            PreferenceEntry(
                                title = { Text(stringResource(R.string.resona_devices_allow)) },
                                description = stringResource(R.string.resona_devices_allow_desc),
                                icon = { Icon(painterResource(R.drawable.bluetooth), null) },
                                onClick = { askPermission.launch(Manifest.permission.BLUETOOTH_CONNECT) },
                            )
                        }
                    }
                }
                if (devices.isEmpty() && allowed) {
                    Text(
                        stringResource(R.string.resona_devices_none),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                    )
                }
                devices.forEach { device ->
                    val key = OutputEqRules.key(device)
                    val playing = key == OutputEqRules.key(output)
                    DeviceCard(
                        device = device,
                        profile = profiles[key] ?: DeviceProfile(device.name, device.kind),
                        playing = playing,
                        expanded = open == key,
                        bluetoothAllowed = allowed,
                        autostartForAll = autostartForAll,
                        onToggle = { open = if (open == key) null else key },
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceCard(
    device: AudioOutput,
    profile: DeviceProfile,
    playing: Boolean,
    expanded: Boolean,
    bluetoothAllowed: Boolean,
    autostartForAll: Boolean,
    onToggle: () -> Unit,
) {
    // Without the permission Android does not tell Resona that the device connects.
    val askForAutostart =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) DeviceProfiles.update(device) { it.copy(autostart = DeviceAutostart.ON) }
        }
    PreferenceGroup {
        item {
            val toggleState = stringResource(if (expanded) R.string.resona_devices_open else R.string.resona_devices_closed)
            PreferenceEntry(
                modifier = Modifier.semantics { stateDescription = toggleState },
                title = { Text(device.title(), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                description = summary(profile, playing),
                icon = { Icon(painterResource(device.icon), null) },
                trailingContent = {
                    Icon(painterResource(if (expanded) R.drawable.expand_less else R.drawable.expand_more), null)
                },
                onClick = onToggle,
            )
        }
        if (!expanded) return@PreferenceGroup
        item {
            PreferenceEntry(
                title = { Text(stringResource(R.string.resona_devices_delay)) },
                description = stringResource(R.string.resona_devices_delay_desc),
                icon = { Icon(painterResource(R.drawable.lyrics), null) },
                content = {
                    DelaySlider(profile.lyricsDelayMs) { delay -> DeviceProfiles.update(device) { it.copy(lyricsDelayMs = delay) } }
                    if (playing) CurrentLine()
                },
            )
        }
        item {
            ListPreference(
                title = { Text(stringResource(R.string.resona_devices_next)) },
                icon = { Icon(painterResource(R.drawable.skip_next), null) },
                selectedValue = profile.next,
                // Normal already is this one.
                values = DeviceButtonAction.entries - DeviceButtonAction.NEXT,
                valueText = { buttonText(it, R.string.resona_devices_action_next) },
                onValueSelected = { action -> DeviceProfiles.update(device) { it.copy(next = action) } },
            )
        }
        item {
            ListPreference(
                title = { Text(stringResource(R.string.resona_devices_previous)) },
                icon = { Icon(painterResource(R.drawable.skip_previous), null) },
                selectedValue = profile.previous,
                // Normal already is this one.
                values = DeviceButtonAction.entries - DeviceButtonAction.PREVIOUS,
                valueText = { buttonText(it, R.string.resona_devices_action_previous) },
                onValueSelected = { action -> DeviceProfiles.update(device) { it.copy(previous = action) } },
            )
        }
        if (device.kind == OutputKind.BLUETOOTH) {
            item {
                EnumListPreference(
                    title = { Text(stringResource(R.string.resona_devices_autostart)) },
                    description = stringResource(R.string.resona_devices_autostart_desc),
                    icon = { Icon(painterResource(R.drawable.play), null) },
                    selectedValue = profile.autostart,
                    valueText = { autostartText(it, autostartForAll) },
                    onValueSelected = { autostart ->
                        if (autostart == DeviceAutostart.ON && !bluetoothAllowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            askForAutostart.launch(Manifest.permission.BLUETOOTH_CONNECT)
                        } else {
                            DeviceProfiles.update(device) { it.copy(autostart = autostart) }
                        }
                    },
                )
            }
        }
        if (!profile.isUntouched) {
            item {
                PreferenceEntry(
                    title = { Text(stringResource(R.string.resona_devices_reset)) },
                    icon = { Icon(painterResource(R.drawable.resona_undo), null) },
                    onClick = { DeviceProfiles.update(device) { DeviceProfile(it.name, it.kind) } },
                )
            }
        }
    }
}

/** A cable has no name of its own: Android reports the phone's model there. */
@Composable
private fun AudioOutput.title(): String =
    if (kind == OutputKind.HEADPHONES && name.trim().equals(Build.MODEL, ignoreCase = true)) {
        stringResource(R.string.resona_devices_wired)
    } else {
        name
    }

@Composable
private fun summary(
    profile: DeviceProfile,
    playing: Boolean,
): String {
    val parts =
        listOfNotNull(
            if (playing) stringResource(R.string.resona_speakers_connected) else null,
            if (profile.lyricsDelayMs != 0) stringResource(R.string.resona_devices_summary_lyrics, delayText(profile.lyricsDelayMs)) else null,
            if (profile.next != DeviceButtonAction.DEFAULT || profile.previous != DeviceButtonAction.DEFAULT) {
                stringResource(R.string.resona_devices_summary_buttons)
            } else {
                null
            },
            when (profile.autostart) {
                DeviceAutostart.DEFAULT -> null
                DeviceAutostart.ON -> stringResource(R.string.resona_devices_summary_autostart_on)
                DeviceAutostart.OFF -> stringResource(R.string.resona_devices_summary_autostart_off)
            },
        )
    return if (parts.isEmpty()) stringResource(R.string.resona_devices_summary_none) else parts.joinToString(" · ")
}

@Composable
private fun delayText(ms: Int): String =
    when {
        ms > 0 -> stringResource(R.string.resona_devices_later, ms)
        ms < 0 -> stringResource(R.string.resona_devices_earlier, abs(ms))
        else -> stringResource(R.string.resona_devices_on_time)
    }

@Composable
private fun DelaySlider(
    delayMs: Int,
    onChange: (Int) -> Unit,
) {
    val step = DeviceProfileRules.DELAY_STEP_MS
    val range = DeviceProfileRules.MIN_DELAY_MS..DeviceProfileRules.MAX_DELAY_MS
    var value by remember(delayMs) { mutableFloatStateOf(delayMs.toFloat()) }
    fun snapped() = (value / step).roundToInt() * step

    fun set(ms: Int) {
        value = ms.toFloat()
        onChange(ms)
    }
    val shown = snapped()
    val label = stringResource(R.string.resona_devices_delay)
    val text = delayText(shown)
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Slider(
            value = value,
            onValueChange = { value = it },
            onValueChangeFinished = { set(snapped()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            modifier =
                Modifier.semantics {
                    contentDescription = label
                    stateDescription = text
                },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { set(snapped() - step) }, enabled = shown > range.first) {
                Text(stringResource(R.string.resona_devices_step_earlier, step))
            }
            TextButton(onClick = { set(snapped() + step) }, enabled = shown < range.last) {
                Text(stringResource(R.string.resona_devices_step_later, step))
            }
        }
    }
}

/** The line being sung, with this delay applied: listen, look, move the slider. */
@Composable
private fun CurrentLine() {
    DisposableEffect(Unit) {
        ResonaLiveLyrics.acquire()
        onDispose { ResonaLiveLyrics.release() }
    }
    val lyrics by ResonaLiveLyrics.state.collectAsStateWithLifecycle()
    Text(
        text = lyrics?.let { it.lineText.ifBlank { "…" } } ?: stringResource(R.string.resona_devices_preview_none),
        style = if (lyrics != null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodySmall,
        color = if (lyrics != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        minLines = if (lyrics != null) 2 else 1,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    )
}

@Composable
private fun buttonText(
    action: DeviceButtonAction,
    default: Int,
): String =
    when (action) {
        DeviceButtonAction.DEFAULT -> stringResource(R.string.resona_devices_action_default, stringResource(default))
        DeviceButtonAction.NEXT -> stringResource(R.string.resona_devices_action_next)
        DeviceButtonAction.PREVIOUS -> stringResource(R.string.resona_devices_action_previous)
        DeviceButtonAction.SEEK_FORWARD -> stringResource(R.string.resona_devices_action_forward)
        DeviceButtonAction.SEEK_BACK -> stringResource(R.string.resona_devices_action_back)
        DeviceButtonAction.LIKE -> stringResource(R.string.resona_devices_action_like)
        DeviceButtonAction.SHUFFLE -> stringResource(R.string.resona_devices_action_shuffle)
        DeviceButtonAction.NOTHING -> stringResource(R.string.resona_devices_action_nothing)
    }

@Composable
private fun autostartText(
    autostart: DeviceAutostart,
    forAll: Boolean,
): String =
    stringResource(
        when (autostart) {
            DeviceAutostart.DEFAULT ->
                if (forAll) R.string.resona_devices_autostart_default_on else R.string.resona_devices_autostart_default_off
            DeviceAutostart.ON -> R.string.resona_devices_autostart_on
            DeviceAutostart.OFF -> R.string.resona_devices_autostart_off
        },
    )

@SuppressLint("MissingPermission")
private fun pairedAudioNames(context: Context): List<String> {
    if (!Speakers.hasConnectPermission(context)) return emptyList()
    return runCatching {
        Speakers.adapter(context)?.bondedDevices.orEmpty().filter { Speakers.isAudio(it) }.mapNotNull { it.name }
    }.getOrDefault(emptyList())
}
