/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.sources

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.sources.SourceId

/**
 * Round 17: small origin badge for content that is not from YouTube Music (the default
 * source gets none). Subtitle size, translucent pill, readable on light and dark.
 * Mixcloud: neutral cloud symbol + "Mixcloud" (no logo licence for third-party apps).
 * SoundCloud: the official orange Cloudmark + "SoundCloud" (allowed unchanged, with a link).
 */
@Composable
fun SourceBadge(source: SourceId, modifier: Modifier = Modifier) {
    if (source == SourceId.YOUTUBE) return
    val label = source.displayName
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier =
            modifier
                .semantics { contentDescription = "via $label" }
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), RoundedCornerShape(50))
                .padding(horizontal = 6.dp, vertical = 1.dp),
    ) {
        if (source == SourceId.SOUNDCLOUD) {
            // Brand colour kept: Image instead of a tinted Icon.
            androidx.compose.foundation.Image(
                painter = painterResource(R.drawable.resona_source_soundcloud),
                contentDescription = null,
                modifier = Modifier.size(13.dp),
            )
        } else {
            Icon(
                painter = painterResource(R.drawable.resona_source_cloud),
                contentDescription = null,
                modifier = Modifier.size(11.dp),
            )
        }
        Text(text = label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

@Composable
fun SourceBadge(mediaId: String?, modifier: Modifier = Modifier) = SourceBadge(mediaId.mediaSource(), modifier)
