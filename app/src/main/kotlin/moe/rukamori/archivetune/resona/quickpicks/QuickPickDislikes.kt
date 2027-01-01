/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.quickpicks

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.home.HomeRepository
import moe.rukamori.archivetune.home.QuickPickSeed
import moe.rukamori.archivetune.utils.dataStore
import java.util.Locale
import javax.inject.Inject

/** One "Weniger davon" on a quick picks card. */
@Serializable
data class QuickPickDislike(
    val songId: String,
    val nameKey: String,
    val artist: String,
    val atMs: Long,
    /** Songs like it, so that the kind of music comes less often, not only the artist. */
    val relatedIds: List<String> = emptyList(),
)

/**
 * What "Weniger davon" means: the song itself never comes back, its artist and songs like
 * it become rare for [ACTIVE_MS], and an artist disliked [BLOCK_ARTIST_COUNT] times stays away.
 */
class QuickPickDislikeRules(
    dislikes: List<QuickPickDislike>,
    nowMs: Long,
) {
    private val songIds = dislikes.mapTo(mutableSetOf(), QuickPickDislike::songId)
    private val nameKeys = dislikes.mapTo(mutableSetOf(), QuickPickDislike::nameKey)
    private val active = dislikes.filter { nowMs - it.atMs < ACTIVE_MS }
    private val artistCounts =
        active
            .map(QuickPickDislike::artist)
            .filter(String::isNotEmpty)
            .groupingBy { it }
            .eachCount()
    private val relatedIds = active.flatMapTo(mutableSetOf(), QuickPickDislike::relatedIds)

    fun isBlocked(song: QuickPickSeed): Boolean =
        song.id in songIds ||
            song.nameKey in nameKeys ||
            (artistCounts[song.artistKey] ?: 0) >= BLOCK_ARTIST_COUNT

    fun isRare(song: QuickPickSeed): Boolean = song.artistKey in artistCounts || song.id in relatedIds

    /** Blocked and rare songs must not lead to more songs like them. */
    fun isUsableSeed(song: QuickPickSeed): Boolean = !isBlocked(song) && !isRare(song)

    /**
     * The seeds to use. With little history everything may be similar to a disliked song;
     * then the next best seeds are taken, because quick picks must not become empty.
     */
    fun leadingSeeds(seeds: List<QuickPickSeed>): List<QuickPickSeed> =
        seeds
            .filter(::isUsableSeed)
            .ifEmpty { seeds.filterNot(::isBlocked) }
            .ifEmpty { seeds }

    /** Without blocked songs. Rare ones only fill up to [minimum]. Keeps the order. */
    fun <T> pickAllowed(
        songs: List<T>,
        minimum: Int,
        seedOf: (T) -> QuickPickSeed,
    ): List<T> {
        val (rare, usable) = songs.filterNot { isBlocked(seedOf(it)) }.partition { isRare(seedOf(it)) }
        return usable + rare.take((minimum - usable.size).coerceAtLeast(0))
    }

    companion object {
        const val ACTIVE_MS = 90L * 24 * 60 * 60 * 1000
        const val BLOCK_ARTIST_COUNT = 3
        val NONE = QuickPickDislikeRules(emptyList(), 0L)
    }
}

internal val QuickPickSeed.artistKey: String
    get() =
        artistNames
            .firstOrNull()
            .orEmpty()
            .trim()
            .lowercase(Locale.ROOT)

class QuickPickDislikeRepository
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val homeRepository: HomeRepository,
    ) {
        suspend fun rules(): QuickPickDislikeRules =
            QuickPickDislikeRules(
                dislikes = decodeDislikes(context.dataStore.data.first()[QuickPickDislikesKey]),
                nowMs = System.currentTimeMillis(),
            )

        suspend fun add(song: QuickPickSeed) {
            val dislike =
                QuickPickDislike(
                    songId = song.id,
                    nameKey = song.nameKey,
                    artist = song.artistKey,
                    atMs = System.currentTimeMillis(),
                )
            // Saved at once; the similar songs need the network and may be missing.
            save(dislike)
            val related = homeRepository.loadRelatedSongs(song).getOrNull().orEmpty()
            if (related.isNotEmpty()) save(dislike.copy(relatedIds = related.take(MAX_RELATED).map { it.id }))
        }

        /** Takes back [add]; an [add] that still runs has to be cancelled first. */
        suspend fun remove(songId: String) {
            context.dataStore.edit { preferences ->
                val others = decodeDislikes(preferences[QuickPickDislikesKey]).filter { it.songId != songId }
                preferences[QuickPickDislikesKey] = Json.encodeToString(others)
            }
        }

        private suspend fun save(dislike: QuickPickDislike) {
            context.dataStore.edit { preferences ->
                val others = decodeDislikes(preferences[QuickPickDislikesKey]).filter { it.songId != dislike.songId }
                preferences[QuickPickDislikesKey] = Json.encodeToString((others + dislike).takeLast(MAX_DISLIKES))
            }
        }

        private companion object {
            const val MAX_DISLIKES = 300
            const val MAX_RELATED = 40
        }
    }

val QuickPickDislikesKey = stringPreferencesKey("resona_quick_pick_dislikes")

private val lenientJson = Json { ignoreUnknownKeys = true }

internal fun decodeDislikes(value: String?): List<QuickPickDislike> =
    if (value.isNullOrBlank()) {
        emptyList()
    } else {
        runCatching { lenientJson.decodeFromString<List<QuickPickDislike>>(value) }.getOrDefault(emptyList())
    }
