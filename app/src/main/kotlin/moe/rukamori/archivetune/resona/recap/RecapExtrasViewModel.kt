/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.recap

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.recap.RecapDao
import moe.rukamori.archivetune.recap.RecapEntry
import moe.rukamori.archivetune.recap.RecapEntryKind
import moe.rukamori.archivetune.recap.RecapRankedRow
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.utils.reportException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import javax.inject.Inject

/** What the recap page asks for; parts that are switched off are not loaded. */
data class RecapExtrasRequest(
    val year: Int,
    val month: Int?,
    val comparison: Boolean,
    val cards: Boolean,
    val receipt: Boolean,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RecapExtrasViewModel @Inject constructor(private val database: MusicDatabase) : ViewModel() {
    private val request = MutableStateFlow<RecapExtrasRequest?>(null)

    val extras =
        request
            .flatMapLatest { wanted ->
                if (wanted == null || !(wanted.comparison || wanted.cards || wanted.receipt)) {
                    flowOf(null)
                } else {
                    flow<RecapExtras?> {
                        emit(null)
                        emitAll(database.recapChanges().mapLatest { load(wanted) })
                    }.catch { failure ->
                        // The recap itself still works without its extras.
                        reportException(failure)
                        emit(null)
                    }
                }
            }.flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun show(wanted: RecapExtrasRequest?) {
        request.value = wanted
    }

    private suspend fun load(wanted: RecapExtrasRequest): RecapExtras {
        val now = LocalDateTime.now()
        val periods = RecapPeriods.of(wanted.year, wanted.month, now)
        // Event times are stored as local time in UTC, see Converters.
        val start = periods.start.toMillis()
        val end = periods.end.toMillisAfter()
        return database.withTransaction {
            val dao = recapDao
            val facts = dao.facts(start, end)
            val firstPlay = dao.firstTimestamp()
            val topArtists = dao.artists(start, end, 5).entries(RecapEntryKind.ARTIST)
            val topSongs = dao.songs(start, end, if (wanted.receipt) RECEIPT_ITEMS else 1).entries(RecapEntryKind.SONG)
            RecapExtras(
                year = wanted.year,
                month = wanted.month,
                comparison =
                    if (wanted.comparison) {
                        RecapComparison.of(
                            periods = periods,
                            month = wanted.month,
                            now = facts,
                            before = dao.facts(periods.previousStart.toMillis(), periods.previousEnd.toMillisAfter()),
                            topArtists = topArtists,
                            firstPlay = firstPlay?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), ZoneOffset.UTC) },
                        )
                    } else {
                        null
                    },
                cards = if (wanted.cards && wanted.month == null) dao.cards(facts, topArtists, topSongs, firstPlay, start, end) else emptyList(),
                receipt =
                    if (wanted.receipt && topSongs.isNotEmpty()) {
                        RecapReceipt.of(wanted.year, wanted.month, facts, topSongs, topArtists.firstOrNull()?.title, now)
                    } else {
                        null
                    },
            )
        }
    }

    private suspend fun RecapDao.facts(start: Long, end: Long): RecapPeriodFacts {
        val totals = totals(start, end)
        val ranking = artists(start, end, Int.MAX_VALUE).map { it.id }
        return RecapPeriodFacts(
            milliseconds = totals.milliseconds,
            plays = totals.plays,
            tracks = totals.tracks,
            artists = ranking.size.toLong(),
            importedPlays = importedPlays(start, end),
            dayHours = dayHours(start, end),
            artistRanking = ranking,
        )
    }

    private suspend fun RecapDao.cards(
        facts: RecapPeriodFacts,
        artists: List<RecapEntry>,
        songs: List<RecapEntry>,
        firstPlay: Long?,
        start: Long,
        end: Long,
    ): List<RecapCard> =
        RecapCards.of(
            facts = facts,
            artist = artists.firstOrNull(),
            song = songs.firstOrNull(),
            album = albums(start, end).entries(RecapEntryKind.ALBUM).firstOrNull(),
            loop =
                mostRepeatedSong(start, end)?.let { row ->
                    RecapDayLoop(
                        RecapEntry(row.id, row.title, row.subtitle, row.artwork, 0L, row.plays, RecapEntryKind.SONG),
                        LocalDate.parse(row.day),
                        row.plays,
                    )
                },
            loyal =
                RecapCards.loyal(monthlyArtists(start, end))?.let { (row, months) ->
                    RecapEntry(row.id, row.title, "", row.artwork, row.milliseconds, row.plays, RecapEntryKind.ARTIST) to months
                },
            // Without an earlier history every artist would look new.
            newArtists = if (firstPlay != null && firstPlay < start) newArtists(start, end) else null,
        )

    private fun LocalDateTime.toMillis(): Long = toInstant(ZoneOffset.UTC).toEpochMilli()

    /** The end of a query is excluded; parts of a millisecond must not cut off the latest play. */
    private fun LocalDateTime.toMillisAfter(): Long = toMillis() + if (nano % 1_000_000 == 0) 0L else 1L

    private fun RecapRankedRow.entry(kind: RecapEntryKind) = RecapEntry(id, title, subtitle, artwork, milliseconds, plays, kind)

    private fun List<RecapRankedRow>.entries(kind: RecapEntryKind) = map { it.entry(kind) }

    private companion object {
        const val RECEIPT_ITEMS = 10
    }
}

/** The switched-on extras for the shown period, null while they load. */
@Composable
internal fun rememberRecapExtras(
    year: Int,
    month: Int?,
    active: Boolean,
    viewModel: RecapExtrasViewModel = hiltViewModel(),
): RecapExtras? {
    val comparison by rememberPreference(RecapComparisonKey, true)
    val cards by rememberPreference(RecapCardsKey, true)
    val receipt by rememberPreference(RecapReceiptKey, true)
    val wanted = if (active) RecapExtrasRequest(year, month, comparison, cards, receipt) else null
    LaunchedEffect(viewModel, wanted) { viewModel.show(wanted) }
    val extras by viewModel.extras.collectAsStateWithLifecycle()
    return extras?.takeIf { active && it.year == year && it.month == month }
}
