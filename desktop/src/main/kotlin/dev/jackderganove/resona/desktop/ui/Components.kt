package dev.jackderganove.resona.desktop.ui

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import coil3.compose.AsyncImage
import dev.jackderganove.resona.desktop.data.Track

@Composable
fun Artwork(url: String?, size: Dp, modifier: Modifier = Modifier, corner: Dp = 6.dp) {
    Box(
        modifier.size(size).clip(RoundedCornerShape(corner)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.MusicNote, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(size / 2.5f))
        if (url != null) AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(size))
    }
}

fun formatTime(seconds: Double): String {
    val s = seconds.toLong().coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** One song row; right click opens play next / queue / radio. */
@Composable
fun TrackRow(
    model: AppModel,
    track: Track,
    currentId: String?,
    onClick: () -> Unit,
    subtitleExtra: String? = null,
    extraMenu: List<ContextMenuItem> = emptyList(),
) {
    val s = model.strings
    val current = currentId == track.id
    ContextMenuArea(
        items = {
            listOf(
                ContextMenuItem(s.playNext) { model.player.playNext(track) },
                ContextMenuItem(s.enqueue) { model.player.enqueue(track) },
                ContextMenuItem(s.radio) { model.player.playRadio(track) },
                ContextMenuItem(s.t("An Position einfügen…", "Insert at position…")) { model.insertTarget = track },
                ContextMenuItem(s.t("Herunterladen", "Download")) { model.download(listOf(track)) },
            ) + model.playlists.take(10).map { p -> ContextMenuItem(s.t("Zu „${p.name}“ hinzufügen", "Add to “${p.name}”")) { model.addToPlaylist(p.id, track) } } +
                ContextMenuItem(s.t("Neue Playlist mit diesem Song", "New playlist with this song")) { model.newPlaylistWith(track) } + (track.webUrl?.let { u -> listOf(ContextMenuItem(s.t("Im Browser öffnen", "Open in browser")) { dev.jackderganove.resona.desktop.system.UpdateCheck.openInBrowser(u) }) } ?: emptyList()) + extraMenu
        },
    ) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(track.thumbnail, 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    track.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    listOfNotNull(track.artists.takeIf { it.isNotBlank() }, track.album, subtitleExtra).joinToString(" · "),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            SourceBadge(track.source)
            Spacer(Modifier.width(6.dp))
            if (current) {
                Icon(Icons.Filled.GraphicEq, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 8.dp).size(18.dp))
            }
            track.durationMs?.let {
                Text(formatTime(it / 1000.0), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = modifier.padding(vertical = 8.dp))
}

@Composable
fun EmptyHint(text: String) {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

val RowGap = Arrangement.spacedBy(12.dp)

/** Runs [action] on Enter (the desktop text field has no IME action button). */
fun Modifier.onEnter(action: () -> Unit): Modifier =
    this.then(
        Modifier.onPreviewKeyEvent { e ->
            if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) {
                action()
                true
            } else {
                false
            }
        },
    )
