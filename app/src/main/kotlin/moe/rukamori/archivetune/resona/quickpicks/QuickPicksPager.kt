/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.quickpicks

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import moe.rukamori.archivetune.home.HomeRepository
import moe.rukamori.archivetune.home.QuickPickSeed
import moe.rukamori.archivetune.home.toQuickPickSeed
import moe.rukamori.archivetune.innertube.models.SongItem
import java.util.Locale
import javax.inject.Inject
import kotlin.random.Random

/**
 * Endless quick picks: finds the next songs when the cards run out. New songs are related
 * to what was recently liked, saved, downloaded or listened to for long, cards from quick
 * picks itself first; then to the most played songs and to the cards already shown.
 */
class QuickPicksPager
    @Inject
    constructor(
        private val repository: HomeRepository,
    ) {
        private val usedSeedIds = mutableSetOf<String>()
        private var historySeeds: List<QuickPickSeed>? = null

        /**
         * @param stayOnShown only follow the [shown] songs (a mood chip is selected).
         * @param filter the content filters of the home page (explicit, videos, blocked artists, AI).
         */
        suspend fun nextPage(
            shown: List<QuickPickSeed>,
            stayOnShown: Boolean,
            filter: suspend (List<SongItem>) -> List<SongItem>,
        ): Result<List<SongItem>> =
            try {
                Result.success(loadPage(shown, stayOnShown, filter))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }

        private suspend fun loadPage(
            shown: List<QuickPickSeed>,
            stayOnShown: Boolean,
            filter: suspend (List<SongItem>) -> List<SongItem>,
        ): List<SongItem> {
            val shownIds = shown.mapTo(mutableSetOf(), QuickPickSeed::id)
            val taste = repository.loadQuickPickTaste(shownIds)
            val tasteSeeds = if (stayOnShown) taste.seeds.filter { it.id in shownIds } else taste.seeds
            val history =
                if (stayOnShown) {
                    emptyList()
                } else {
                    historySeeds ?: repository.loadQuickPickSeeds(HISTORY_SEEDS).also { historySeeds = it }
                }
            val excludedIds = shownIds + repository.loadLibrarySongIds() + history.map(QuickPickSeed::id)

            val page = mutableListOf<SongItem>()
            var failure: Throwable? = null
            repeat(MAX_ROUNDS) {
                if (page.size >= MIN_PAGE_SIZE) return@repeat
                val seeds =
                    pickSeeds(
                        taste = tasteSeeds,
                        history = history,
                        shown = shown.filterNot { it.id in taste.rejectedIds },
                        usedIds = usedSeedIds,
                    )
                val results =
                    supervisorScope {
                        seeds
                            .map { seed -> async { seed to repository.loadRelatedSongs(seed) } }
                            .awaitAll()
                    }
                results.forEach { (seed, result) ->
                    // A failed seed (no network) gets another chance.
                    result.onSuccess { usedSeedIds += seed.id }.onFailure { failure = it }
                }
                page +=
                    pickNewSongs(
                        related = results.map { (_, result) -> filter(result.getOrDefault(emptyList())) },
                        excludedIds = excludedIds,
                        known = shown + page.map(SongItem::toQuickPickSeed),
                        limit = PAGE_SIZE - page.size,
                    )
            }
            if (page.isEmpty()) failure?.let { throw it }
            return page
        }

        companion object {
            const val PAGE_SIZE = 12
            private const val MIN_PAGE_SIZE = 6
            private const val MAX_ROUNDS = 3
            private const val HISTORY_SEEDS = 40
            private const val SEEDS_PER_ROUND = 4
            private const val TASTE_SEEDS_PER_ROUND = 3
            private const val RECENT_CARDS = 30

            /**
             * Mostly songs that show the taste, plus at least one other for variety. Each
             * seed is used once; when all are used up, shown cards may be used again.
             */
            internal fun pickSeeds(
                taste: List<QuickPickSeed>,
                history: List<QuickPickSeed>,
                shown: List<QuickPickSeed>,
                usedIds: Set<String>,
                random: Random = Random.Default,
            ): List<QuickPickSeed> {
                val fresh = { seed: QuickPickSeed -> seed.id !in usedIds }
                val tasteSeeds =
                    taste
                        .filter(fresh)
                        .distinctBy(QuickPickSeed::primaryArtistKey)
                        .take(TASTE_SEEDS_PER_ROUND)
                val historySeeds = history.filter(fresh)
                val cards = shown.takeLast(RECENT_CARDS).filter(fresh).shuffled(random)
                val others =
                    (0 until maxOf(historySeeds.size, cards.size))
                        .flatMap { index -> listOfNotNull(historySeeds.getOrNull(index), cards.getOrNull(index)) }
                return (tasteSeeds + others)
                    .distinctBy(QuickPickSeed::id)
                    .take(SEEDS_PER_ROUND)
                    .ifEmpty { shown.shuffled(random).take(SEEDS_PER_ROUND) }
            }

            /** Takes turns between the seeds, so one page is not all about one of them. */
            internal fun pickNewSongs(
                related: List<List<SongItem>>,
                excludedIds: Set<String>,
                known: List<QuickPickSeed>,
                limit: Int,
            ): List<SongItem> {
                val seenIds = excludedIds.toMutableSet().apply { known.mapTo(this, QuickPickSeed::id) }
                // The same song often exists several times (single, album, video).
                val seenNames = known.mapTo(mutableSetOf()) { it.nameKey }
                val picked = mutableListOf<SongItem>()
                for (position in 0 until (related.maxOfOrNull { it.size } ?: 0)) {
                    for (songs in related) {
                        if (picked.size >= limit) return picked
                        val song = songs.getOrNull(position) ?: continue
                        if (song.id in seenIds || !seenNames.add(song.toQuickPickSeed().nameKey)) continue
                        seenIds += song.id
                        picked += song
                    }
                }
                return picked
            }

            private val QuickPickSeed.nameKey: String
                get() = "${title.trim()}|${artistNames.firstOrNull().orEmpty().trim()}".lowercase(Locale.ROOT)
        }
    }
