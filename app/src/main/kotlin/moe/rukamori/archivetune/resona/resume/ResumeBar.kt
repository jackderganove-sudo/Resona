/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.resume

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.playback.PlayerConnection
import moe.rukamori.archivetune.utils.makeTimeString

/** "Going on at 42:10", with the way back to the beginning. */
@Composable
fun ResumeBar(
    connection: PlayerConnection,
    modifier: Modifier = Modifier,
) {
    val resume = connection.service.resumeLongTracks
    val notice by resume.notice.collectAsStateWithLifecycle()
    // Keeps its text while it fades out.
    var shown by remember { mutableStateOf<ResumeNotice?>(null) }
    LaunchedEffect(notice) { notice?.let { shown = it } }
    AnimatedVisibility(
        visible = notice != null,
        enter = fadeIn() + slideInVertically { -it / 2 },
        exit = fadeOut() + slideOutVertically { -it / 2 },
        modifier = modifier,
    ) {
        shown?.let {
            Snackbar(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
                action = {
                    TextButton(onClick = resume::startFromBeginning) {
                        Text(stringResource(R.string.resona_resume_restart), color = MaterialTheme.colorScheme.primary)
                    }
                },
            ) {
                Text(stringResource(R.string.resona_resume_notice, makeTimeString(it.positionMs)))
            }
        }
    }
}
