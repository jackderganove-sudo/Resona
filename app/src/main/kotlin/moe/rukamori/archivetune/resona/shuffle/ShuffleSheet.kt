/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.shuffle

import androidx.annotation.DrawableRes
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.playback.PlayerConnection
import moe.rukamori.archivetune.resona.liquid.ResonaMenuCard
import moe.rukamori.archivetune.resona.dropfeed.DROP_FEED_ROUTE
import moe.rukamori.archivetune.resona.queue.GuestDjFeatureKey
import moe.rukamori.archivetune.resona.queue.GuestDjOnKey
import moe.rukamori.archivetune.resona.queue.suitsGuestDj
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.utils.rememberPreference

/**
 * For every shuffle button: a long press offers the ways to shuffle. [startList] is set on the
 * shuffle button of a playlist or album page and starts that list; without it the running queue
 * is shuffled. Changes nothing when both extras are switched off.
 */
@Composable
fun Modifier.resonaShuffleChoice(
    enabled: Boolean = true,
    startList: (() -> Unit)? = null,
): Modifier {
    val connection = LocalPlayerConnection.current
    val menuState = LocalMenuState.current
    val haptics = LocalHapticFeedback.current
    val choice by rememberPreference(ShuffleChoiceKey, true)
    val guestDj by rememberPreference(GuestDjFeatureKey, true)
    val currentStart by rememberUpdatedState(startList)
    val offered = choice || (guestDj && startList == null)
    if (connection == null || !enabled || !offered) return this

    val open = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        menuState.show {
            ShuffleSheetContent(connection, currentStart, menuState::dismiss)
        }
    }
    val currentOpen by rememberUpdatedState(open)
    val label = stringResource(R.string.resona_shuffle_choice_title)
    return this
        .semantics {
            onLongClick(label) {
                currentOpen()
                true
            }
        }.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (awaitLongPressOrCancellation(down.id) != null) {
                    currentOpen()
                    // The button below must not take the release as a tap.
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            }
        }
}

/** Starts a page's list; its songs are put in the order of the picked way to shuffle. */
fun PlayerConnection.startShuffled(start: () -> Unit) = service.startShuffled(start)

@Composable
private fun ShuffleSheetContent(
    connection: PlayerConnection,
    startList: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val choice by rememberPreference(ShuffleChoiceKey, true)
    val modeName by rememberPreference(ShuffleModeKey, ShuffleMode.RANDOM.name)
    val mode = ShuffleMode.of(modeName)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (choice) {
            Text(
                stringResource(R.string.resona_shuffle_choice_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            ResonaMenuCard {
                Column(Modifier.selectableGroup().padding(vertical = 4.dp)) {
                    ShuffleMode.entries.forEach { option ->
                        SheetRow(
                            icon = option.icon,
                            title = stringResource(option.title),
                            description = stringResource(option.description),
                            modifier =
                                Modifier.selectable(selected = option == mode, role = Role.RadioButton) {
                                    onDismiss()
                                    connection.service.shuffleWith(option, startList)
                                },
                        ) { RadioButton(selected = option == mode, onClick = null) }
                    }
                }
            }
        }
        if (startList == null) GuestDjRow(connection)
    }
}

@Composable
private fun GuestDjRow(connection: PlayerConnection) {
    val offered by rememberPreference(GuestDjFeatureKey, true)
    if (!offered) return
    val (on, setOn) = rememberPreference(GuestDjOnKey, false)
    ResonaMenuCard {
        SheetRow(
            icon = R.drawable.resona_guest_dj,
            title = stringResource(R.string.resona_guest_dj),
            description = stringResource(R.string.resona_guest_dj_row_desc),
            modifier = Modifier.toggleable(value = on, role = Role.Switch, onValueChange = setOn),
        ) { Switch(checked = on, onCheckedChange = null) }
    }
}

@Composable
private fun SheetRow(
    @DrawableRes icon: Int,
    title: String,
    description: String,
    modifier: Modifier,
    trailing: @Composable () -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        trailing()
    }
}

/** Whether the queue offers the guest DJ: switched on in Extras and a playlist is playing. */
@Composable
fun rememberGuestDjOffered(connection: PlayerConnection, enabled: Boolean): Boolean {
    val feature by rememberPreference(GuestDjFeatureKey, true)
    val queue by connection.queue.collectAsStateWithLifecycle()
    val suits = remember(queue.windows) { queue.windows.suitsGuestDj() }
    val source by connection.queueSourceRoute.collectAsStateWithLifecycle()
    return feature && enabled && suits && source != DROP_FEED_ROUTE
}

/** Lets the guest DJ join in and sends it away again. */
@Composable
fun GuestDjChip() {
    val (on, setOn) = rememberPreference(GuestDjOnKey, false)
    FilterChip(
        selected = on,
        onClick = { setOn(!on) },
        label = { Text(stringResource(R.string.resona_guest_dj)) },
        leadingIcon = {
            Icon(painterResource(R.drawable.resona_guest_dj), null, Modifier.size(FilterChipDefaults.IconSize))
        },
    )
}
