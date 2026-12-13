/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.player

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.resona.sources.MixcloudNowPlayingLine
import moe.rukamori.archivetune.resona.sources.isMixcloudMediaId
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.unit.dp

/**
 * Renders a comma-separated artist line where **each artist name is individually tappable**.
 *
 * This is a generic, single-purpose leaf primitive (think "a smarter Text") — it owns the only
 * tricky bit of the artist line: mapping a tap position back to the artist span underneath it.
 * It carries no style opinions of its own, so every player style can reuse it without this file
 * ever needing changes when a new style is added.
 *
 * Note on marquee: callers typically apply [androidx.compose.foundation.basicMarquee] via
 * [modifier]. Hit-testing uses the static [TextLayoutResult], so a tap landing during the marquee
 * scroll resolves against the un-scrolled layout. This matches the pre-existing behavior of the
 * classic player and is acceptable for the short, rarely-scrolling artist line.
 */
@Composable
fun ClickableArtists(
    artists: List<MediaMetadata.Artist>,
    onArtistClick: (artistId: String) -> Unit,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val annotatedString = remember(artists) {
        buildAnnotatedString {
            artists.forEachIndexed { index, artist ->
                pushStringAnnotation(tag = "artist_${artist.id.orEmpty()}", annotation = artist.id.orEmpty())
                append(artist.name)
                pop()
                if (index != artists.lastIndex) append(", ")
            }
        }
    }

    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }

    // Resona round 17: mixes get a second line (origin badge + current track of the mix).
    val mixcloudMediaId = LocalPlayerConnection.current?.mediaMetadata?.collectAsState()?.value?.id
        ?.takeIf { it.isMixcloudMediaId() && artists.any { a -> a.id?.startsWith("mixcloud:") == true } }
    if (mixcloudMediaId != null) {
        Column(modifier = modifier) {
            ArtistText(annotatedString, style, color, textAlign, Modifier, onArtistClick, onLongClick)
            MixcloudNowPlayingLine(mixcloudMediaId, Modifier.padding(top = 2.dp))
        }
        return
    }
    // SoundCloud: Cloudmark badge (opens soundcloud.com) and the Go+ preview hint.
    val soundcloudMediaId = LocalPlayerConnection.current?.mediaMetadata?.collectAsState()?.value?.id
        ?.takeIf { it.startsWith("soundcloud:") && artists.any { a -> a.id?.startsWith("soundcloud:") == true } }
    if (soundcloudMediaId != null) {
        Column(modifier = modifier) {
            ArtistText(annotatedString, style, color, textAlign, Modifier, onArtistClick, onLongClick)
            moe.rukamori.archivetune.resona.sources.SoundCloudNowPlayingLine(soundcloudMediaId, Modifier.padding(top = 2.dp))
        }
        return
    }
    ArtistText(annotatedString, style, color, textAlign, modifier, onArtistClick, onLongClick)
}

@Composable
private fun ArtistText(
    annotatedString: androidx.compose.ui.text.AnnotatedString,
    style: TextStyle,
    color: Color,
    textAlign: TextAlign?,
    modifier: Modifier,
    onArtistClick: (artistId: String) -> Unit,
    onLongClick: (() -> Unit)?,
) {
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }

    Text(
        text = annotatedString,
        style = style,
        color = color,
        textAlign = textAlign,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { layoutResult = it },
        modifier = modifier.pointerInput(annotatedString) {
            detectTapGestures(
                onTap = { offset ->
                    val layout = layoutResult ?: return@detectTapGestures
                    val position = layout.getOffsetForPosition(offset)
                    annotatedString.getStringAnnotations(position, position)
                        .firstOrNull()
                        ?.let { onArtistClick(it.item) }
                },
                onLongPress = onLongClick?.let { handler -> { handler() } },
            )
        },
    )
}
