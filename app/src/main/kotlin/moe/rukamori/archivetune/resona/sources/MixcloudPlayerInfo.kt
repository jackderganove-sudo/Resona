/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.sources

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.sources.MixcloudSourceWeb
import moe.rukamori.archivetune.sources.SourceId
import moe.rukamori.archivetune.sources.indexAt
import moe.rukamori.archivetune.utils.makeTimeString

/** "Search this track on YouTube Music" requests; MainActivity navigates (it owns the NavController). */
object SourceSearchRequests {
    private val _requests = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val requests: SharedFlow<String> = _requests.asSharedFlow()

    fun search(query: String) {
        _requests.tryEmit(query)
    }
}

/**
 * Round 17 point 3: player line under the artist for mixes – origin badge (tap opens the mix
 * on mixcloud.com) and the track playing now from the mix sections (tap: tracklist).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MixcloudNowPlayingLine(mediaId: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val player = LocalPlayerConnection.current?.player
    val allSections by MixcloudPlayback.sections.collectAsStateWithLifecycle()
    val sections = allSections[mediaId].orEmpty()
    var positionMs by remember { mutableLongStateOf(0L) }
    var showTracklist by remember { mutableStateOf(false) }
    LaunchedEffect(player, mediaId) {
        while (player != null) {
            positionMs = player.currentPosition
            delay(1000)
        }
    }
    val index = sections.indexAt(positionMs / 1000.0)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier,
    ) {
        SourceBadge(
            SourceId.MIXCLOUD,
            Modifier.clickable {
                val url = MixcloudSourceWeb.url(ResonaSources.keyOf(mediaId))
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            },
        )
        if (index >= 0) {
            Text(
                text = sections[index].label,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).clickable { showTracklist = true },
            )
        } else if (sections.isNotEmpty()) {
            Text(
                text = stringResource(R.string.resona_mixcloud_tracklist),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.clickable { showTracklist = true },
            )
        }
    }
    if (showTracklist) {
        moe.rukamori.archivetune.resona.liquid.ResonaGlassBottomSheet(onDismissRequest = { showTracklist = false }) {
            Text(
                stringResource(R.string.resona_mixcloud_tracklist),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            LazyColumn(Modifier.padding(bottom = 24.dp)) {
                itemsIndexed(sections) { i, section ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    player?.seekTo(section.startSeconds * 1000L)
                                    showTracklist = false
                                }.padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                    ) {
                        Text(
                            makeTimeString(section.startSeconds * 1000L),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 12.dp),
                        )
                        Text(
                            section.label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (i == index) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!section.isChapter) {
                            IconButton(onClick = {
                                showTracklist = false
                                SourceSearchRequests.search(section.label.replace(" – ", " "))
                            }) {
                                Icon(
                                    painterResource(R.drawable.search),
                                    contentDescription = stringResource(R.string.resona_mixcloud_search_on_youtube),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
