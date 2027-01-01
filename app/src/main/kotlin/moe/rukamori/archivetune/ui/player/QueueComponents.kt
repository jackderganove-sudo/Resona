/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.player

import moe.rukamori.archivetune.resona.liquid.LocalResonaSheetGlass
import moe.rukamori.archivetune.resona.liquid.ResonaSheetGlass
import moe.rukamori.archivetune.resona.liquid.resonaSheetGlass
import moe.rukamori.archivetune.resona.liquid.resonaPlayerGlass
import moe.rukamori.archivetune.resona.liquid.resonaPlayerGlassColor
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.resona.shuffle.resonaShuffleChoice
import moe.rukamori.archivetune.constants.EnableHapticFeedbackKey
import moe.rukamori.archivetune.db.entities.FormatEntity
import moe.rukamori.archivetune.db.entities.autoRateDisplay
import moe.rukamori.archivetune.db.entities.containerLabel
import moe.rukamori.archivetune.db.entities.formattedBitrate
import moe.rukamori.archivetune.db.entities.formattedFileSize
import moe.rukamori.archivetune.db.entities.formattedSampleRate
import moe.rukamori.archivetune.models.ActiveOutputDevice
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.utils.makeTimeString
import moe.rukamori.archivetune.utils.rememberPreference

@Composable
fun QueueHeader(
    model: QueueUiModel,
    onAction: (QueueAction) -> Unit,
    modifier: Modifier = Modifier,
    showPlaybackControls: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        androidx.compose.material3.BottomSheetDefaults.DragHandle(modifier = Modifier.align(Alignment.CenterHorizontally))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.queue),
                    style = if (showPlaybackControls) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                model.title?.takeIf { it.isNotBlank() }?.let { title ->
                    Text(title, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                        maxLines = if (showPlaybackControls) 2 else 1, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = { onAction(QueueAction.ToggleLock) }, enabled = !model.guest) {
                Icon(painterResource(if (model.locked) R.drawable.lock else R.drawable.lock_open),
                    stringResource(if (model.locked) R.string.queue_unlock else R.string.queue_lock))
            }
            Box {
                IconButton(onClick = { onAction(QueueAction.ToggleOverflow) }) {
                    Icon(painterResource(R.drawable.more_vert), stringResource(R.string.more_label))
                }
                moe.rukamori.archivetune.resona.DropdownMenu(expanded = model.overflowOpen, onDismissRequest = { onAction(QueueAction.ToggleOverflow) }) {
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(stringResource(R.string.queue_select_all)) },
                        onClick = { onAction(QueueAction.ToggleOverflow); onAction(QueueAction.SelectAll) },
                        leadingIcon = { Icon(painterResource(R.drawable.select_all), null) },
                    )
                    model.currentId?.let { id ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(stringResource(R.string.more_label)) },
                            onClick = { onAction(QueueAction.ToggleOverflow); onAction(QueueAction.Menu(id)) },
                            leadingIcon = { Icon(painterResource(R.drawable.more_vert), null) },
                        )
                    }
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(stringResource(R.string.clear), color = colors.error) },
                        enabled = !model.guest,
                        onClick = { onAction(QueueAction.Clear) },
                        leadingIcon = { Icon(painterResource(R.drawable.delete), null, tint = colors.error) },
                    )
                }
            }
        }
        // Resona round 15: how long the queue still runs (rest of this song + the ones after it).
        val resonaConnection = moe.rukamori.archivetune.LocalPlayerConnection.current
        val resonaRemaining by androidx.compose.runtime.produceState(0L, model.afterCurrentMs, model.currentDurationMs, model.playing, resonaConnection) {
            while (true) {
                val player = resonaConnection?.player
                value = moe.rukamori.archivetune.resona.queue.QueueExtras.remainingMs(
                    model.afterCurrentMs, model.currentDurationMs, player?.currentPosition ?: 0L,
                    player?.playbackParameters?.speed ?: 1f,
                )
                if (!model.playing) break
                kotlinx.coroutines.delay(1_000)
            }
        }
        Text(
            text = pluralStringResource(if (model.episodeQueue) R.plurals.n_episode else R.plurals.n_song, model.entries.values.size, model.entries.values.size) + " · " + model.duration +
                (if (model.currentId != null) " · " + stringResource(R.string.resona_queue_remaining, makeTimeString(resonaRemaining)) else ""),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
        )
        if (showPlaybackControls) QueuePlaybackControls(model, onAction)
    }
}

@Composable
fun QueuePlaybackControls(
    model: QueueUiModel,
    onAction: (QueueAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shuffleDescription = stringResource(if (model.shuffle) R.string.action_shuffle_on else R.string.action_shuffle_off)
    val repeatDescription = stringResource(when (model.repeatMode) {
        Player.REPEAT_MODE_ONE -> R.string.repeat_mode_one
        Player.REPEAT_MODE_ALL -> R.string.repeat_mode_all
        else -> R.string.repeat_mode_off
    })
    val shuffleShapes = ButtonGroupDefaults.connectedLeadingButtonShapes()
    val repeatShapes = ButtonGroupDefaults.connectedMiddleButtonShapes()
    val autoplayShapes = ButtonGroupDefaults.connectedTrailingButtonShapes()
    val repeating = model.repeatMode != Player.REPEAT_MODE_OFF
    val autoplaying = model.autoplay && model.autoplayAvailable
    // Resona: on the glass sheet the glass draws the button's surface, the button itself is clear.
    val glass = LocalResonaSheetGlass.current
    val buttonColors = if (glass) {
        ToggleButtonDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = colors.onSurface,
            disabledContainerColor = Color.Transparent,
            checkedContainerColor = Color.Transparent,
            checkedContentColor = colors.onPrimary,
        )
    } else {
        ToggleButtonDefaults.colors()
    }
    Row(modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        QueueGlassButton(glass, shuffleShapes, model.shuffle, model.canControlPlayback, Modifier.weight(1f)) {
            ToggleButton(
                checked = model.shuffle,
                onCheckedChange = { onAction(QueueAction.ToggleShuffle) },
                enabled = model.canControlPlayback,
                shapes = shuffleShapes,
                modifier = Modifier.fillMaxSize().resonaShuffleChoice(enabled = model.canControlPlayback && !model.guest),
                colors = buttonColors,
            ) { Icon(painterResource(R.drawable.shuffle), shuffleDescription) }
        }
        QueueGlassButton(glass, repeatShapes, repeating, model.canControlPlayback, Modifier.weight(1f)) {
            ToggleButton(
                checked = repeating,
                onCheckedChange = { onAction(QueueAction.ToggleRepeat) },
                enabled = model.canControlPlayback,
                shapes = repeatShapes,
                modifier = Modifier.fillMaxSize(),
                colors = buttonColors,
            ) {
                Icon(painterResource(if (model.repeatMode == Player.REPEAT_MODE_ONE) R.drawable.repeat_one_on else R.drawable.repeat), repeatDescription)
            }
        }
        val autoplayEnabled = model.autoplayAvailable && !model.guest
        QueueGlassButton(glass, autoplayShapes, autoplaying, autoplayEnabled, Modifier.weight(1f)) {
            ToggleButton(
                checked = autoplaying,
                onCheckedChange = { onAction(QueueAction.ToggleAutoplay) },
                enabled = autoplayEnabled,
                shapes = autoplayShapes,
                modifier = Modifier.fillMaxSize(),
                colors = if (glass) buttonColors else ToggleButtonDefaults.colors(checkedContainerColor = colors.primary, checkedContentColor = colors.onPrimary),
            ) { Icon(painterResource(R.drawable.all_inclusive), stringResource(R.string.queue_continue_playing)) }
        }
    }
}

/**
 * A queue button with its glass surface as a layer of its own behind it. The glass is rebuilt
 * when the shape changes with [checked]: Kyant's backdrop keeps clipping its fill to the first
 * shape, which showed as a second edge inside the rim.
 */
@Composable
private fun QueueGlassButton(
    glass: Boolean,
    shapes: ToggleButtonShapes,
    checked: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    button: @Composable () -> Unit,
) {
    Box(modifier.height(56.dp)) {
        if (glass) {
            val tint = if (checked && enabled) {
                MaterialTheme.colorScheme.primary.copy(alpha = ResonaSheetGlass.CHECKED_OPACITY)
            } else {
                Color.White.copy(alpha = ResonaSheetGlass.BUTTON_OPACITY)
            }
            key(checked) {
                Spacer(Modifier.matchParentSize().resonaSheetGlass(if (checked) shapes.checkedShape else shapes.shape, tint))
            }
        }
        button()
    }
}

@Composable
fun QueueRecommendationChips(model: QueueUiModel, onAction: (QueueAction) -> Unit, modifier: Modifier = Modifier) {
    if (!model.autoplayAvailable || !model.autoplay) return
    Column(modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.queue_continue_playing), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.queue_autoplaying_similar), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (model.loadingRecommendations) {
                androidx.compose.material3.LoadingIndicator(modifier = Modifier.size(32.dp))
            }
        }
        if (model.chips.values.isNotEmpty()) {
            androidx.compose.foundation.lazy.LazyRow(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 6.dp),
            ) {
                items(count = model.chips.values.size, key = { model.chips.values[it].id }, contentType = { "queue_chip" }) { index ->
                    val chip = model.chips.values[index]
                    val click = remember(chip.id, onAction) { { onAction(QueueAction.SelectChip(chip.id)) } }
                    androidx.compose.material3.FilterChip(
                        selected = chip.selected,
                        onClick = click,
                        enabled = !model.guest,
                        label = { Text(chip.title) },
                        shape = MaterialTheme.shapes.small,
                        colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
                            containerColor = if (LocalResonaSheetGlass.current) {
                                Color.White.copy(alpha = ResonaSheetGlass.CHIP_OPACITY)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            labelColor = if (LocalResonaSheetGlass.current) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            selectedContainerColor = MaterialTheme.colorScheme.inverseSurface,
                            selectedLabelColor = MaterialTheme.colorScheme.inverseOnSurface,
                        ),
                    )
                }
            }
        }
        if (model.recommendationsFailed) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.queue_recommendations_failed), modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { onAction(QueueAction.Retry) }) { Text(stringResource(R.string.retry)) }
            }
        }
    }
}

/**
 * Codec information row displayed when showCodecOnPlayer is enabled.
 */
@Composable
fun CodecInfoRow(
    codec: String,
    bitrate: String?,
    fileSize: String,
    textColor: Color,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = 30.dp, end = 30.dp, top = 6.dp, bottom = 2.dp),
) {
    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .fillMaxWidth()
                .padding(contentPadding),
    ) {
        Text(
            text =
                buildString {
                    append(codec)
                    if (!bitrate.isNullOrBlank()) {
                        append(" • ")
                        append(bitrate)
                    }
                    if (fileSize.isNotEmpty()) {
                        append(" • ")
                        append(fileSize)
                    }
                },
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * V2 Design Style collapsed queue content.
 */
@Composable
fun QueueCollapsedContentV2(
    showCodecOnPlayer: Boolean,
    currentFormat: FormatEntity?,
    textBackgroundColor: Color,
    textButtonColor: Color,
    iconButtonColor: Color,
    sleepTimerEnabled: Boolean,
    sleepTimerTimeLeft: Long,
    repeatMode: Int,
    mediaMetadata: MediaMetadata?,
    onExpandQueue: () -> Unit,
    onSleepTimerClick: () -> Unit,
    onShowLyrics: () -> Unit,
    onRepeatModeClick: () -> Unit,
    onMenuClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val (enableHapticFeedback) = rememberPreference(EnableHapticFeedbackKey, true)

    LaunchedEffect(enableHapticFeedback) {
        view.isHapticFeedbackEnabled = enableHapticFeedback
    }

    Column(modifier = modifier.fillMaxWidth()) {
        if (showCodecOnPlayer && currentFormat != null) {
            // Resona: same audio details line as on the iPad.
            val codecLabel = moe.rukamori.archivetune.resona.ResonaCodecLine.label(currentFormat)
            val bitrate = moe.rukamori.archivetune.resona.ResonaCodecLine.bitrate(currentFormat)
            val extraText =
                listOfNotNull(
                    currentFormat.sourceName,
                    moe.rukamori.archivetune.resona.ResonaCodecLine.extras(currentFormat).takeIf { it.isNotBlank() },
                ).joinToString(separator = " • ")

            CodecInfoRow(
                codec = codecLabel,
                bitrate = bitrate,
                fileSize = extraText,
                textColor = textBackgroundColor.copy(alpha = 0.7f),
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 30.dp, vertical = 10.dp)
                    .windowInsetsPadding(
                        WindowInsets.systemBars.only(
                            WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal,
                        ),
                    ),
        ) {
            val buttonSize = 42.dp
            val iconSize = 24.dp
            val borderColor = textBackgroundColor.copy(alpha = 0.35f)

            // Queue button
            Box(
                modifier =
                    Modifier
                        .size(buttonSize)
                        .clip(
                            RoundedCornerShape(
                                topStart = 50.dp,
                                bottomStart = 50.dp,
                                topEnd = 10.dp,
                                bottomEnd = 10.dp,
                            ),
                        ).border(
                            1.dp,
                            borderColor,
                            RoundedCornerShape(
                                topStart = 50.dp,
                                bottomStart = 50.dp,
                                topEnd = 10.dp,
                                bottomEnd = 10.dp,
                            ),
                        ).clickable { onExpandQueue() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.queue_music),
                    contentDescription = null,
                    modifier = Modifier.size(iconSize),
                    tint = textBackgroundColor,
                )
            }

            // Sleep timer button
            Box(
                modifier =
                    Modifier
                        .size(buttonSize)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, borderColor, RoundedCornerShape(10.dp))
                        .clickable { onSleepTimerClick() },
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    label = "sleepTimer",
                    targetState = sleepTimerEnabled,
                ) { enabled ->
                    if (enabled) {
                        Text(
                            text = makeTimeString(sleepTimerTimeLeft),
                            color = textBackgroundColor,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .basicMarquee(),
                        )
                    } else {
                        Icon(
                            painter = painterResource(id = R.drawable.bedtime),
                            contentDescription = null,
                            modifier = Modifier.size(iconSize),
                            tint = textBackgroundColor,
                        )
                    }
                }
            }

            // Lyrics button
            Box(
                modifier =
                    Modifier
                        .size(buttonSize)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, borderColor, RoundedCornerShape(10.dp))
                        .clickable { onShowLyrics() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.lyrics),
                    contentDescription = null,
                    modifier = Modifier.size(iconSize),
                    tint = textBackgroundColor,
                )
            }

            // Repeat mode button
            Box(
                modifier =
                    Modifier
                        .size(buttonSize)
                        .clip(
                            RoundedCornerShape(
                                topStart = 10.dp,
                                bottomStart = 10.dp,
                                topEnd = 50.dp,
                                bottomEnd = 50.dp,
                            ),
                        ).border(
                            1.dp,
                            borderColor,
                            RoundedCornerShape(
                                topStart = 10.dp,
                                bottomStart = 10.dp,
                                topEnd = 50.dp,
                                bottomEnd = 50.dp,
                            ),
                        ).clickable {
                            if (enableHapticFeedback) {
                                view.performHapticFeedback(
                                    android.view.HapticFeedbackConstants.CONTEXT_CLICK,
                                    android.view.HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING,
                                )
                            }
                            onRepeatModeClick()
                        },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter =
                        painterResource(
                            id =
                                when (repeatMode) {
                                    Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL -> R.drawable.repeat
                                    Player.REPEAT_MODE_ONE -> R.drawable.repeat_one
                                    else -> R.drawable.repeat
                                },
                        ),
                    contentDescription = null,
                    modifier =
                        Modifier
                            .size(iconSize)
                            .alpha(if (repeatMode == Player.REPEAT_MODE_OFF) 0.5f else 1f),
                    tint = textBackgroundColor,
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            // Menu button
            Box(
                modifier =
                    Modifier
                        .size(buttonSize)
                        .clip(CircleShape)
                        .background(textButtonColor)
                        .clickable { onMenuClick() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.more_vert),
                    contentDescription = null,
                    modifier = Modifier.size(iconSize),
                    tint = iconButtonColor,
                )
            }
        }
    }
}

/**
 * V3 Design Style collapsed queue content.
 */
@Composable
fun QueueCollapsedContentV3(
    showCodecOnPlayer: Boolean,
    currentFormat: FormatEntity?,
    textBackgroundColor: Color,
    sleepTimerEnabled: Boolean,
    sleepTimerTimeLeft: Long,
    onExpandQueue: () -> Unit,
    onSleepTimerClick: () -> Unit,
    onShowLyrics: () -> Unit,
    onMenuClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val (enableHapticFeedback) = rememberPreference(EnableHapticFeedbackKey, true)

    Column(modifier = modifier.fillMaxWidth()) {
        if (showCodecOnPlayer && currentFormat != null) {
            CodecInfoRow(
                codec = moe.rukamori.archivetune.resona.ResonaCodecLine.label(currentFormat),
                bitrate = moe.rukamori.archivetune.resona.ResonaCodecLine.bitrate(currentFormat),
                fileSize = moe.rukamori.archivetune.resona.ResonaCodecLine.extras(currentFormat),
                textColor = textBackgroundColor.copy(alpha = 0.5f),
            )
        }

        Row(
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 10.dp)
                    .windowInsetsPadding(
                        WindowInsets.systemBars.only(
                            WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal,
                        ),
                    ),
        ) {
            // Queue button
            Box(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onExpandQueue() }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.queue_music),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = textBackgroundColor.copy(alpha = 0.7f),
                    )
                    Text(
                        text = stringResource(id = R.string.queue),
                        color = textBackgroundColor.copy(alpha = 0.7f),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                }
            }

            // Sleep timer button
            Box(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onSleepTimerClick() }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    label = "sleepTimer",
                    targetState = sleepTimerEnabled,
                ) { enabled ->
                    if (enabled) {
                        Text(
                            text = makeTimeString(sleepTimerTimeLeft),
                            color = textBackgroundColor.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    } else {
                        Icon(
                            painter = painterResource(id = R.drawable.bedtime),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = textBackgroundColor.copy(alpha = 0.7f),
                        )
                    }
                }
            }

            // Lyrics button
            Box(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onShowLyrics() }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.lyrics),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = textBackgroundColor.copy(alpha = 0.7f),
                    )
                    Text(
                        text = stringResource(id = R.string.lyrics),
                        color = textBackgroundColor.copy(alpha = 0.7f),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                }
            }

            // Menu button
            Box(
                modifier =
                    Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onMenuClick() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.more_vert),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = textBackgroundColor.copy(alpha = 0.7f),
                )
            }
        }
    }
}

/**
 * V1 Design Style collapsed queue content (text buttons).
 */
@Composable
fun QueueCollapsedContentV1(
    showCodecOnPlayer: Boolean,
    currentFormat: FormatEntity?,
    textBackgroundColor: Color,
    sleepTimerEnabled: Boolean,
    sleepTimerTimeLeft: Long,
    onExpandQueue: () -> Unit,
    onSleepTimerClick: () -> Unit,
    onShowLyrics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (showCodecOnPlayer && currentFormat != null) {
            CodecInfoRow(
                codec = moe.rukamori.archivetune.resona.ResonaCodecLine.label(currentFormat),
                bitrate = moe.rukamori.archivetune.resona.ResonaCodecLine.bitrate(currentFormat),
                fileSize = moe.rukamori.archivetune.resona.ResonaCodecLine.extras(currentFormat),
                textColor = textBackgroundColor.copy(alpha = 0.7f),
            )
        }

        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 30.dp, vertical = 12.dp)
                    .windowInsetsPadding(
                        WindowInsets.systemBars
                            .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                    ),
        ) {
            TextButton(
                onClick = onExpandQueue,
                modifier = Modifier.weight(1f),
                shapes = ButtonDefaults.shapes(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.queue_music),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = textBackgroundColor,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(id = R.string.queue),
                        color = textBackgroundColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.basicMarquee(),
                    )
                }
            }

            TextButton(
                onClick = onSleepTimerClick,
                modifier = Modifier.weight(1.2f),
                shapes = ButtonDefaults.shapes(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.bedtime),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = textBackgroundColor,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    AnimatedContent(
                        label = "sleepTimer",
                        targetState = sleepTimerEnabled,
                    ) { enabled ->
                        if (enabled) {
                            Text(
                                text = makeTimeString(sleepTimerTimeLeft),
                                color = textBackgroundColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.basicMarquee(),
                            )
                        } else {
                            Text(
                                text = stringResource(id = R.string.sleep_timer),
                                color = textBackgroundColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.basicMarquee(),
                            )
                        }
                    }
                }
            }

            TextButton(
                onClick = onShowLyrics,
                modifier = Modifier.weight(1f),
                shapes = ButtonDefaults.shapes(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.lyrics),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = textBackgroundColor,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(id = R.string.lyrics),
                        color = textBackgroundColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.basicMarquee(),
                    )
                }
            }
        }
    }
}

/**
 * V4 Design Style collapsed queue content (pill buttons).
 */
@Composable
fun QueueCollapsedContentV4(
    showCodecOnPlayer: Boolean,
    currentFormat: FormatEntity?,
    textBackgroundColor: Color,
    textButtonColor: Color,
    iconButtonColor: Color,
    sleepTimerEnabled: Boolean,
    sleepTimerTimeLeft: Long,
    mediaMetadata: MediaMetadata?,
    onExpandQueue: () -> Unit,
    onSleepTimerClick: () -> Unit,
    onShowLyrics: () -> Unit,
    modifier: Modifier = Modifier,
    onSpeakersClick: (() -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (showCodecOnPlayer && currentFormat != null) {
            CodecInfoRow(
                codec = moe.rukamori.archivetune.resona.ResonaCodecLine.label(currentFormat),
                bitrate = moe.rukamori.archivetune.resona.ResonaCodecLine.bitrate(currentFormat),
                fileSize = moe.rukamori.archivetune.resona.ResonaCodecLine.extras(currentFormat),
                textColor = textBackgroundColor.copy(alpha = 0.6f),
            )
        }

        BoxWithConstraints(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .windowInsetsPadding(
                        WindowInsets.systemBars.only(
                            WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal,
                        ),
                    ),
        ) {
        val buttonSize = 48.dp
        val iconSize = 22.dp
        // Resona: on a Bluetooth/external output the speaker button shows the device
        // name. Only keep the name if the queue and lyrics labels still fit next to
        // it; otherwise the speaker button stays a (highlighted) circle.
        val speakerOutput =
            if (onSpeakersClick != null) moe.rukamori.archivetune.resona.speakers.rememberAudioOutput() else null
        val queueLabel = stringResource(id = R.string.queue)
        val lyricsLabel = stringResource(id = R.string.lyrics)
        val speakerLabel =
            speakerOutput?.takeIf { it.isExternal }?.let {
                it.name.ifBlank { stringResource(R.string.resona_speakers_this_device) }
            }
        val labelStyle = MaterialTheme.typography.labelLarge
        val textMeasurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val showSpeakerName =
            remember(maxWidth, queueLabel, lyricsLabel, speakerLabel, labelStyle, density) {
                if (speakerLabel == null) {
                    false
                } else {
                    fun width(text: String) = with(density) { textMeasurer.measure(text, labelStyle, maxLines = 1).size.width.toDp() }
                    // Pill = icon 22 + gap 8 + text + 12 breathing room on each side.
                    val pillNeeded = 22.dp + 8.dp + maxOf(width(queueLabel), width(lyricsLabel)) + 24.dp
                    val speakerPill = 14.dp + 22.dp + 8.dp + minOf(width(speakerLabel), 120.dp) + 14.dp
                    val pillWidth = (maxWidth - buttonSize - speakerPill - 30.dp) / 2
                    pillWidth >= pillNeeded
                }
            }
        // Resona (Pixel test 19.12.2026): "Warteschlange" did not fit the queue pill next to the
        // sleep timer and speaker circles and read "Warteschla…". If the label does not fit at
        // labelLarge, use labelMedium; if it still does not fit, drop the pill icons.
        val pillLabelStyleSmall = MaterialTheme.typography.labelMedium
        val (pillLabelStyle, showPillIcons) =
            remember(maxWidth, queueLabel, lyricsLabel, labelStyle, pillLabelStyleSmall, density, showSpeakerName, speakerOutput != null) {
                if (showSpeakerName) {
                    labelStyle to true
                } else {
                    fun width(text: String, style: androidx.compose.ui.text.TextStyle) =
                        with(density) { textMeasurer.measure(text, style, maxLines = 1).size.width.toDp() }
                    val circles = buttonSize + 20.dp + if (speakerOutput != null) buttonSize + 10.dp else 0.dp
                    val pillWidth = (maxWidth - circles) / 2
                    fun needed(style: androidx.compose.ui.text.TextStyle, icon: Boolean) =
                        (if (icon) iconSize + 8.dp else 0.dp) + maxOf(width(queueLabel, style), width(lyricsLabel, style)) + 16.dp
                    when {
                        pillWidth >= needed(labelStyle, true) -> labelStyle to true
                        pillWidth >= needed(pillLabelStyleSmall, true) -> pillLabelStyleSmall to true
                        else -> pillLabelStyleSmall to false
                    }
                }
            }
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {

            // Queue button (pill)
            Box(
                modifier =
                    Modifier
                        .height(buttonSize)
                        .weight(1f)
                        .resonaPlayerGlass(RoundedCornerShape(16.dp))
                        .clip(RoundedCornerShape(16.dp))
                        .background(resonaPlayerGlassColor(textBackgroundColor.copy(alpha = 0.1f)))
                        .clickable { onExpandQueue() },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (showPillIcons) {
                        Icon(
                            painter = painterResource(id = R.drawable.queue_music),
                            contentDescription = null,
                            modifier = Modifier.size(iconSize),
                            tint = textBackgroundColor,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        text = queueLabel,
                        color = textBackgroundColor,
                        style = pillLabelStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            // Sleep timer button (circle)
            Box(
                modifier =
                    Modifier
                        .size(buttonSize)
                        .resonaPlayerGlass(CircleShape, selected = sleepTimerEnabled)
                        .clip(CircleShape)
                        .background(
                            resonaPlayerGlassColor(
                                if (sleepTimerEnabled) {
                                    textBackgroundColor.copy(alpha = 0.2f)
                                } else {
                                    textBackgroundColor.copy(alpha = 0.1f)
                                },
                            ),
                        ).clickable { onSleepTimerClick() },
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    label = "sleepTimer",
                    targetState = sleepTimerEnabled,
                ) { enabled ->
                    if (enabled) {
                        Text(
                            text = makeTimeString(sleepTimerTimeLeft),
                            color = textBackgroundColor,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .basicMarquee(),
                        )
                    } else {
                        Icon(
                            painter = painterResource(id = R.drawable.bedtime),
                            contentDescription = null,
                            modifier = Modifier.size(iconSize),
                            tint = textBackgroundColor,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            // Resona: speakers, same place as on the iPad (round 12).
            if (onSpeakersClick != null && speakerOutput != null) {
                moe.rukamori.archivetune.resona.speakers.PlayerSpeakerButton(
                    color = textBackgroundColor,
                    onClick = onSpeakersClick,
                    output = speakerOutput,
                    showName = showSpeakerName,
                )
                Spacer(modifier = Modifier.width(10.dp))
            }

            // Lyrics button (pill)
            Box(
                modifier =
                    Modifier
                        .height(buttonSize)
                        .weight(1f)
                        .resonaPlayerGlass(RoundedCornerShape(16.dp))
                        .clip(RoundedCornerShape(16.dp))
                        .background(resonaPlayerGlassColor(textBackgroundColor.copy(alpha = 0.1f)))
                        .clickable { onShowLyrics() },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (showPillIcons) {
                        Icon(
                            painter = painterResource(id = R.drawable.lyrics),
                            contentDescription = null,
                            modifier = Modifier.size(iconSize),
                            tint = textBackgroundColor,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        text = lyricsLabel,
                        color = textBackgroundColor,
                        style = pillLabelStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        }
    }
}

@Composable
fun QueueCollapsedContentV7(
    textBackgroundColor: Color,
    onExpandQueue: () -> Unit,
    onShowLyrics: () -> Unit,
    onDeviceClick: () -> Unit,
    onMusicTogetherClick: () -> Unit,
    device: ActiveOutputDevice,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier =
            modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.systemBars.only(
                        WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal,
                    ),
                ).padding(horizontal = 24.dp, vertical = 2.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            IconButton(onClick = onShowLyrics, modifier = Modifier.size(48.dp)) {
                Icon(
                    painter = painterResource(R.drawable.lyrics),
                    contentDescription = stringResource(R.string.lyrics),
                    tint = textBackgroundColor,
                    modifier = Modifier.size(24.dp),
                )
            }
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = textBackgroundColor.copy(alpha = 0.12f),
                modifier = Modifier.height(46.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDeviceClick, modifier = Modifier.size(46.dp)) {
                        Icon(
                            imageVector = device.type.imageVector,
                            contentDescription = device.name,
                            tint = textBackgroundColor,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Box(
                        modifier =
                            Modifier
                                .height(24.dp)
                                .width(1.dp)
                                .background(textBackgroundColor.copy(alpha = 0.22f)),
                    )
                    IconButton(onClick = onMusicTogetherClick, modifier = Modifier.size(46.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.person),
                            contentDescription = stringResource(R.string.music_together),
                            tint = textBackgroundColor,
                            modifier = Modifier.size(23.dp),
                        )
                    }
                }
            }
            IconButton(onClick = onExpandQueue, modifier = Modifier.size(48.dp)) {
                Icon(
                    painter = painterResource(R.drawable.queue_music),
                    contentDescription = stringResource(R.string.queue),
                    tint = textBackgroundColor,
                    modifier = Modifier.size(25.dp),
                )
            }
        }
        Text(
            text = device.name,
            style = MaterialTheme.typography.labelSmall,
            color = textBackgroundColor.copy(alpha = 0.72f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun QueueCollapsedContentV8(
    showCodecOnPlayer: Boolean,
    currentFormat: FormatEntity?,
    textBackgroundColor: Color,
    sleepTimerEnabled: Boolean,
    sleepTimerTimeLeft: Long,
    onExpandQueue: () -> Unit,
    onShowLyrics: () -> Unit,
    onSleepTimerClick: () -> Unit,
    onDeviceClick: () -> Unit,
    device: ActiveOutputDevice,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (showCodecOnPlayer && currentFormat != null) {
            CodecInfoRow(
                codec = moe.rukamori.archivetune.resona.ResonaCodecLine.label(currentFormat),
                bitrate = moe.rukamori.archivetune.resona.ResonaCodecLine.bitrate(currentFormat),
                fileSize = moe.rukamori.archivetune.resona.ResonaCodecLine.extras(currentFormat),
                textColor = textBackgroundColor.copy(alpha = 0.6f),
            )
        }

        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .windowInsetsPadding(
                        WindowInsets.systemBars.only(
                            WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal,
                        ),
                    ),
        ) {
            val iconSize = 22.dp

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = onExpandQueue,
                    shape = CircleShape,
                    color = textBackgroundColor.copy(alpha = 0.08f),
                    modifier = Modifier.size(42.dp),
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.queue_music),
                            contentDescription = null,
                            modifier = Modifier.size(iconSize),
                            tint = textBackgroundColor,
                        )
                    }
                }

                Surface(
                    onClick = onShowLyrics,
                    shape = CircleShape,
                    color = textBackgroundColor.copy(alpha = 0.08f),
                    modifier = Modifier.size(42.dp),
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.lyrics),
                            contentDescription = null,
                            modifier = Modifier.size(iconSize),
                            tint = textBackgroundColor,
                        )
                    }
                }

                Surface(
                    onClick = onSleepTimerClick,
                    shape = if (sleepTimerEnabled) RoundedCornerShape(20.dp) else CircleShape,
                    color = textBackgroundColor.copy(alpha = if (sleepTimerEnabled) 0.16f else 0.08f),
                    modifier =
                        if (sleepTimerEnabled) {
                            Modifier.height(42.dp)
                        } else {
                            Modifier.size(42.dp)
                        },
                ) {
                    AnimatedContent(
                        label = "v7SleepTimer",
                        targetState = sleepTimerEnabled,
                    ) { enabled ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier =
                                Modifier.padding(
                                    start = 10.dp,
                                    end = if (enabled) 12.dp else 10.dp,
                                ),
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.bedtime),
                                contentDescription = stringResource(id = R.string.sleep_timer),
                                modifier = Modifier.size(iconSize),
                                tint = textBackgroundColor,
                            )
                            if (enabled) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = makeTimeString(sleepTimerTimeLeft.coerceAtLeast(0L)),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = textBackgroundColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            Surface(
                onClick = onDeviceClick,
                shape = RoundedCornerShape(20.dp),
                color = textBackgroundColor.copy(alpha = 0.08f),
                modifier = Modifier.height(36.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = device.type.imageVector,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = textBackgroundColor,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = device.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = textBackgroundColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun QueueCollapsedContentV9(
    showCodecOnPlayer: Boolean,
    currentFormat: FormatEntity?,
    textBackgroundColor: Color,
    sleepTimerEnabled: Boolean,
    sleepTimerTimeLeft: Long,
    shuffleModeEnabled: Boolean,
    repeatMode: Int,
    onShuffleClick: () -> Unit,
    onRepeatModeClick: () -> Unit,
    onMenuClick: () -> Unit,
    onSleepTimerClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val (enableHapticFeedback) = rememberPreference(EnableHapticFeedbackKey, true)
    val railContainerColor = textBackgroundColor.copy(alpha = 0.14f)
    val buttonContainerColor = textBackgroundColor.copy(alpha = 0.08f)
    val selectedButtonContainerColor = textBackgroundColor.copy(alpha = 0.18f)
    val uncheckedColors =
        ToggleButtonDefaults.colors(
            containerColor = buttonContainerColor,
            contentColor = textBackgroundColor.copy(alpha = 0.76f),
        )
    val checkedColors =
        ToggleButtonDefaults.colors(
            checkedContainerColor = selectedButtonContainerColor,
            checkedContentColor = textBackgroundColor,
            containerColor = buttonContainerColor,
            contentColor = textBackgroundColor.copy(alpha = 0.76f),
        )

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.systemBars.only(
                        WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal,
                    ),
                ).padding(bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (showCodecOnPlayer && currentFormat != null) {
            CodecInfoRow(
                codec = moe.rukamori.archivetune.resona.ResonaCodecLine.label(currentFormat),
                bitrate = moe.rukamori.archivetune.resona.ResonaCodecLine.bitrate(currentFormat),
                fileSize = moe.rukamori.archivetune.resona.ResonaCodecLine.extras(currentFormat),
                textColor = textBackgroundColor.copy(alpha = 0.6f),
            )
        }

        if (sleepTimerEnabled) {
            Surface(
                onClick = onSleepTimerClick,
                shape = RoundedCornerShape(18.dp),
                color = textBackgroundColor.copy(alpha = 0.08f),
                modifier =
                    Modifier
                        .padding(bottom = 8.dp)
                        .height(34.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.bedtime),
                        contentDescription = stringResource(R.string.sleep_timer),
                        tint = textBackgroundColor,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = makeTimeString(sleepTimerTimeLeft.coerceAtLeast(0L)),
                        style = MaterialTheme.typography.labelMedium,
                        color = textBackgroundColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(42.dp),
            color = railContainerColor,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 52.dp)
                    .height(72.dp),
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
            ) {
                ToggleButton(
                    checked = shuffleModeEnabled,
                    onCheckedChange = {
                        if (enableHapticFeedback) {
                            view.performHapticFeedback(
                                android.view.HapticFeedbackConstants.CONTEXT_CLICK,
                                android.view.HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING,
                            )
                        }
                        onShuffleClick()
                    },
                    modifier =
                        Modifier
                            .weight(1f)
                            .height(56.dp)
                            .resonaShuffleChoice(),
                    shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                    colors = if (shuffleModeEnabled) checkedColors else uncheckedColors,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.shuffle),
                        contentDescription =
                            stringResource(
                                if (shuffleModeEnabled) R.string.action_shuffle_on else R.string.action_shuffle_off,
                            ),
                        modifier = Modifier.size(26.dp),
                    )
                }

                ToggleButton(
                    checked = repeatMode != Player.REPEAT_MODE_OFF,
                    onCheckedChange = {
                        if (enableHapticFeedback) {
                            view.performHapticFeedback(
                                android.view.HapticFeedbackConstants.CONTEXT_CLICK,
                                android.view.HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING,
                            )
                        }
                        onRepeatModeClick()
                    },
                    modifier =
                        Modifier
                            .weight(1f)
                            .height(56.dp),
                    shapes = ButtonGroupDefaults.connectedMiddleButtonShapes(),
                    colors = if (repeatMode != Player.REPEAT_MODE_OFF) checkedColors else uncheckedColors,
                ) {
                    Icon(
                        painter =
                            painterResource(
                                when (repeatMode) {
                                    Player.REPEAT_MODE_ONE -> R.drawable.repeat_one
                                    else -> R.drawable.repeat
                                },
                            ),
                        contentDescription =
                            stringResource(
                                when (repeatMode) {
                                    Player.REPEAT_MODE_ONE -> R.string.repeat_mode_one
                                    Player.REPEAT_MODE_ALL -> R.string.repeat_mode_all
                                    else -> R.string.repeat_mode_off
                                },
                            ),
                        modifier = Modifier.size(26.dp),
                    )
                }

                Surface(
                    onClick = {
                        if (enableHapticFeedback) {
                            view.performHapticFeedback(
                                android.view.HapticFeedbackConstants.CONTEXT_CLICK,
                                android.view.HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING,
                            )
                        }
                        onMenuClick()
                    },
                    shape =
                        RoundedCornerShape(
                            topStart = 12.dp,
                            bottomStart = 12.dp,
                            topEnd = 34.dp,
                            bottomEnd = 34.dp,
                        ),
                    color = buttonContainerColor,
                    modifier =
                        Modifier
                            .weight(1f)
                            .height(56.dp),
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.more_horiz),
                            contentDescription = stringResource(R.string.more_options),
                            tint = textBackgroundColor,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun QueueCollapsedContentV10(
    showCodecOnPlayer: Boolean,
    currentFormat: FormatEntity?,
    accent: Color,
    field: Color,
    shuffleModeEnabled: Boolean,
    repeatMode: Int,
    currentSongLiked: Boolean,
    canControlPlayback: Boolean = true,
    onExpandQueue: () -> Unit,
    onShuffleClick: () -> Unit,
    onRepeatModeClick: () -> Unit,
    onToggleLike: () -> Unit,
    onAddToPlaylistClick: () -> Unit,
    modifier: Modifier = Modifier,
) {

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .offset(y = (-8).dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (showCodecOnPlayer) {
            val hasFormat = currentFormat != null
            val container = if (hasFormat) currentFormat.containerLabel() else " "
            val bitrate = currentFormat?.autoRateDisplay()
            val codecAlpha by animateFloatAsState(
                targetValue = if (hasFormat) 0.6f else 0f,
                label = "V10CodecInfoAlpha",
            )
            CodecInfoRow(
                codec = container,
                bitrate = bitrate,
                fileSize = "",
                textColor = accent.copy(alpha = codecAlpha),
                contentPadding = PaddingValues(start = 30.dp, end = 30.dp, top = 0.dp, bottom = 10.dp),
                modifier = if (hasFormat) Modifier else Modifier.clearAndSetSemantics { },
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier =
                Modifier
                    .widthIn(max = 400.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 38.dp),
        ) {
            // 1. Queue (expand action) - leftmost
            EditorialSegmentedButton(
                onClick = onExpandQueue,
                accent = accent,
                field = field,
                isFirst = true,
                iconResId = R.drawable.queue_music,
                contentDescription = stringResource(R.string.queue),
            )
            // 2. Shuffle (toggle)
            EditorialSegmentedButton(
                onClick = onShuffleClick,
                accent = accent,
                field = field,
                checked = shuffleModeEnabled,
                isToggle = true,
                enabled = canControlPlayback,
                modifier = Modifier.resonaShuffleChoice(enabled = canControlPlayback),
                iconResId = R.drawable.shuffle,
                contentDescription = stringResource(if (shuffleModeEnabled) R.string.action_shuffle_on else R.string.action_shuffle_off),
            )
            // 3. Repeat (toggle)
            EditorialSegmentedButton(
                onClick = onRepeatModeClick,
                accent = accent,
                field = field,
                checked = repeatMode != Player.REPEAT_MODE_OFF,
                isToggle = true,
                enabled = canControlPlayback,
                iconResId = if (repeatMode == Player.REPEAT_MODE_ONE) R.drawable.repeat_one else R.drawable.repeat,
                contentDescription =
                    stringResource(
                        when (repeatMode) {
                            Player.REPEAT_MODE_ONE -> R.string.repeat_mode_one
                            Player.REPEAT_MODE_ALL -> R.string.repeat_mode_all
                            else -> R.string.repeat_mode_off
                        },
                    ),
            )
            // 4. Like (toggle)
            EditorialSegmentedButton(
                onClick = onToggleLike,
                accent = accent,
                field = field,
                checked = currentSongLiked,
                isToggle = true,
                iconResId = if (currentSongLiked) R.drawable.favorite else R.drawable.favorite_border,
                contentDescription = stringResource(if (currentSongLiked) R.string.action_remove_like else R.string.action_like),
            )
            // 5. Add to Playlist (action) - rightmost
            EditorialSegmentedButton(
                onClick = onAddToPlaylistClick,
                accent = accent,
                field = field,
                isLast = true,
                iconResId = R.drawable.library_add,
                contentDescription = stringResource(R.string.add_to_playlist),
            )
        }
    }
}

// ========== V10 EDITORIAL HELPERS ==========

@Composable
private fun RowScope.EditorialSegmentedButton(
    onClick: () -> Unit,
    accent: Color,
    field: Color,
    checked: Boolean = false,
    isToggle: Boolean = false,
    enabled: Boolean = true,
    isFirst: Boolean = false,
    isLast: Boolean = false,
    iconResId: Int,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current

    val containerColor by animateColorAsState(
        targetValue = when {
            !enabled -> accent.copy(alpha = 0.04f)
            isToggle && checked -> accent
            else -> accent.copy(alpha = 0.08f)
        },
        label = "EditorialSegmentedBg",
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            !enabled -> accent.copy(alpha = 0.38f)
            isToggle && checked -> field
            else -> accent
        },
        label = "EditorialSegmentedFg",
    )
    val shape = editorialGroupedItemShape(isFirst = isFirst, isLast = isLast)
    Box(
        modifier =
            modifier
                .weight(1f)
                .height(44.dp)
                .clip(shape)
                .background(containerColor)
                .semantics {
                    if (isToggle) {
                        role = Role.Switch
                        toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
                    } else {
                        role = Role.Button
                    }
                }
                .clickable(enabled = enabled) {
                    if (isToggle) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                    onClick()
                },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconResId),
            contentDescription = contentDescription,
            tint = contentColor,
            modifier = Modifier.size(20.dp),
        )
    }
}

private val EditorialGroupedFirstShape =
    RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp, topEnd = 8.dp, bottomEnd = 8.dp)
private val EditorialGroupedMiddleShape = RoundedCornerShape(8.dp)
private val EditorialGroupedLastShape =
    RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp, topEnd = 20.dp, bottomEnd = 20.dp)

private fun editorialGroupedItemShape(isFirst: Boolean, isLast: Boolean): RoundedCornerShape {
    return when {
        isFirst -> EditorialGroupedFirstShape
        isLast -> EditorialGroupedLastShape
        else -> EditorialGroupedMiddleShape
    }
}
