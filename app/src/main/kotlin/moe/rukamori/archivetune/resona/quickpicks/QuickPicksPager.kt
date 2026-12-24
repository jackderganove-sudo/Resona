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
        private val dislikes: QuickPickDislikeRepository,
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
            val rules = dislikes.rules()
            val tasteSeeds = if (stayOnShown) taste.seeds.filter { it.id in shownIds } else taste.seeds
            val history =
                if (stayOnShown) {
                    emptyList()
                } else {
                    historySeeds ?: repository.loadQuickPickSeeds(HISTORY_SEEDS).also { historySeeds = it }
                }
            val excludedIds = shownIds + repository.loadLibrarySongIds() + history.map(QuickPickSeed::id)

            val cards = shown.filter { it.id !in taste.rejectedIds }
            val leadingSeeds = rules.leadingSeeds(tasteSeeds + history + cards).toSet()

            val page = mutableListOf<SongItem>()
            val allRelated = mutableListOf<List<SongItem>>()
            var failure: Throwable? = null
            repeat(MAX_ROUNDS) {
                if (page.size >= MIN_PAGE_SIZE) return@repeat
                val seeds =
                    pickSeeds(
                        taste = tasteSeeds.filter { it in leadingSeeds },
                        history = history.filter { it in leadingSeeds },
                        shown = cards.filter { it in leadingSeeds },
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
                val related = results.map { (_, result) -> filter(result.getOrDefault(emptyList())) }
                allRelated += related
                page +=
                    pickNewSongs(
                        related = related,
                        excludedIds = excludedIds,
                        known = shown + page.map(SongItem::toQuickPickSeed),
                        limit = PAGE_SIZE - page.size,
                        rules = rules,
                        rareLimit = if (page.any { rules.isRare(it.toQuickPickSeed()) }) 0 else MAX_RARE_PER_PAGE,
                    )
            }
            if (page.size < MIN_PAGE_SIZE) {
                // Almost everything is similar to a disliked song: rather rare songs than no more cards.
                val missing = MIN_PAGE_SIZE - page.size
                page +=
                    pickNewSongs(
                        related = allRelated,
                        excludedIds = excludedIds,
                        known = shown + page.map(SongItem::toQuickPickSeed),
                        limit = missing,
                        rules = rules,
                        rareLimit = missing,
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
            private const val MAX_RARE_PER_PAGE = 1

            /**
             * Mostly songs that show the taste, plus at least one other for variety. Each
             * seed is used once; when all are used up, shown cards may be used again. Cards
             * are taken from the front: following the newest ones drifts away step by step.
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
                val cards = shown.filter(fresh)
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
                rules: QuickPickDislikeRules = QuickPickDislikeRules.NONE,
                rareLimit: Int = MAX_RARE_PER_PAGE,
            ): List<SongItem> {
                val seenIds = excludedIds.toMutableSet().apply { known.mapTo(this, QuickPickSeed::id) }
                // The same song often exists several times (single, album, video).
                val seenNames = known.mapTo(mutableSetOf()) { it.nameKey }
                val picked = mutableListOf<SongItem>()
                var rareCount = 0
                for (position in 0 until (related.maxOfOrNull { it.size } ?: 0)) {
                    for (songs in related) {
                        if (picked.size >= limit) return picked
                        val song = songs.getOrNull(position) ?: continue
                        val candidate = song.toQuickPickSeed()
                        if (song.id in seenIds || rules.isBlocked(candidate)) continue
                        val isRare = rules.isRare(candidate)
                        if (isRare && rareCount >= rareLimit) continue
                        if (!seenNames.add(candidate.nameKey)) continue
                        if (isRare) rareCount++
                        seenIds += song.id
                        picked += song
                    }
                }
                return picked
            }

            private val BRACKETS = Regex("""\s*[(\[][^)\]]*[)\]]""")
            private val VERSION_SUFFIX =
                Regex("""\s+-\s+(\S+\s+){0,3}(remix|edit|mix|version|remaster|remastered|lyrics|live|acoustic|slowed|sped up)(\s+\d{4})?$""")

            /** Same key for remixes, "feat." and lyrics uploads of a song: "Artist - Song | Lyrics" is "Song" by "Artist". */
            internal fun nameKey(
                title: String,
                artist: String,
            ): String {
                val lower = title.lowercase(Locale.ROOT)
                val short =
                    lower
                        .substringBefore(" | ")
                        .replace(BRACKETS, "")
                        .replace(VERSION_SUFFIX, "")
                        .trim()
                        .ifEmpty { lower.trim() }
                val artistName = artist.trim().lowercase(Locale.ROOT)
                return if (" - " in short) {
                    "${short.substringAfter(" - ").trim()}|${short.substringBefore(" - ").trim()}"
                } else {
                    "$short|$artistName"
                }
            }
        }
    }

internal val QuickPickSeed.nameKey: String
    get() = QuickPicksPager.nameKey(title, artistNames.firstOrNull().orEmpty())
