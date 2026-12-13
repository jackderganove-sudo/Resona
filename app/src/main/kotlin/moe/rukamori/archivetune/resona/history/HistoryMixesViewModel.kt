package moe.rukamori.archivetune.resona.history

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.PlaylistSongMap
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.history.HistoryMixes
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import javax.inject.Inject

/** One history mix with its songs in mix order (songs missing from the library left out). */
data class HistoryMixUi(
    val mix: HistoryMixes.Mix,
    val songs: List<Song>,
)

/**
 * Round 18 point 2: "Für dich aus deinem Verlauf" on the home screen. Computes the mixes
 * from the local history (plays + skips) whenever it changes, fully offline.
 */
@OptIn(FlowPreview::class)
@HiltViewModel
class HistoryMixesViewModel
    @Inject
    constructor(
        private val database: MusicDatabase,
    ) : ViewModel() {
        private var firstLoad = true

        /** Null until the first computation; empty when the section stays hidden. */
        val mixes: StateFlow<List<HistoryMixUi>?> =
            database
                .historyPlays()
                .debounce { if (firstLoad) 0L.also { firstLoad = false } else 1_500L }
                .map<List<moe.rukamori.archivetune.db.entities.HistoryPlayRow>, List<HistoryMixUi>?> { rows ->
                    val plays = rows.map { HistoryMixes.Play(it.songId, it.timestamp, it.playTime, it.durationMs, it.skipped) }
                    val computed = HistoryMixes.compute(plays, LocalDateTime.now())
                    if (computed.isEmpty()) return@map emptyList()
                    val songs = database.songsByIdsOnce(computed.flatMap { it.songIds }.distinct()).associateBy { it.id }
                    computed.mapNotNull { mix ->
                        val list = mix.songIds.mapNotNull { songs[it] }.filter { !it.song.isPodcast }
                        if (list.size < HistoryMixes.MIN_SONGS) null else HistoryMixUi(mix, list)
                    }
                }.flowOn(Dispatchers.Default)
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

        /** Saves the mix as a normal playlist "<title> · <date>"; returns its name. */
        suspend fun saveAsPlaylist(
            context: Context,
            mix: HistoryMixUi,
        ): String =
            withContext(Dispatchers.IO) {
                val name = HistoryMixTexts.playlistName(context, mix.mix, LocalDate.now())
                database.withTransaction {
                    val playlist = PlaylistEntity(name = name, bookmarkedAt = LocalDateTime.now(), isEditable = true)
                    insert(playlist)
                    mix.songs.forEachIndexed { index, song ->
                        insert(PlaylistSongMap(playlistId = playlist.id, songId = song.id, position = index))
                    }
                }
                name
            }
    }

/** Titles and subtitles, same wording and order as the iPad (HistoryMixTexts.swift). */
object HistoryMixTexts {
    fun title(
        context: Context,
        mix: HistoryMixes.Mix,
    ): String =
        when (mix.kind) {
            HistoryMixes.Kind.ONE_YEAR_AGO -> context.getString(R.string.resona_history_mix_one_year_ago)
            HistoryMixes.Kind.THIS_TIME -> context.getString(R.string.resona_history_mix_this_time)
            HistoryMixes.Kind.UNDERRATED -> context.getString(R.string.resona_history_mix_underrated)
            HistoryMixes.Kind.LONG_TIME -> context.getString(R.string.resona_history_mix_long_time)
            HistoryMixes.Kind.ON_REPEAT -> context.getString(R.string.resona_history_mix_on_repeat)
            HistoryMixes.Kind.DISCOVERED -> context.getString(R.string.resona_history_mix_discovered, monthName(context, mix))
        }

    fun subtitle(
        context: Context,
        mix: HistoryMixes.Mix,
    ): String {
        val locale = locale(context)
        return when (mix.kind) {
            HistoryMixes.Kind.ONE_YEAR_AGO ->
                context.getString(
                    R.string.resona_history_mix_one_year_ago_sub,
                    mix.date?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale)).orEmpty(),
                )
            HistoryMixes.Kind.THIS_TIME -> {
                val day = mix.weekday?.getDisplayName(TextStyle.FULL, locale).orEmpty()
                val part =
                    when (mix.dayPart) {
                        HistoryMixes.DayPart.MORNING -> R.string.resona_history_daypart_morning
                        HistoryMixes.DayPart.MIDDAY -> R.string.resona_history_daypart_midday
                        HistoryMixes.DayPart.AFTERNOON -> R.string.resona_history_daypart_afternoon
                        HistoryMixes.DayPart.EVENING -> R.string.resona_history_daypart_evening
                        else -> R.string.resona_history_daypart_night
                    }
                context.getString(R.string.resona_history_mix_this_time_sub, context.getString(part, day))
            }
            HistoryMixes.Kind.UNDERRATED -> context.getString(R.string.resona_history_mix_underrated_sub)
            HistoryMixes.Kind.LONG_TIME -> context.getString(R.string.resona_history_mix_long_time_sub)
            HistoryMixes.Kind.ON_REPEAT -> context.getString(R.string.resona_history_mix_on_repeat_sub)
            HistoryMixes.Kind.DISCOVERED -> context.getString(R.string.resona_history_mix_discovered_sub)
        }
    }

    /** "Vor einem Jahr · 13.12.2026" */
    fun playlistName(
        context: Context,
        mix: HistoryMixes.Mix,
        today: LocalDate,
    ): String = title(context, mix) + " · " + today.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale(context)))

    private fun monthName(
        context: Context,
        mix: HistoryMixes.Mix,
    ): String {
        val month = mix.month ?: return ""
        val name = month.month.getDisplayName(TextStyle.FULL, locale(context))
        return if (month.year == LocalDate.now().year) name else "$name ${month.year}"
    }

    private fun locale(context: Context): Locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
}
