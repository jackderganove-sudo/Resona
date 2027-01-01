/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.recap

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.recap.RecapEntry
import moe.rukamori.archivetune.recap.RecapText
import moe.rukamori.archivetune.ui.player.rememberOfflineArtworkImageRequest
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** "1 Minute", "47 minutes" or "12 hours". */
@Composable
internal fun recapTime(milliseconds: Long): String {
    val minutes = (milliseconds / 60_000L).toInt()
    val hours = minutes / 60
    return when {
        hours == 0 -> pluralStringResource(R.plurals.resona_artist_story_minutes, minutes, minutes)
        hours < 10 && minutes % 60 > 0 -> stringResource(R.string.resona_artist_story_hours_minutes, hours, minutes % 60)
        else -> pluralStringResource(R.plurals.resona_artist_story_hours, hours, hours)
    }
}

/** This period against the same one a year earlier. */
@Composable
internal fun RecapComparisonCard(
    comparison: RecapComparison,
    year: Int,
    month: Int?,
    text: RecapText,
    onEntry: (RecapEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val previous = text.period(comparison.previousYear, month)
    Column(
        modifier
            .widthIn(max = 720.dp)
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surfaceContainer)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (!comparison.hasPrevious) {
            Text(
                stringResource(R.string.resona_recap_compare_nothing, previous),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            return@Column
        }
        val time = comparison.changes.first()
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                when (val delta = RecapDelta.of(time.now, time.before)) {
                    is RecapDelta.Percent ->
                        stringResource(
                            if (delta.more) R.string.resona_recap_compare_more else R.string.resona_recap_compare_less,
                            text.number(delta.percent.toLong()),
                            previous,
                        )
                    is RecapDelta.Times -> stringResource(R.string.resona_recap_compare_times, text.number(delta.factor.toLong()), previous)
                    RecapDelta.Same, RecapDelta.None -> stringResource(R.string.resona_recap_compare_same, previous)
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            comparison.through?.let {
                Text(
                    stringResource(R.string.resona_recap_compare_through, it.format(rememberDateFormat("dMMMM"))),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        if (comparison.months.isNotEmpty()) MonthBars(comparison, year, text)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            comparison.changes.forEach { ChangeRow(it, previous, text) }
        }
        if (comparison.artists.isNotEmpty()) {
            Column {
                Text(
                    stringResource(R.string.resona_recap_compare_artists, previous),
                    Modifier.padding(bottom = 4.dp),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                comparison.artists.forEach { MoveRow(it, previous, text, onEntry) }
            }
        }
        val notes =
            listOfNotNull(
                comparison.historyBegins?.let {
                    stringResource(
                        R.string.resona_recap_compare_gap,
                        it.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(LocalConfiguration.current.locales[0])),
                    )
                },
                if (comparison.estimated) stringResource(R.string.resona_recap_estimated) else null,
            )
        if (notes.isNotEmpty()) {
            Text(notes.joinToString(" "), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun rememberDateFormat(skeleton: String): DateTimeFormatter {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale, skeleton) {
        DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale)
    }
}

/** Two bars per month on one scale. Tapping a month shows its numbers. */
@Composable
private fun MonthBars(comparison: RecapComparison, year: Int, text: RecapText) {
    val colors = MaterialTheme.colorScheme
    val nowColor = colors.primary
    val beforeColor = colors.onSurfaceVariant.copy(alpha = 0.45f)
    val highest = comparison.months.maxOf { maxOf(it.now, it.before) }.coerceAtLeast(1L)
    var selected by rememberSaveable(year) { mutableStateOf<Int?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Legend(nowColor, year.toString())
            Legend(beforeColor, comparison.previousYear.toString())
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            comparison.months.forEach { pair ->
                val description =
                    stringResource(
                        R.string.resona_recap_compare_month,
                        text.month(pair.month),
                        text.minutes(pair.now),
                        comparison.previousYear.toString(),
                        text.minutes(pair.before),
                    )
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (selected == pair.month) colors.onSurface.copy(alpha = 0.08f) else Color.Transparent)
                        .clickable { selected = pair.month.takeIf { it != selected } }
                        .clearAndSetSemantics { contentDescription = description }
                        .padding(top = 6.dp, bottom = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(Modifier.height(112.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
                        Bar(pair.now.toFloat() / highest, nowColor)
                        Bar(pair.before.toFloat() / highest, beforeColor)
                    }
                    Text(
                        text.month(pair.month).take(1).uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
        comparison.months.firstOrNull { it.month == selected }?.let { pair ->
            Text(
                stringResource(
                    R.string.resona_recap_compare_month,
                    text.month(pair.month),
                    text.minutes(pair.now),
                    comparison.previousYear.toString(),
                    text.minutes(pair.before),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun Bar(fraction: Float, color: Color) {
    Box(
        Modifier
            .width(8.dp)
            // A month with a little music still shows a stub.
            .fillMaxHeight(if (fraction > 0f) fraction.coerceIn(0.02f, 1f) else 0f)
            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
            .background(color),
    )
}

@Composable
private fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ChangeRow(change: RecapChange, previous: String, text: RecapText) {
    val value: @Composable (Long) -> String = { if (change.measure == RecapMeasure.TIME) recapTime(it) else text.number(it) }
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(
                    when (change.measure) {
                        RecapMeasure.TIME -> R.string.resona_recap_measure_time
                        RecapMeasure.PLAYS -> R.string.resona_recap_measure_plays
                        RecapMeasure.TRACKS -> R.string.resona_recap_measure_tracks
                        RecapMeasure.ARTISTS -> R.string.resona_recap_measure_artists
                        RecapMeasure.DAYS -> R.string.resona_recap_measure_days
                    },
                ),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                stringResource(R.string.resona_recap_compare_before, previous, value(change.before)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(Modifier.padding(start = 12.dp), horizontalAlignment = Alignment.End) {
            Text(value(change.now), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Text(
                when (val delta = RecapDelta.of(change.now, change.before)) {
                    is RecapDelta.Percent ->
                        stringResource(
                            if (delta.more) R.string.resona_recap_delta_more else R.string.resona_recap_delta_less,
                            text.number(delta.percent.toLong()),
                        )
                    is RecapDelta.Times -> stringResource(R.string.resona_recap_delta_times, text.number(delta.factor.toLong()))
                    RecapDelta.Same -> stringResource(R.string.resona_recap_delta_same)
                    RecapDelta.None -> ""
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MoveRow(move: RecapArtistMove, previous: String, text: RecapText, onEntry: (RecapEntry) -> Unit) {
    val places = move.places
    val description =
        when {
            move.previousRank == null -> stringResource(R.string.resona_recap_move_new_description, previous)
            else -> stringResource(R.string.resona_recap_move_description, text.number(move.previousRank.toLong()), previous)
        }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onEntry(move.entry) }
            .heightIn(min = 52.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text.number(move.rank.toLong()),
            Modifier.width(16.dp),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        AsyncImage(
            rememberOfflineArtworkImageRequest(move.entry.artwork),
            null,
            Modifier.size(38.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentScale = ContentScale.Crop,
        )
        Text(
            move.entry.title,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            Modifier
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                .padding(horizontal = 10.dp, vertical = 4.dp)
                .clearAndSetSemantics { contentDescription = description },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (places != null && places != 0) {
                Icon(
                    painterResource(if (places > 0) R.drawable.arrow_upward else R.drawable.arrow_downward),
                    null,
                    Modifier.size(14.dp),
                )
            }
            Text(
                when (places) {
                    null -> stringResource(R.string.resona_recap_move_new)
                    0 -> stringResource(R.string.resona_recap_move_same)
                    else -> text.number(kotlin.math.abs(places).toLong())
                },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
