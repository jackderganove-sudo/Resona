/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.extras

import android.content.ActivityNotFoundException
import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.TagLostException
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.component.DefaultDialog
import moe.rukamori.archivetune.utils.rememberPreference
import timber.log.Timber

/** Whether menus offer to write a sticker: the phone has NFC and the extra is switched on. */
@Composable
fun rememberNfcPlaylistsOffered(): Boolean {
    val context = LocalContext.current
    val hasNfc = remember(context) { NfcAdapter.getDefaultAdapter(context) != null }
    val enabled by rememberPreference(NfcPlaylistsKey, true)
    return hasNfc && enabled
}

private enum class WriteState(
    @StringRes val message: Int,
) {
    WAITING(R.string.resona_nfc_hold),
    NOT_EMPTY(R.string.resona_nfc_not_empty),
    WRITTEN(R.string.resona_nfc_written),
    READ_ONLY(R.string.resona_nfc_read_only),
    TOO_SMALL(R.string.resona_nfc_too_small),
    UNSUPPORTED(R.string.resona_nfc_unsupported),
    LOST(R.string.resona_nfc_lost),
}

/** Writes on the sticker. Slow, never on the main thread. */
private fun write(tag: Tag, link: NfcPlaylistLink, overwrite: Boolean): WriteState {
    val message = NdefMessage(NdefRecord.createUri(link.toUri()))
    return try {
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            ndef.use {
                it.connect()
                val old = it.cachedNdefMessage?.records?.filter { record -> record.tnf != NdefRecord.TNF_EMPTY }.orEmpty()
                val foreign = old.any { record -> NfcPlaylistLink.parse(record.toUri()?.toString()) == null }
                when {
                    !it.isWritable -> WriteState.READ_ONLY
                    message.toByteArray().size > it.maxSize -> WriteState.TOO_SMALL
                    foreign && !overwrite -> WriteState.NOT_EMPTY
                    else -> {
                        it.writeNdefMessage(message)
                        WriteState.WRITTEN
                    }
                }
            }
        } else {
            val blank = NdefFormatable.get(tag) ?: return WriteState.UNSUPPORTED
            blank.use {
                it.connect()
                it.format(message)
            }
            WriteState.WRITTEN
        }
    } catch (e: TagLostException) {
        WriteState.LOST
    } catch (e: Exception) {
        // IOException when the phone moved, FormatException or SecurityException from odd stickers.
        Timber.w(e, "NFC sticker could not be written")
        WriteState.LOST
    }
}

/** "Hold the sticker to the phone": writes a playlist on every sticker that is held to it while open. */
@Composable
fun NfcPlaylistWriterDialog(
    playlistName: String,
    localId: String?,
    browseId: String?,
    onDismiss: () -> Unit,
) {
    val activity = LocalActivity.current
    val adapter = remember(activity) { activity?.let(NfcAdapter::getDefaultAdapter) }
    var nfcOn by remember { mutableStateOf(adapter?.isEnabled == true) }
    var state by remember { mutableStateOf(WriteState.WAITING) }
    var overwrite by remember { mutableStateOf(false) }
    var shuffle by rememberSaveable { mutableStateOf(false) }
    val onTag by rememberUpdatedState { tag: Tag ->
        val result = write(tag, NfcPlaylistLink(localId, browseId, shuffle), overwrite)
        // The sticker is still at the phone: without this it would start the playlist once the dialog closes.
        if (result == WriteState.WRITTEN) runCatching { adapter?.ignore(tag, IGNORE_MS, null, null) }
        activity?.runOnUiThread {
            state = result
            if (result == WriteState.WRITTEN) overwrite = false
        }
        Unit
    }

    LifecycleResumeEffect(adapter) {
        // Comes back from the system's NFC settings.
        nfcOn = adapter?.isEnabled == true
        if (activity != null && nfcOn) {
            adapter?.enableReaderMode(activity, { tag -> onTag(tag) }, READER_FLAGS, null)
        }
        onPauseOrDispose { if (activity != null) adapter?.disableReaderMode(activity) }
    }

    DefaultDialog(
        onDismiss = onDismiss,
        icon = { Icon(painterResource(R.drawable.resona_nfc), contentDescription = null, modifier = Modifier.size(32.dp)) },
        title = { Text(stringResource(R.string.resona_nfc_write)) },
        buttons = {
            when {
                !nfcOn ->
                    TextButton(
                        onClick = {
                            try {
                                activity?.startActivity(Intent(Settings.ACTION_NFC_SETTINGS))
                            } catch (e: ActivityNotFoundException) {
                                Timber.w(e, "No NFC settings on this phone")
                            }
                        },
                    ) { Text(stringResource(R.string.resona_nfc_turn_on)) }

                state == WriteState.NOT_EMPTY ->
                    TextButton(
                        onClick = {
                            overwrite = true
                            state = WriteState.WAITING
                        },
                    ) { Text(stringResource(R.string.resona_nfc_overwrite)) }
            }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    ) {
        Text(
            text = if (nfcOn) stringResource(state.message, playlistName) else stringResource(R.string.resona_nfc_off),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp)
                    .toggleable(value = shuffle, role = Role.Switch) {
                        shuffle = it
                        if (state == WriteState.WRITTEN) state = WriteState.WAITING
                    },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.resona_nfc_shuffle), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = shuffle, onCheckedChange = null)
        }
    }
}

private const val IGNORE_MS = 1_500
private const val READER_FLAGS =
    NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V
