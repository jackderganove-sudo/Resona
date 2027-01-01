/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.shuffle

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import moe.rukamori.archivetune.R
import kotlin.random.Random

/** Extras switch: a long press on shuffle offers the ways to shuffle. Off = always [ShuffleMode.RANDOM]. */
val ShuffleChoiceKey = booleanPreferencesKey("resona_shuffle_choice")

/** The way to shuffle that was picked last; stays until another one is picked. */
val ShuffleModeKey = stringPreferencesKey("resona_shuffle_mode")

enum class ShuffleMode(
    @StringRes val title: Int,
    @StringRes val description: Int,
    @DrawableRes val icon: Int,
) {
    RANDOM(R.string.resona_shuffle_random, R.string.resona_shuffle_random_desc, R.drawable.shuffle),
    FEWER_REPEATS(R.string.resona_shuffle_fewer, R.string.resona_shuffle_fewer_desc, R.drawable.history),
    RARELY_PLAYED(R.string.resona_shuffle_rare, R.string.resona_shuffle_rare_desc, R.drawable.new_release),
    ALBUMS(R.string.resona_shuffle_albums, R.string.resona_shuffle_albums_desc, R.drawable.album),
    ;

    /** Needs [ShuffleFacts] from the database. */
    val needsDatabase: Boolean get() = this == RARELY_PLAYED || this == ALBUMS

    companion object {
        fun of(name: String?): ShuffleMode = entries.firstOrNull { it.name == name } ?: RANDOM
    }
}

/** What the shuffle has to know about a song. */
data class ShuffleSong(
    val id: String,
    val artist: String? = null,
    val album: String? = null,
    val disc: Int? = null,
    val track: Int? = null,
)

/** What is known about the songs from the history and the library. */
class ShuffleFacts(
    /** Full plays per song. */
    val plays: Map<String, Int> = emptyMap(),
    /** Position in its album per song, for songs that do not bring a track number. */
    val albumPositions: Map<String, Int> = emptyMap(),
    val loadedAtMs: Long = 0L,
)

/** The orders behind the ways to shuffle. Pure, so they can be tested. */
object ShuffleOrders {
    /**
     * Puts [songs] in the order of [mode]. [current] is the song playing right now: its artist does
     * not follow at once with fewer repeats, and its album is finished first with whole albums.
     */
    fun <T> order(
        songs: List<T>,
        mode: ShuffleMode,
        describe: (T) -> ShuffleSong,
        facts: ShuffleFacts = ShuffleFacts(),
        lastPlayedMs: Map<String, Long> = emptyMap(),
        nowMs: Long = 0L,
        current: ShuffleSong? = null,
        random: Random = Random.Default,
    ): List<T> {
        val mixed = songs.shuffled(random)
        return when (mode) {
            ShuffleMode.RANDOM -> mixed
            ShuffleMode.FEWER_REPEATS -> {
                val groups = mixed.groupBy { recency(lastPlayedMs[describe(it).id], nowMs) }.toSortedMap().values
                var artist = current?.artist
                groups.flatMap { group ->
                    spreadArtists(group, artist) { describe(it).artist }.also { spread ->
                        artist = spread.lastOrNull()?.let { describe(it).artist }
                    }
                }
            }
            ShuffleMode.RARELY_PLAYED -> mixed.sortedBy { rarity(facts.plays[describe(it).id] ?: 0) }
            ShuffleMode.ALBUMS -> albums(songs, mixed, describe, facts, current)
        }
    }

    /** 0 = not heard lately, 1 = in the last seven days, 2 = in the last 24 hours. */
    private fun recency(lastPlayedMs: Long?, nowMs: Long): Int =
        when {
            lastPlayedMs == null || nowMs - lastPlayedMs > 7 * DAY_MS -> 0
            nowMs - lastPlayedMs > DAY_MS -> 1
            else -> 2
        }

    /** Steps instead of the exact count, so that the order is different every time. */
    private fun rarity(plays: Int): Int =
        when {
            plays <= 0 -> 0
            plays <= 2 -> 1
            plays <= 5 -> 2
            plays <= 10 -> 3
            plays <= 25 -> 4
            else -> 5
        }

    /** Takes the next song of another artist from close by when two of the same would follow each other. */
    private fun <T> spreadArtists(songs: List<T>, before: String?, artistOf: (T) -> String?): List<T> {
        val left = songs.toMutableList()
        var last = before
        return buildList(songs.size) {
            while (left.isNotEmpty()) {
                val near = left.subList(0, minOf(left.size, NEAR))
                val index = if (last == null) 0 else near.indexOfFirst { artistOf(it) != last }.coerceAtLeast(0)
                val song = left.removeAt(index)
                last = artistOf(song)
                add(song)
            }
        }
    }

    private fun <T> albums(
        original: List<T>,
        mixed: List<T>,
        describe: (T) -> ShuffleSong,
        facts: ShuffleFacts,
        current: ShuffleSong?,
    ): List<T> {
        val albumsPresent = (original.map { describe(it).album } + listOfNotNull(current).map { it.album }).distinct()
        // One single album has nothing to mix as a whole.
        if (albumsPresent.size == 1 && albumsPresent.single() != null) return mixed

        fun discOf(song: ShuffleSong) = song.disc ?: 1

        fun trackOf(song: ShuffleSong) = song.track ?: facts.albumPositions[song.id] ?: 0
        val inAlbumOrder = compareBy<T>({ discOf(describe(it)) }, { trackOf(describe(it)) })
        val byAlbum = original.groupBy { describe(it).album }
        val started = mutableSetOf<String>()
        val rest = mutableListOf<T>()
        val skipped = mutableListOf<T>()
        val playing = current?.album
        if (playing != null) {
            started += playing
            byAlbum[playing].orEmpty().sortedWith(inAlbumOrder).forEach { song ->
                val info = describe(song)
                // Without track numbers the songs are equal and simply follow.
                val after = compareValuesBy(info, current, ::discOf, ::trackOf) >= 0
                if (after) rest += song else skipped += song
            }
        }
        for (song in mixed) {
            val album = describe(song).album
            when {
                album == null -> rest += song
                started.add(album) -> rest += byAlbum.getValue(album).sortedWith(inAlbumOrder)
            }
        }
        // The part of the playing album before the current song comes last.
        return rest + skipped
    }

    private const val DAY_MS = 24 * 60 * 60 * 1_000L
    private const val NEAR = 50
}
