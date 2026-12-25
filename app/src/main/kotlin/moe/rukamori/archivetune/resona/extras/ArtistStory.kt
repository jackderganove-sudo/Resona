/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.extras

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.ArtistSongPlays
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.playback.queues.Queue
import moe.rukamori.archivetune.playback.queues.YouTubeQueue
import moe.rukamori.archivetune.resona.sources.isOtherSourceMediaId
import moe.rukamori.archivetune.ui.component.ImmersiveDetailColors
import moe.rukamori.archivetune.utils.isLocalMediaId
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** What the play history says about one artist, without the songs' titles. */
data class ArtistStoryFacts(
    val firstSongId: String,
    val firstPlayed: LocalDateTime,
    /** Null while no song was heard to the end at least twice. */
    val favouriteSongId: String?,
    val favouritePlays: Int,
    val totalMs: Long,
    /** Part of the time comes from an imported history and is only estimated. */
    val timeIsEstimated: Boolean,
) {
    companion object {
        private const val MIN_FAVOURITE_PLAYS = 2

        fun of(songs: List<ArtistSongPlays>): ArtistStoryFacts? {
            val first = songs.minByOrNull { it.firstPlayed } ?: return null
            val favourite =
                songs
                    .filter { it.fullPlays >= MIN_FAVOURITE_PLAYS }
                    .maxWithOrNull(compareBy(ArtistSongPlays::fullPlays, ArtistSongPlays::totalMs))
            return ArtistStoryFacts(
                firstSongId = first.songId,
                firstPlayed = first.firstPlayed,
                favouriteSongId = favourite?.songId,
                favouritePlays = favourite?.fullPlays ?: 0,
                totalMs = songs.sumOf { it.totalMs },
                timeIsEstimated = songs.any { it.importedPlays > 0 },
            )
        }
    }
}

data class ArtistStory(
    val facts: ArtistStoryFacts,
    val firstSong: Song,
    val favouriteSong: Song?,
) {
    companion object {
        /** Null while nothing by this artist was heard yet. */
        @OptIn(ExperimentalCoroutinesApi::class)
        fun observe(database: MusicDatabase, artistId: String): Flow<ArtistStory?> =
            database
                .artistSongPlays(artistId)
                .map(ArtistStoryFacts::of)
                .distinctUntilChanged()
                .mapLatest { facts ->
                    if (facts == null) return@mapLatest null
                    val songs = database.getSongsByIds(listOfNotNull(facts.firstSongId, facts.favouriteSongId)).associateBy { it.id }
                    songs[facts.firstSongId]?.let { ArtistStory(facts, it, songs[facts.favouriteSongId]) }
                }
    }
}

/** YouTube songs go on with their radio, everything else plays on its own. */
private fun Song.storyQueue(): Queue =
    if (id.isLocalMediaId() || id.isOtherSourceMediaId() || song.isLocal) {
        ListQueue(title = song.title, items = listOf(toMediaItem()))
    } else {
        YouTubeQueue.radio(toMediaMetadata())
    }

/** "You and this artist": first song, time listened, favourite song. Tapping a song plays it. */
@Composable
fun ArtistStoryCard(
    story: ArtistStory,
    artistName: String,
    colors: ImmersiveDetailColors,
    onPlay: (Queue) -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = LocalConfiguration.current.locales[0]
    val firstDate =
        remember(story.facts.firstPlayed, locale) {
            story.facts.firstPlayed.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale))
        }
    Box(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Card(
            shape = MaterialTheme.shapes.large,
            colors =
                CardDefaults.cardColors(
                    containerColor = colors.content.copy(alpha = 0.07f),
                    contentColor = colors.content,
                ),
            modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
        ) {
            Column(Modifier.padding(vertical = 12.dp)) {
                Text(
                    text = stringResource(R.string.resona_artist_story_heading, artistName),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                StoryRow(
                    label = stringResource(R.string.resona_artist_story_first),
                    title = story.firstSong.song.title,
                    detail = firstDate,
                    thumbnailUrl = story.firstSong.song.thumbnailUrl,
                    icon = R.drawable.music_note,
                    colors = colors,
                    onClick = { onPlay(story.firstSong.storyQueue()) },
                )
                if (story.facts.totalMs >= 60_000L) {
                    StoryRow(
                        label = stringResource(R.string.resona_artist_story_time),
                        title = listeningTime(story.facts.totalMs, story.facts.timeIsEstimated),
                        detail = null,
                        thumbnailUrl = null,
                        icon = R.drawable.timer,
                        colors = colors,
                        onClick = null,
                    )
                }
                story.favouriteSong?.let { favourite ->
                    StoryRow(
                        label = stringResource(R.string.resona_artist_story_favourite),
                        title = favourite.song.title,
                        detail =
                            pluralStringResource(
                                R.plurals.resona_artist_story_plays,
                                story.facts.favouritePlays,
                                story.facts.favouritePlays,
                            ),
                        thumbnailUrl = favourite.song.thumbnailUrl,
                        icon = R.drawable.favorite,
                        colors = colors,
                        onClick = { onPlay(favourite.storyQueue()) },
                    )
                }
            }
        }
    }
}

@Composable
private fun listeningTime(totalMs: Long, estimated: Boolean): String {
    val minutes = (totalMs / 60_000L).toInt()
    val hours = minutes / 60
    val time =
        when {
            hours == 0 -> pluralStringResource(R.plurals.resona_artist_story_minutes, minutes, minutes)
            hours < 10 && minutes % 60 > 0 -> stringResource(R.string.resona_artist_story_hours_minutes, hours, minutes % 60)
            else -> pluralStringResource(R.plurals.resona_artist_story_hours, hours, hours)
        }
    return if (estimated) stringResource(R.string.resona_artist_story_about, time) else time
}

@Composable
private fun StoryRow(
    label: String,
    title: String,
    detail: String?,
    thumbnailUrl: String?,
    icon: Int,
    colors: ImmersiveDetailColors,
    onClick: (() -> Unit)?,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(
                    enabled = onClick != null,
                    onClickLabel = stringResource(R.string.play),
                    role = Role.Button,
                ) { onClick?.invoke() }
                .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(colors.content.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), contentDescription = null, tint = colors.accent, modifier = Modifier.size(24.dp))
            if (thumbnailUrl != null) {
                AsyncImage(
                    model = thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = colors.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.content, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.contentVariant, maxLines = 1)
            }
        }
    }
}
