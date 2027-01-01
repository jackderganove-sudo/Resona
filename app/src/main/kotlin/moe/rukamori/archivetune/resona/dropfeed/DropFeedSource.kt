/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.dropfeed

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.media3.common.MediaItem
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import moe.rukamori.archivetune.aicontentfilter.FilterAiContentUseCase
import moe.rukamori.archivetune.aicontentfilter.LoadAiContentFilterPolicyUseCase
import moe.rukamori.archivetune.constants.HideExplicitKey
import moe.rukamori.archivetune.constants.HideVideoKey
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.extensions.filterBlockedArtists
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.home.QuickPickSeed
import moe.rukamori.archivetune.home.toQuickPickSeed
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.filterExplicit
import moe.rukamori.archivetune.innertube.models.filterVideo
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.playback.queues.Queue
import moe.rukamori.archivetune.resona.quickpicks.QuickPicksPager
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.getAsync
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

const val DROP_FEED_ROUTE = "drop_feed"

/** Switch in Einstellungen > Extras. */
val DropFeedKey = booleanPreferencesKey("resona_drop_feed")

/** The explanation on the first card was understood (a card was swiped aside). */
val DropFeedLearnedKey = booleanPreferencesKey("resona_drop_feed_learned")

/** Songs whose card was already shown, newest last, so that the next feed brings others. */
private val DropFeedSeenKey = stringPreferencesKey("resona_drop_feed_seen")

/**
 * The songs of the drop feed: endless and new to the listener, found with the same taste
 * rules as the quick picks on the home page.
 */
@Singleton
class DropFeedSource
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val database: MusicDatabase,
        private val loadAiContentFilterPolicy: LoadAiContentFilterPolicyUseCase,
        private val filterAiContent: FilterAiContentUseCase,
        private val pagers: Provider<QuickPicksPager>,
    ) {
        private val mutex = Mutex()
        private var pager: QuickPicksPager? = null
        private var shown = emptyList<QuickPickSeed>()

        /** False after an app start: a queue of the last session cannot be continued by this source. */
        val isActive: Boolean get() = shown.isNotEmpty()

        suspend fun startOver() =
            mutex.withLock {
                pager = null
                shown = emptyList()
            }

        /** The next new songs; empty when nothing was found. Throws without network. */
        suspend fun next(): List<SongItem> =
            mutex.withLock {
                val current = pager ?: pagers.get().also { pager = it }
                val seen = decodeSeen(context.dataStore.data.first()[DropFeedSeenKey]).toSet()
                // Everything found was seen before: rather an old card than an empty feed.
                val songs = load(current, seen).ifEmpty { if (seen.isEmpty()) emptyList() else load(current, emptySet()) }
                shown = shown + songs.map(SongItem::toQuickPickSeed)
                songs
            }

        private suspend fun load(
            pager: QuickPicksPager,
            seen: Set<String>,
        ): List<SongItem> {
            val hideExplicit = context.dataStore.getAsync(HideExplicitKey, false)
            val hideVideo = context.dataStore.getAsync(HideVideoKey, false)
            val blockedArtistIds = database.getBlockedArtistIds().toSet()
            val aiPolicy = loadAiContentFilterPolicy()
            return pager
                .nextPage(shown, stayOnShown = false) { songs ->
                    filterAiContent(
                        songs
                            .filter { it.id !in seen }
                            .filterExplicit(hideExplicit)
                            .filterVideo(hideVideo)
                            .filterBlockedArtists(blockedArtistIds),
                        aiPolicy,
                    )
                }.getOrThrow()
        }

        suspend fun markSeen(songId: String) {
            context.dataStore.edit { preferences ->
                preferences[DropFeedSeenKey] = addSeen(preferences[DropFeedSeenKey], songId)
            }
        }
    }

internal const val DROP_FEED_SEEN_LIMIT = 500

internal fun decodeSeen(value: String?): List<String> = value?.split(',')?.filter(String::isNotEmpty).orEmpty()

internal fun addSeen(
    value: String?,
    songId: String,
): String = (decodeSeen(value).filter { it != songId } + songId).takeLast(DROP_FEED_SEEN_LIMIT).joinToString(",")

/** Plays on with new songs of the feed, also after its page was closed. */
class DropFeedQueue(
    private val source: DropFeedSource,
    private val title: String,
    private val items: List<MediaItem>,
    private val startMs: Long,
) : Queue {
    override val preloadItem: MediaMetadata? = null
    override val sourceRoute = DROP_FEED_ROUTE

    override suspend fun getInitialStatus() = Queue.Status(title, items, mediaItemIndex = 0, position = startMs)

    override fun hasNextPage() = true

    override suspend fun nextPage(): List<MediaItem> = source.next().map(SongItem::toMediaItem)
}
