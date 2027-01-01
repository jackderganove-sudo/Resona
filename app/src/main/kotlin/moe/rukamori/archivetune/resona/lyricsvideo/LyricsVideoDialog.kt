/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.lyricsvideo

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.withScale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.resona.extras.LyricsVideoKey
import moe.rukamori.archivetune.utils.rememberPreference
import timber.log.Timber

/** "Share as video" in the dialog that shares lyrics; missing without timed lines or when switched off. */
@Composable
fun LyricsVideoShareRow(clip: LyricsVideoClip?, onClick: () -> Unit) {
    val enabled by rememberPreference(LyricsVideoKey, true)
    if (clip == null || !enabled) return
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.slow_motion_video), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(R.string.resona_lyrics_video_share), fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** Shows the moving (silent) preview, renders the video and hands it to the share menu. */
@Composable
fun LyricsVideoDialog(clip: LyricsVideoClip, mediaMetadata: MediaMetadata?, onDismissRequest: () -> Unit) {
    val context = LocalContext.current
    val connection = LocalPlayerConnection.current
    val scope = rememberCoroutineScope()
    // All taken now: the player may have moved on to the next song when the user taps the button.
    val shared = remember(clip) { mediaMetadata }
    val title = shared?.title.orEmpty()
    val artist = shared?.artists?.joinToString { it.name }.orEmpty()
    val sound = remember(clip) { connection?.service?.lyricsVideoSound(clip.songId) }
    val art by produceState<LyricsVideoArt?>(null, clip) {
        value = LyricsVideoArt.load(context, shared?.thumbnailUrl)
    }
    var job by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var failed by remember { mutableStateOf(false) }

    fun share() {
        val pictures = art ?: return
        val source = sound ?: return
        failed = false
        progress = 0f
        job =
            scope.launch {
                try {
                    val uri =
                        LyricsVideoExporter.export(
                            context = context,
                            clip = clip,
                            sound = source,
                            painter = LyricsVideoPainter(clip, pictures, title, artist),
                            art = pictures,
                            onProgress = { progress = it },
                        )
                    shareVideo(context, uri)
                    onDismissRequest()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.tag("LyricsVideo").w(e, "export")
                    failed = true
                } finally {
                    job = null
                }
            }
    }

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(
                modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(stringResource(R.string.resona_lyrics_video_share), style = MaterialTheme.typography.titleLarge)
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    val shown = Modifier.aspectRatio(9f / 16f, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(24.dp))
                    when (val pictures = art) {
                        null -> CircularProgressIndicator()
                        else -> Preview(clip, pictures, title, artist, moving = job == null, modifier = shown)
                    }
                }
                Column(
                    modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (job != null) {
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    }
                    val seconds = ((clip.durationMs + 500) / 1000).toInt()
                    Text(
                        text =
                            when {
                                sound == null -> stringResource(R.string.resona_lyrics_video_other_song)
                                failed -> stringResource(R.string.resona_lyrics_video_failed)
                                job != null -> stringResource(R.string.resona_lyrics_video_rendering)
                                clip.shortened -> stringResource(R.string.resona_lyrics_video_shortened, seconds)
                                else -> stringResource(R.string.resona_lyrics_video_info, seconds)
                            },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (failed || sound == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = {
                                // While rendering it only stops that, and the preview stays.
                                job?.cancel() ?: onDismissRequest()
                            },
                        ) {
                            Text(stringResource(R.string.cancel))
                        }
                        Button(onClick = ::share, enabled = job == null && art != null && sound != null) {
                            Text(stringResource(R.string.share))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Preview(clip: LyricsVideoClip, art: LyricsVideoArt, title: String, artist: String, moving: Boolean, modifier: Modifier) {
    val painter = remember(clip, art, title, artist) { LyricsVideoPainter(clip, art, title, artist) }
    var elapsedMs by remember(clip) { mutableLongStateOf(0L) }
    LaunchedEffect(clip, moving) {
        if (!moving) return@LaunchedEffect
        val start = withFrameMillis { it } - elapsedMs
        while (true) withFrameMillis { elapsedMs = (it - start) % clip.durationMs }
    }
    Canvas(modifier) {
        val songMs = clip.startMs + elapsedMs
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.withScale(size.width / LyricsVideoPainter.WIDTH, size.height / LyricsVideoPainter.HEIGHT) {
                painter.drawBackground(this, songMs)
                painter.drawText(this, songMs)
            }
        }
    }
}

private fun shareVideo(context: Context, uri: android.net.Uri) {
    val intent =
        Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    context.startActivity(Intent.createChooser(intent, context.getString(R.string.share_lyrics)))
}
