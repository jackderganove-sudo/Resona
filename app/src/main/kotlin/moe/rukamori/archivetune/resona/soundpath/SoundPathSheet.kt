/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.soundpath

import android.content.Context
import android.media.AudioManager
import android.media.AudioTrack
import androidx.annotation.DrawableRes
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.media3.common.DeviceInfo
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import moe.rukamori.archivetune.LocalDownloadUtil
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.AudioNormalizationKey
import moe.rukamori.archivetune.constants.CrossfadeDurationKey
import moe.rukamori.archivetune.constants.CrossfadeEnabledKey
import moe.rukamori.archivetune.constants.VolumeBoostDbKey
import moe.rukamori.archivetune.db.entities.FormatEntity
import moe.rukamori.archivetune.utils.isLocalMediaId
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.playback.PlayerConnection
import moe.rukamori.archivetune.resona.autoeq.ResonaAutoEq
import moe.rukamori.archivetune.resona.boost.VolumeBoost
import moe.rukamori.archivetune.resona.karaoke.KaraokeMix
import moe.rukamori.archivetune.resona.karaoke.KaraokeStatus
import moe.rukamori.archivetune.resona.karaoke.ResonaKaraoke
import moe.rukamori.archivetune.resona.liquid.ResonaGlassBottomSheet
import moe.rukamori.archivetune.resona.lossless.PlayingQuality
import moe.rukamori.archivetune.resona.sources.mediaSource
import moe.rukamori.archivetune.resona.speakers.OutputEq
import moe.rukamori.archivetune.resona.speakers.OutputKind
import moe.rukamori.archivetune.resona.speakers.Speakers
import moe.rukamori.archivetune.ui.component.MenuRowIcon
import moe.rukamori.archivetune.ui.component.MenuRowTone
import moe.rukamori.archivetune.utils.dataStore
import java.text.DecimalFormat
import kotlin.math.roundToInt

/** Reads the whole path; on the main thread, because the player wants it that way. */
@OptIn(UnstableApi::class)
private fun readSoundPath(
    context: Context,
    connection: PlayerConnection,
    metadata: MediaMetadata,
    format: FormatEntity?,
    prefs: androidx.datastore.preferences.core.Preferences,
    downloaded: Boolean,
): SoundPathInput {
    val service = connection.service
    val player = connection.player
    val audio = connection.localPlayer.audioFormat
    val bitPerfect = service.bitPerfectStatus.value
    val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val output = Speakers.current(context)
    val autoEq = ResonaAutoEq.current
    val imported = service.losslessFiles.isPlaying(metadata.id)
    val quality = format?.let { PlayingQuality.label(it.mimeType, it.codecs, it.bitrate, it.contentLength, metadata.duration) }
    return SoundPathInput(
        sourceName =
            when {
                imported || metadata.id.isLocalMediaId() -> context.getString(R.string.resona_sound_path_file)
                else -> format?.sourceName ?: metadata.id.mediaSource().displayName
            },
        downloaded = downloaded && !imported,
        quality = quality,
        lossless = quality == PlayingQuality.LOSSLESS,
        sampleRate = audio?.sampleRate?.takeIf { it > 0 } ?: format?.sampleRate ?: 0,
        channels = audio?.channelCount?.takeIf { it > 0 } ?: 0,
        casting = player.deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE,
        bitPerfect =
            bitPerfect
                .takeIf { it.active }
                ?.let { SoundPathInput.BitPerfect(it.dacName.orEmpty(), it.exact, it.sampleRateHz, it.outputBits) },
        karaokeVocals = (KaraokeMix.vocalLevel * 100).roundToInt().takeIf { ResonaKaraoke.status.value == KaraokeStatus.Active },
        autoEq = autoEq.profile?.name,
        autoEqStrength = (autoEq.strength * 100).roundToInt(),
        skipSilence = connection.localPlayer.skipSilenceEnabled,
        speed = player.playbackParameters.speed,
        pitch = player.playbackParameters.pitch,
        normalize = prefs[AudioNormalizationKey] ?: true,
        normalizeFactor = service.normalizationFactor,
        appVolume = service.playerVolume.value,
        eq = OutputEq.snapshot(prefs),
        boostDb = VolumeBoost.clamp(prefs[VolumeBoostDbKey] ?: 0),
        crossfadeSeconds = if (prefs[CrossfadeEnabledKey] == true) (prefs[CrossfadeDurationKey] ?: 5f).roundToInt() else 0,
        systemVolume = manager.getStreamVolume(AudioManager.STREAM_MUSIC),
        systemVolumeMax = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
        outputRate = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC),
        outputKind = output.kind,
        outputName = OutputEq.displayName(context, output),
    )
}

/** "Sound path": every station between the source and the headphones, and which of them change the sound. */
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SoundPathSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val connection = LocalPlayerConnection.current ?: return
    val downloads = LocalDownloadUtil.current
    val path by produceState<SoundPath?>(null, connection, context) {
        combine(connection.mediaMetadata, connection.currentFormat, context.dataStore.data, downloads.downloads) { metadata, format, prefs, all ->
            metadata?.let { song ->
                // Right after a song change the format still belongs to the previous song.
                val own = format?.takeIf { it.id == song.id }
                val downloaded = all[song.id]?.state == Download.STATE_COMPLETED
                val read = { SoundPath.of(readSoundPath(context, connection, song, own, prefs, downloaded)) }
                read
            }
        }.collectLatest { read ->
            // Output, volume and effects have no common signal, so look again while the sheet is open.
            while (true) {
                value = read?.invoke()
                delay(REFRESH_MS)
            }
        }
    }
    ResonaGlassBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp)
                .testTag("soundPath"),
        ) {
            Text(
                stringResource(R.string.resona_sound_path_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            path?.let { SoundPathContent(it) }
        }
    }
}

@Composable
private fun SoundPathContent(path: SoundPath) {
    Text(
        text = summary(path),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp, bottom = 20.dp),
    )
    path.steps.forEachIndexed { index, step -> SoundStepRow(step, isLast = index == path.steps.lastIndex) }
    if (path.off.isNotEmpty()) {
        Text(
            text = stringResource(R.string.resona_sound_path_off, path.off.map { stringResource(it.label) }.joinToString()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp),
        )
    }
}

@Composable
private fun summary(path: SoundPath): String =
    when {
        path.steps.any { it is SoundStep.Cast } -> stringResource(R.string.resona_sound_path_summary_cast)
        path.changes == 0 -> stringResource(R.string.resona_sound_path_summary_untouched)
        else -> pluralStringResource(R.plurals.resona_sound_path_summary, path.changes, path.changes)
    }

@Composable
private fun SoundStepRow(step: SoundStep, isLast: Boolean) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            MenuRowIcon(icon = step.icon(), tone = if (step.changes) MenuRowTone.Active else MenuRowTone.Neutral)
            if (!isLast) {
                Box(
                    Modifier
                        .padding(vertical = 4.dp)
                        .width(2.dp)
                        .weight(1f)
                        .background(MaterialTheme.colorScheme.outlineVariant),
                )
            }
        }
        Column(Modifier.weight(1f).padding(top = 2.dp, bottom = if (isLast) 0.dp else 20.dp).fillMaxHeight()) {
            Text(step.title(), style = MaterialTheme.typography.titleMedium)
            step.detail()?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private val SoundEffectOff.label: Int
    get() =
        when (this) {
            SoundEffectOff.KARAOKE -> R.string.resona_karaoke
            SoundEffectOff.AUTO_EQ -> R.string.resona_sound_path_autoeq
            SoundEffectOff.SKIP_SILENCE -> R.string.skip_silence
            SoundEffectOff.TEMPO_PITCH -> R.string.tempo_and_pitch
            SoundEffectOff.NORMALIZE -> R.string.audio_normalization
            SoundEffectOff.EQUALIZER -> R.string.equalizer
            SoundEffectOff.VOLUME_BOOST -> R.string.resona_volume_boost
            SoundEffectOff.CROSSFADE -> R.string.resona_sound_path_crossfade
        }

@DrawableRes
private fun SoundStep.icon(): Int =
    when (this) {
        is SoundStep.Source -> if (downloaded) R.drawable.download else R.drawable.music_note
        is SoundStep.Decoded -> R.drawable.graphic_eq
        is SoundStep.Karaoke -> R.drawable.mic
        is SoundStep.AutoEq, is SoundStep.Equalizer, is SoundStep.BassBoost, is SoundStep.Surround -> R.drawable.equalizer
        SoundStep.SkipSilence -> R.drawable.skip_next
        is SoundStep.TempoPitch -> R.drawable.speed
        is SoundStep.Normalize, is SoundStep.AppVolume, is SoundStep.VolumeBoost, is SoundStep.SystemVolume -> R.drawable.volume_up
        is SoundStep.Crossfade -> R.drawable.graphic_eq
        is SoundStep.Resampled -> R.drawable.sync
        is SoundStep.BitPerfect -> R.drawable.check
        is SoundStep.Output -> moe.rukamori.archivetune.resona.speakers.AudioOutput(kind, name).icon
        SoundStep.Cast -> R.drawable.resona_cast
    }

@Composable
private fun SoundStep.title(): String =
    when (this) {
        is SoundStep.Source -> name
        is SoundStep.Decoded -> stringResource(R.string.resona_sound_path_decoded)
        is SoundStep.Karaoke -> stringResource(R.string.resona_karaoke)
        is SoundStep.AutoEq -> stringResource(R.string.resona_sound_path_autoeq)
        SoundStep.SkipSilence -> stringResource(R.string.skip_silence)
        is SoundStep.TempoPitch -> stringResource(R.string.tempo_and_pitch)
        is SoundStep.Normalize -> stringResource(R.string.audio_normalization)
        is SoundStep.AppVolume -> stringResource(R.string.resona_sound_path_app_volume)
        is SoundStep.Equalizer -> stringResource(R.string.equalizer)
        is SoundStep.BassBoost -> stringResource(R.string.resona_sound_path_bass)
        is SoundStep.Surround -> stringResource(R.string.resona_sound_path_surround)
        is SoundStep.VolumeBoost -> stringResource(R.string.resona_volume_boost)
        is SoundStep.Crossfade -> stringResource(R.string.resona_sound_path_crossfade)
        is SoundStep.SystemVolume -> stringResource(R.string.resona_sound_path_system_volume)
        is SoundStep.Resampled -> stringResource(R.string.resona_sound_path_resampled)
        is SoundStep.BitPerfect -> stringResource(R.string.resona_sound_path_bitperfect)
        is SoundStep.Output -> name.ifBlank { "USB" }
        SoundStep.Cast -> stringResource(R.string.resona_sound_path_cast)
    }

@Composable
private fun SoundStep.detail(): String? =
    when (this) {
        is SoundStep.Source ->
            listOfNotNull(
                quality,
                stringResource(R.string.resona_sound_path_downloaded).takeIf { downloaded },
                stringResource(R.string.resona_sound_path_lossy).takeIf { quality != null && !lossless },
            ).joinToString(" · ").ifEmpty { null }
        is SoundStep.Decoded ->
            when (channels) {
                0 -> kHz(sampleRate)
                1 -> stringResource(R.string.resona_sound_path_mono, kHz(sampleRate))
                2 -> stringResource(R.string.resona_sound_path_stereo, kHz(sampleRate))
                else -> stringResource(R.string.resona_sound_path_channels, kHz(sampleRate), channels)
            }
        is SoundStep.Karaoke -> stringResource(R.string.resona_sound_path_karaoke_detail, vocals)
        is SoundStep.AutoEq -> stringResource(R.string.resona_sound_path_autoeq_detail, profile, strength)
        SoundStep.SkipSilence -> stringResource(R.string.resona_sound_path_silence_detail)
        is SoundStep.TempoPitch -> stringResource(R.string.resona_sound_path_tempo_detail, number(speed), number(pitch))
        is SoundStep.Normalize ->
            stringResource(if (db < 0) R.string.resona_sound_path_quieter else R.string.resona_sound_path_louder, decibel(db))
        is SoundStep.AppVolume -> "$percent %"
        is SoundStep.Equalizer ->
            listOfNotNull(
                stringResource(R.string.resona_sound_path_eq_detail, decibel(lowestDb), decibel(highestDb))
                    .takeIf { lowestDb != 0f || highestDb != 0f },
                stringResource(R.string.resona_sound_path_eq_level, decibel(levelDb)).takeIf { levelDb != 0f },
            ).joinToString(" · ")
        is SoundStep.BassBoost -> "$percent %"
        is SoundStep.Surround -> "$percent %"
        is SoundStep.VolumeBoost -> stringResource(R.string.resona_sound_path_louder, decibel(db.toFloat()))
        is SoundStep.Crossfade -> stringResource(R.string.resona_sound_path_crossfade_detail, seconds)
        is SoundStep.SystemVolume -> stringResource(R.string.resona_sound_path_system_volume_detail, level, max)
        is SoundStep.Resampled -> stringResource(R.string.resona_sound_path_resampled_detail, kHz(from), kHz(to))
        is SoundStep.BitPerfect ->
            listOf(
                stringResource(if (exact) R.string.resona_sound_path_bitperfect_detail else R.string.resona_sound_path_bitperfect_padded),
                "$bits Bit",
                kHz(sampleRate),
            ).joinToString(" · ")
        is SoundStep.Output ->
            when (kind) {
                OutputKind.BLUETOOTH -> stringResource(R.string.resona_sound_path_bluetooth)
                OutputKind.BUILT_IN -> stringResource(R.string.resona_sound_path_speaker)
                else -> null
            }
        SoundStep.Cast -> stringResource(R.string.resona_sound_path_cast_detail)
    }

private fun number(value: Float): String = DecimalFormat("0.##").format(value)

private fun kHz(rate: Int): String = "${DecimalFormat("0.#").format(rate / 1000.0)} kHz"

private fun decibel(db: Float): String = "${DecimalFormat("+0.#;−0.#").format(db)} dB"

private const val REFRESH_MS = 1_000L
