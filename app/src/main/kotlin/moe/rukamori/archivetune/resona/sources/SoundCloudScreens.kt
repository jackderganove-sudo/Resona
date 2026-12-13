/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.sources

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.sources.ItemKind
import moe.rukamori.archivetune.sources.Page
import moe.rukamori.archivetune.sources.SourceId
import moe.rukamori.archivetune.sources.SourceItem

/** Round 17 point 4: SoundCloud search, artist profiles, playlists and albums. */
object SoundCloudRoutes {
    const val USER = "soundcloud/user/{id}?title={title}"
    const val PLAYLIST = "soundcloud/playlist/{id}?title={title}"

    fun user(item: SourceItem) = user(item.key, item.title)
    fun user(id: String, title: String) = "soundcloud/user/${Uri.encode(id)}?title=${Uri.encode(title)}"
    fun playlist(item: SourceItem) = "soundcloud/playlist/${Uri.encode(item.key)}?title=${Uri.encode(item.title)}"
}

@Composable
fun SoundCloudSearchResults(query: String, navController: NavController, modifier: Modifier = Modifier) {
    var kind by rememberSaveable { mutableStateOf(ItemKind.TRACK) }
    val vm: MixcloudListViewModel = viewModel(key = "soundcloud-search")
    LaunchedEffect(query, kind) {
        vm.load("sc:$kind:$query") { offset -> ResonaSources.soundcloud.search(query, kind, offset) }
    }
    Column(modifier) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            listOf(
                ItemKind.TRACK to R.string.resona_soundcloud_tracks,
                ItemKind.ARTIST to R.string.resona_soundcloud_artists,
                ItemKind.PLAYLIST to R.string.resona_soundcloud_playlists,
                ItemKind.ALBUM to R.string.resona_soundcloud_albums,
            ).forEach { (k, label) ->
                FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(stringResource(label)) })
            }
        }
        MixcloudItemList(vm, navController, title = query, source = SourceId.SOUNDCLOUD)
    }
}

/** Artist profile: tracks or playlists/albums of one SoundCloud user. */
@Composable
fun SoundCloudUserScreen(userId: String, title: String, navController: NavController) {
    var showSets by rememberSaveable { mutableStateOf(false) }
    val vm: MixcloudListViewModel = viewModel(key = "soundcloud-user:$userId")
    LaunchedEffect(userId, showSets) {
        vm.load("user:$userId:$showSets") { offset ->
            if (showSets) {
                ResonaSources.soundcloud.userPlaylists(userId, offset)
            } else {
                ResonaSources.soundcloud.userTracks(userId, offset)
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(top = 48.dp)) {
        SourceHeader(title, SourceId.SOUNDCLOUD)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
            FilterChip(selected = !showSets, onClick = { showSets = false }, label = { Text(stringResource(R.string.resona_soundcloud_tracks)) })
            FilterChip(selected = showSets, onClick = { showSets = true }, label = { Text(stringResource(R.string.resona_soundcloud_playlists)) })
        }
        MixcloudItemList(vm, navController, title = title, playAsList = true, source = SourceId.SOUNDCLOUD)
    }
}

/** Playlist or album: all tracks, played as a list. */
@Composable
fun SoundCloudPlaylistScreen(playlistId: String, title: String, navController: NavController) {
    val vm: MixcloudListViewModel = viewModel(key = "soundcloud-playlist:$playlistId")
    LaunchedEffect(playlistId) {
        vm.load("playlist:$playlistId") { offset ->
            if (offset > 0) return@load Page(emptyList(), null)
            Page(ResonaSources.soundcloud.playlist(playlistId).second, null)
        }
    }
    Column(Modifier.fillMaxSize().padding(top = 48.dp)) {
        SourceHeader(title, SourceId.SOUNDCLOUD)
        MixcloudItemList(vm, navController, title = title, playAsList = true, source = SourceId.SOUNDCLOUD)
    }
}

@Composable
internal fun SourceHeader(title: String, source: SourceId) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        SourceBadge(source)
    }
}

/** "Vorschau" pill for Go+ tracks (30-s preview only). */
@Composable
internal fun PreviewLabel(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.resona_soundcloud_preview),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onTertiaryContainer,
        maxLines = 1,
        modifier = modifier
            .background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(50))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/**
 * Player line under the artist for SoundCloud tracks: Cloudmark badge (tap opens the
 * track on soundcloud.com) and, for Go+ tracks, the preview hint with
 * "Search on YouTube Music".
 */
@Composable
fun SoundCloudNowPlayingLine(mediaId: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val preview by SoundCloudPlayback.preview.collectAsStateWithLifecycle()
    var webUrl by remember(mediaId) { mutableStateOf<String?>(null) }
    LaunchedEffect(mediaId) {
        webUrl = runCatching { ResonaSources.soundcloud.details(ResonaSources.keyOf(mediaId)).webUrl }.getOrNull()
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SourceBadge(
                SourceId.SOUNDCLOUD,
                Modifier.clickable(enabled = webUrl != null) {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, webUrl!!.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                },
            )
            if (preview?.mediaId == mediaId) PreviewLabel()
        }
        val notice = preview
        if (notice != null && notice.mediaId == mediaId) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.resona_soundcloud_preview_hint),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    modifier = Modifier.weight(1f, fill = false),
                )
                TextButton(onClick = { SourceSearchRequests.search(notice.query) }) {
                    Text(stringResource(R.string.resona_mixcloud_search_on_youtube_short))
                }
            }
        }
    }
}
